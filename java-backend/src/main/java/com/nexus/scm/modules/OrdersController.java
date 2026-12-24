package com.nexus.scm.modules;

import com.nexus.scm.core.ApiException;
import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.PageResponse;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.events.EventBusService;
import com.nexus.scm.security.AuditService;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.IdempotencyService;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

@RestController
@RequestMapping("/api/v1/orders")
public class OrdersController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;
    private final EventBusService events;
    private final AuditService audit;
    private final IdempotencyService idempotency;

    public OrdersController(
            JdbcTemplate jdbc,
            SecurityGuard guard,
            EventBusService events,
            AuditService audit,
            IdempotencyService idempotency
    ) {
        this.jdbc = jdbc;
        this.guard = guard;
        this.events = events;
        this.audit = audit;
        this.idempotency = idempotency;
    }

    @GetMapping
    public ApiResponse<Object> listOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String q
    ) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_READ);
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 0);

        StringBuilder where = new StringBuilder("WHERE tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(ctx.tenantId());

        List<String> scoped = guard.resolveScopedWarehouseIds(ctx);
        if (!scoped.isEmpty()) {
            where.append(" AND warehouse_id = ?");
            params.add(scoped.get(0));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = ?");
            params.add(status.toUpperCase());
        }
        if (channel != null && !channel.isBlank()) {
            where.append(" AND channel = ?");
            params.add(channel);
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (LOWER(order_number) LIKE ? OR LOWER(customer) LIKE ?)");
            String like = "%" + q.trim().toLowerCase() + "%";
            params.add(like);
            params.add(like);
        }

        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM sales_orders " + where, Integer.class, params.toArray());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(safeSize);
        pageParams.add(safePage * safeSize);

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, order_number AS \"orderNumber\", channel, customer, warehouse_id AS \"warehouseId\", " +
                        "items_count AS \"itemsCount\", total_amount AS \"totalAmount\", sla_deadline AS \"slaDeadline\", " +
                        "priority, status, exception_reason AS \"exceptionReason\", parent_order_number AS \"parentOrderNumber\", " +
                        "split_label AS \"splitLabel\", wave_number AS \"waveNumber\", awb, carrier, version, created_at AS \"createdAt\" " +
                        "FROM sales_orders " + where + " ORDER BY created_at DESC LIMIT ? OFFSET ?",
                pageParams.toArray()
        );
        return ApiResponse.ok(PageResponse.of(rows, safePage, safeSize, total == null ? 0 : total));
    }

    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> getOrder(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_READ);
        Map<String, Object> order = findOrder(ctx.tenantId(), id);
        guard.assertWarehouseScope(ctx, String.valueOf(order.get("warehouse_id")));
        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT id, sku, name, qty, allocated, price FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), order.get("id")
        );
        List<Map<String, Object>> timeline = jdbc.queryForList(
                "SELECT id, event_type AS \"eventType\", message, actor, created_at AS \"createdAt\" " +
                        "FROM order_timeline WHERE tenant_id = ? AND order_id = ? ORDER BY created_at DESC",
                ctx.tenantId(), order.get("id")
        );
        Map<String, Object> out = new LinkedHashMap<>(order);
        out.put("lines", lines);
        out.put("timeline", timeline);
        return ApiResponse.ok(out);
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Object> createOrder(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody Map<String, Object> body
    ) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        var replay = idempotency.lookup(ctx.tenantId(), idempotencyKey, "POST", "/api/v1/orders");
        if (replay.isPresent()) return replay.get();

        String warehouseId = JsonUtils.str(body, "warehouseId", "");
        guard.assertWarehouseScope(ctx, warehouseId);
        List<Map<String, Object>> lines = JsonUtils.readMapList(body.get("lines"));
        if (lines.isEmpty()) {
            throw new ApiException("VALIDATION_ERROR", "At least one order line is required", HttpStatus.BAD_REQUEST);
        }

        String id = "ord-" + UUID.randomUUID().toString().substring(0, 8);
        String orderNumber = JsonUtils.str(body, "orderNumber", "ORD-" + (10000 + new Random().nextInt(90000)));
        String channel = JsonUtils.str(body, "channel", "Shopify");
        String customer = JsonUtils.str(body, "customer", "Direct Customer");
        String priority = JsonUtils.str(body, "priority", "STANDARD");

        int itemsCount = 0;
        double totalAmount = 0;
        for (Map<String, Object> l : lines) {
            int qty = Math.max(1, JsonUtils.intVal(l, "qty", 1));
            double price = Math.max(0, JsonUtils.doubleVal(l, "price", 0));
            itemsCount += qty;
            totalAmount += qty * price;
        }
        OffsetDateTime slaDue = Instant.now().plusSeconds("SAME_DAY".equals(priority) ? 14400 : "EXPRESS".equals(priority) ? 86400 : 172800)
                .atOffset(ZoneOffset.UTC);

        jdbc.update(
                "INSERT INTO sales_orders (id, tenant_id, order_number, channel, customer, warehouse_id, items_count, total_amount, sla_deadline, sla_due_at, priority, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NEW')",
                id, ctx.tenantId(), orderNumber, channel, customer, warehouseId, itemsCount, totalAmount,
                slaDue.toString(), slaDue, priority
        );

        for (Map<String, Object> l : lines) {
            jdbc.update(
                    "INSERT INTO sales_order_lines (id, tenant_id, order_id, sku, name, qty, allocated, price) VALUES (?, ?, ?, ?, ?, ?, 0, ?)",
                    UUID.randomUUID().toString(), ctx.tenantId(), id,
                    JsonUtils.str(l, "sku", "SKU-UNKNOWN"),
                    JsonUtils.str(l, "name", JsonUtils.str(l, "sku", "Item")),
                    Math.max(1, JsonUtils.intVal(l, "qty", 1)),
                    Math.max(0, JsonUtils.doubleVal(l, "price", 0))
            );
        }

        addTimeline(ctx.tenantId(), id, "ORDER_CREATED", "Order created via " + channel, ctx.email());

        if (totalAmount > 50_000.0) {
            jdbc.update(
                    "INSERT INTO notifications (id, tenant_id, title, message, type, entity_type, entity_id, status) " +
                            "VALUES (?, ?, ?, ?, 'APPROVAL', 'ORDER', ?, 'PENDING')",
                    UUID.randomUUID().toString(), ctx.tenantId(),
                    "High-Value Order Approval: " + orderNumber,
                    "Order total $" + String.format("%.2f", totalAmount) + " exceeds $50,000 threshold.",
                    id
            );
        }

        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_OMS_ORDERS, orderNumber,
                "ORDER_CREATED", "OMS", "Created order " + orderNumber + " ($" + totalAmount + ")",
                Map.of("orderId", id, "orderNumber", orderNumber, "totalAmount", totalAmount));

        ApiResponse<Map<String, Object>> resp = ApiResponse.ok(Map.of("id", id, "orderNumber", orderNumber, "status", "NEW", "totalAmount", totalAmount));
        idempotency.store(ctx.tenantId(), idempotencyKey, "POST", "/api/v1/orders", 201, resp);
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @PostMapping("/bulk-import")
    @Transactional
    public ApiResponse<Map<String, Object>> bulkImport(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        List<Map<String, Object>> orders = JsonUtils.readMapList(body.get("orders"));
        int created = 0;
        for (Map<String, Object> o : orders) {
            createOrder(null, o);
            created++;
        }
        return ApiResponse.ok(Map.of("imported", created));
    }

    @PostMapping("/{id}/allocate")
    @Transactional
    public ApiResponse<Map<String, Object>> allocate(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        return ApiResponse.ok(allocateSingleOrder(ctx, id));
    }

    @PostMapping("/bulk-allocate")
    @Transactional
    public ApiResponse<Map<String, Object>> bulkAllocate(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        List<String> ids = JsonUtils.readStringList(body.get("orderIds"));
        List<Map<String, Object>> results = new ArrayList<>();
        for (String orderId : ids) {
            results.add(allocateSingleOrder(ctx, orderId));
        }
        return ApiResponse.ok(Map.of("results", results, "count", results.size()));
    }

    @PostMapping("/{id}/split")
    @Transactional
    public ApiResponse<Map<String, Object>> splitOrder(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_SPLIT);
        String targetWarehouseId = JsonUtils.str(body, "targetWarehouseId", "");
        if (targetWarehouseId.isBlank()) {
            throw new ApiException("VALIDATION_ERROR", "targetWarehouseId is required", HttpStatus.BAD_REQUEST);
        }
        Map<String, Object> parent = findOrder(ctx.tenantId(), id);
        String parentId = String.valueOf(parent.get("id"));
        String parentNum = String.valueOf(parent.get("order_number"));
        String childId = "ord-" + UUID.randomUUID().toString().substring(0, 8);
        String childNum = parentNum + "-S2";

        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT * FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), parentId
        );
        List<Map<String, Object>> shortLines = lines.stream()
                .filter(l -> ((Number) l.get("allocated")).intValue() < ((Number) l.get("qty")).intValue())
                .toList();
        if (shortLines.isEmpty()) {
            shortLines = lines.subList(Math.max(0, lines.size() - 1), lines.size());
        }

        int childUnits = 0;
        double childTotal = 0;
        for (Map<String, Object> l : shortLines) {
            int rem = Math.max(1, ((Number) l.get("qty")).intValue() - ((Number) l.get("allocated")).intValue());
            childUnits += rem;
            childTotal += rem * ((Number) l.get("price")).doubleValue();
        }

        jdbc.update(
                "INSERT INTO sales_orders (id, tenant_id, order_number, channel, customer, warehouse_id, items_count, total_amount, sla_deadline, sla_due_at, priority, status, parent_order_number, split_label) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'NEW', ?, 'S2')",
                childId, ctx.tenantId(), childNum, parent.get("channel"), parent.get("customer"),
                targetWarehouseId, childUnits, childTotal, parent.get("sla_deadline"), parent.get("sla_due_at"),
                parent.get("priority"), parentNum
        );

        for (Map<String, Object> l : shortLines) {
            int allocated = ((Number) l.get("allocated")).intValue();
            int qty = ((Number) l.get("qty")).intValue();
            int rem = Math.max(1, qty - allocated);
            jdbc.update(
                    "INSERT INTO sales_order_lines (id, tenant_id, order_id, sku, name, qty, allocated, price) VALUES (?, ?, ?, ?, ?, ?, 0, ?)",
                    UUID.randomUUID().toString(), ctx.tenantId(), childId, l.get("sku"), l.get("name"), rem, l.get("price")
            );
            if (allocated > 0) {
                jdbc.update("UPDATE sales_order_lines SET qty = ? WHERE id = ?", allocated, l.get("id"));
            }
        }

        Map<String, Object> allocChild = allocateSingleOrder(ctx, childId);
        addTimeline(ctx.tenantId(), parentId, "DOM_SPLIT", "Split child order " + childNum + " to warehouse " + targetWarehouseId, ctx.email());
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_OMS_ORDERS, parentNum,
                "ORDER_SPLIT", "OMS", "Split " + parentNum + " -> " + childNum,
                Map.of("parentOrderId", parentId, "childOrderId", childId, "childOrderNumber", childNum));

        return ApiResponse.ok(Map.of("parentOrderNumber", parentNum, "childOrder", allocChild));
    }

    @PostMapping("/{id}/reroute")
    @Transactional
    public ApiResponse<Map<String, Object>> reroute(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_SPLIT);
        String targetWarehouseId = JsonUtils.str(body, "targetWarehouseId", "");
        Map<String, Object> order = findOrder(ctx.tenantId(), id);
        String orderId = String.valueOf(order.get("id"));
        releaseReservedStock(ctx, orderId, String.valueOf(order.get("warehouse_id")), String.valueOf(order.get("order_number")));
        jdbc.update("UPDATE sales_orders SET warehouse_id = ?, status = 'NEW', exception_reason = NULL, version = version + 1, updated_at = NOW() WHERE id = ?",
                targetWarehouseId, orderId);
        addTimeline(ctx.tenantId(), orderId, "ORDER_REROUTED", "Rerouted to warehouse " + targetWarehouseId, ctx.email());
        return ApiResponse.ok(allocateSingleOrder(ctx, orderId));
    }

    @PostMapping("/{id}/cancel")
    @Transactional
    public ApiResponse<Map<String, Object>> cancel(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        Map<String, Object> order = findOrder(ctx.tenantId(), id);
        String orderId = String.valueOf(order.get("id"));
        releaseReservedStock(ctx, orderId, String.valueOf(order.get("warehouse_id")), String.valueOf(order.get("order_number")));
        jdbc.update("UPDATE sales_orders SET status = 'CANCELLED', version = version + 1, updated_at = NOW() WHERE id = ?", orderId);
        addTimeline(ctx.tenantId(), orderId, "ORDER_CANCELLED", "Order cancelled and reserved stock released", ctx.email());
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_OMS_ORDERS, String.valueOf(order.get("order_number")),
                "ORDER_CANCELLED", "OMS", "Cancelled order " + order.get("order_number"), Map.of("orderId", orderId));
        return ApiResponse.ok(Map.of("id", orderId, "status", "CANCELLED"));
    }

    @PatchMapping("/{id}/status")
    @Transactional
    public ApiResponse<Map<String, Object>> updateStatus(@PathVariable String id, @RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_CREATE);
        String status = JsonUtils.str(body, "status", "").toUpperCase();
        Map<String, Object> order = findOrder(ctx.tenantId(), id);
        String orderId = String.valueOf(order.get("id"));
        jdbc.update("UPDATE sales_orders SET status = ?, version = version + 1, updated_at = NOW() WHERE id = ?", status, orderId);
        addTimeline(ctx.tenantId(), orderId, "STATUS_CHANGED", "Status changed to " + status, ctx.email());
        return ApiResponse.ok(Map.of("id", orderId, "status", status));
    }

    @GetMapping("/{id}/invoice")
    public ApiResponse<Map<String, Object>> invoice(@PathVariable String id) {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_READ);
        Map<String, Object> order = findOrder(ctx.tenantId(), id);
        double subtotal = ((Number) order.get("total_amount")).doubleValue();
        double gst = Math.round(subtotal * 0.18 * 100.0) / 100.0;
        return ApiResponse.ok(Map.of(
                "invoiceNumber", "INV-" + order.get("order_number"),
                "orderNumber", order.get("order_number"),
                "customer", order.get("customer"),
                "subtotal", subtotal,
                "gstRatePct", 18,
                "gstAmount", gst,
                "grandTotal", subtotal + gst
        ));
    }

    @GetMapping("/export.csv")
    public ResponseEntity<String> exportCsv() {
        AuthContext ctx = guard.requireModuleAndPermission(SecurityConstants.MOD_OMS, SecurityConstants.PERM_OMS_READ);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT order_number, channel, customer, warehouse_id, total_amount, priority, status FROM sales_orders WHERE tenant_id = ? ORDER BY created_at DESC LIMIT 1000",
                ctx.tenantId()
        );
        StringBuilder sb = new StringBuilder("orderNumber,channel,customer,warehouseId,totalAmount,priority,status\n");
        for (Map<String, Object> r : rows) {
            sb.append(SecurityConstants.csvCell(r.get("order_number"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("channel"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("customer"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("warehouse_id"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("total_amount"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("priority"))).append(',')
                    .append(SecurityConstants.csvCell(r.get("status"))).append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"orders.csv\"")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(sb.toString());
    }

    private Map<String, Object> allocateSingleOrder(AuthContext ctx, String idOrNum) {
        Map<String, Object> order = findOrder(ctx.tenantId(), idOrNum);
        String orderId = String.valueOf(order.get("id"));
        String orderNum = String.valueOf(order.get("order_number"));
        String whId = String.valueOf(order.get("warehouse_id"));
        guard.assertWarehouseScope(ctx, whId);

        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT * FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), orderId
        );
        boolean allFull = true;
        boolean anyAllocated = false;
        List<String> shortages = new ArrayList<>();

        for (Map<String, Object> line : lines) {
            String sku = String.valueOf(line.get("sku"));
            int needed = ((Number) line.get("qty")).intValue() - ((Number) line.get("allocated")).intValue();
            if (needed <= 0) {
                anyAllocated = true;
                continue;
            }
            List<Map<String, Object>> inv = jdbc.queryForList(
                    "SELECT id, on_hand, reserved, available FROM inventory_balances " +
                            "WHERE tenant_id = ? AND sku = ? AND warehouse_id = ? FOR UPDATE",
                    ctx.tenantId(), sku, whId
            );
            int avail = inv.isEmpty() ? 0 : ((Number) inv.get(0).get("available")).intValue();
            int take = Math.min(needed, Math.max(avail, 0));
            if (take > 0) {
                jdbc.update(
                        "UPDATE inventory_balances SET reserved = reserved + ?, available = available - ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                        take, take, inv.get(0).get("id")
                );
                jdbc.update("UPDATE sales_order_lines SET allocated = allocated + ? WHERE id = ?", take, line.get("id"));
                jdbc.update(
                        "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) " +
                                "VALUES (?, ?, ?, ?, 'RESERVE', ?, 'ORDER', ?, 'Order stock reservation', ?)",
                        UUID.randomUUID().toString(), ctx.tenantId(), sku, whId, -take, orderNum, ctx.email()
                );
                anyAllocated = true;
            }
            if (take < needed) {
                allFull = false;
                shortages.add(sku + " short " + (needed - take));
            }
        }

        String nextStatus = allFull ? "ALLOCATED" : anyAllocated ? "PARTIALLY_ALLOCATED" : "EXCEPTION";
        String reason = shortages.isEmpty() ? null : String.join(", ", shortages);
        jdbc.update(
                "UPDATE sales_orders SET status = ?, exception_reason = ?, version = version + 1, updated_at = NOW() WHERE id = ?",
                nextStatus, reason, orderId
        );
        addTimeline(ctx.tenantId(), orderId, "ORDER_" + nextStatus,
                reason == null ? "Order fully allocated" : "Shortage: " + reason, ctx.email());
        events.enqueueOutbox(ctx.tenantId(), SecurityConstants.TOPIC_OMS_ORDERS, orderNum,
                "ORDER_" + nextStatus, "OMS", orderNum + " -> " + nextStatus,
                Map.of("orderId", orderId, "status", nextStatus, "reason", reason == null ? "" : reason));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", orderId);
        out.put("orderNumber", orderNum);
        out.put("status", nextStatus);
        out.put("exceptionReason", reason);
        return out;
    }

    private void releaseReservedStock(AuthContext ctx, String orderId, String whId, String orderNum) {
        List<Map<String, Object>> lines = jdbc.queryForList(
                "SELECT id, sku, allocated FROM sales_order_lines WHERE tenant_id = ? AND order_id = ?",
                ctx.tenantId(), orderId
        );
        for (Map<String, Object> line : lines) {
            int alloc = ((Number) line.get("allocated")).intValue();
            if (alloc <= 0) continue;
            String sku = String.valueOf(line.get("sku"));
            jdbc.update(
                    "UPDATE inventory_balances SET reserved = GREATEST(reserved - ?, 0), available = LEAST(on_hand, available + ?), version = version + 1, updated_at = NOW() " +
                            "WHERE tenant_id = ? AND sku = ? AND warehouse_id = ?",
                    alloc, alloc, ctx.tenantId(), sku, whId
            );
            jdbc.update("UPDATE sales_order_lines SET allocated = 0 WHERE id = ?", line.get("id"));
            jdbc.update(
                    "INSERT INTO stock_movements (id, tenant_id, sku, warehouse_id, movement_type, qty_delta, reference_type, reference_id, reason, actor_email) " +
                            "VALUES (?, ?, ?, ?, 'RELEASE', ?, 'ORDER', ?, 'Released reservation', ?)",
                    UUID.randomUUID().toString(), ctx.tenantId(), sku, whId, alloc, orderNum, ctx.email()
            );
        }
    }

    private Map<String, Object> findOrder(String tenantId, String idOrNumber) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM sales_orders WHERE tenant_id = ? AND (id = ? OR order_number = ?)",
                tenantId, idOrNumber, idOrNumber
        );
        if (rows.isEmpty()) throw new ApiException("NOT_FOUND", "Order not found", HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    private void addTimeline(String tenantId, String orderId, String type, String message, String actor) {
        jdbc.update(
                "INSERT INTO order_timeline (id, tenant_id, order_id, event_type, message, actor) VALUES (?, ?, ?, ?, ?, ?)",
                UUID.randomUUID().toString(), tenantId, orderId, type, message, actor
        );
    }
}
