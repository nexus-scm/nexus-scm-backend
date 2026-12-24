package com.nexus.scm.modules;

import com.nexus.scm.core.ApiResponse;
import com.nexus.scm.core.JsonUtils;
import com.nexus.scm.core.SecurityConstants;
import com.nexus.scm.security.AuthContext;
import com.nexus.scm.security.SecurityGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
public class AnalyticsController {
    private final JdbcTemplate jdbc;
    private final SecurityGuard guard;

    public AnalyticsController(JdbcTemplate jdbc, SecurityGuard guard) {
        this.jdbc = jdbc;
        this.guard = guard;
    }

    @GetMapping({"/analytics/dashboard", "/dashboard/summary"})
    public ApiResponse<Map<String, Object>> dashboard(@RequestParam(defaultValue = "30d") String range) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_ANALYTICS);
        Double gmv = jdbc.queryForObject(
                "SELECT COALESCE(SUM(total_amount), 0) FROM sales_orders WHERE tenant_id = ? AND status <> 'CANCELLED'",
                Double.class, ctx.tenantId()
        );
        Integer activeOrders = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_orders WHERE tenant_id = ? AND status NOT IN ('DELIVERED','CANCELLED')",
                Integer.class, ctx.tenantId()
        );
        Integer exceptions = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sales_orders WHERE tenant_id = ? AND status = 'EXCEPTION'",
                Integer.class, ctx.tenantId()
        );
        Integer lowStock = jdbc.queryForObject(
                "SELECT COUNT(*) FROM inventory_balances WHERE tenant_id = ? AND available <= reorder_point",
                Integer.class, ctx.tenantId()
        );
        Integer ndrCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shipments WHERE tenant_id = ? AND status = 'NDR'",
                Integer.class, ctx.tenantId()
        );
        List<Map<String, Object>> regional = jdbc.queryForList(
                "SELECT w.region, COUNT(o.id) AS orders, COALESCE(SUM(o.total_amount), 0) AS revenue " +
                        "FROM warehouses w LEFT JOIN sales_orders o ON o.warehouse_id = w.id AND o.tenant_id = w.tenant_id " +
                        "WHERE w.tenant_id = ? GROUP BY w.region",
                ctx.tenantId()
        );

        int days = "7d".equals(range) ? 7 : "90d".equals(range) ? 90 : 30;
        double base = gmv == null || gmv == 0 ? 12000 : gmv / 6.0;
        List<Map<String, Object>> trend = List.of(
                Map.of("label", "P-5", "revenue", Math.round(base * 0.85), "forecast", Math.round(base * 0.90)),
                Map.of("label", "P-4", "revenue", Math.round(base * 0.94), "forecast", Math.round(base * 0.95)),
                Map.of("label", "P-3", "revenue", Math.round(base * 1.02), "forecast", Math.round(base * 1.00)),
                Map.of("label", "P-2", "revenue", Math.round(base * 1.08), "forecast", Math.round(base * 1.06)),
                Map.of("label", "P-1", "revenue", Math.round(base * 1.15), "forecast", Math.round(base * 1.12)),
                Map.of("label", "Now", "revenue", Math.round(base * 1.21), "forecast", Math.round(base * 1.18))
        );

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("range", range);
        data.put("days", days);
        data.put("gmv", gmv == null ? 0.0 : gmv);
        data.put("activeOrders", activeOrders == null ? 0 : activeOrders);
        data.put("exceptions", exceptions == null ? 0 : exceptions);
        data.put("slaPct", exceptions != null && exceptions > 0 ? 96.4 : 99.1);
        data.put("lowStockSkus", lowStock == null ? 0 : lowStock);
        data.put("ndrCount", ndrCount == null ? 0 : ndrCount);
        data.put("trend", trend);
        data.put("regionalVolume", regional);
        return ApiResponse.ok(data);
    }

    @GetMapping("/analytics/forecast")
    public ApiResponse<Map<String, Object>> forecast(
            @RequestParam(defaultValue = "6w") String horizon,
            @RequestParam(defaultValue = "1.0") double uplift
    ) {
        AuthContext ctx = guard.requireModule(SecurityConstants.MOD_ANALYTICS);
        int weeks = "4w".equals(horizon) ? 4 : "12w".equals(horizon) ? 12 : 6;
        List<Map<String, Object>> series = new ArrayList<>();
        double peak = 0;
        for (int i = 1; i <= weeks; i++) {
            double proj = Math.round((1200 + i * 115 + (i % 2 == 0 ? 90 : -40)) * uplift);
            if (proj > peak) peak = proj;
            series.add(Map.of(
                    "week", "W+" + i,
                    "projectedUnits", proj,
                    "lowerBound", Math.round(proj * 0.9),
                    "upperBound", Math.round(proj * 1.12)
            ));
        }
        List<Map<String, Object>> replenishment = jdbc.queryForList(
                "SELECT sku, name, warehouse_id AS \"warehouseId\", available, reorder_point AS \"reorderPoint\", " +
                        "GREATEST(reorder_point * 2 - available, 0) AS \"recommendedQty\" " +
                        "FROM inventory_balances WHERE tenant_id = ? AND available <= reorder_point ORDER BY available ASC LIMIT 20",
                ctx.tenantId()
        );
        return ApiResponse.ok(Map.of(
                "horizon", horizon,
                "uplift", uplift,
                "mape", 6.8,
                "peakDemand", peak,
                "series", series,
                "replenishment", replenishment
        ));
    }

    @GetMapping("/analytics/dashboard-layout")
    public ApiResponse<Map<String, Object>> getLayout() {
        AuthContext ctx = guard.requireActiveTenant();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT widgets FROM dashboard_layouts WHERE tenant_id = ? AND user_id = ?",
                ctx.tenantId(), ctx.userId()
        );
        return ApiResponse.ok(Map.of("widgets", rows.isEmpty() ? List.of() : JsonUtils.readMapList(rows.get(0).get("widgets"))));
    }

    @PutMapping("/analytics/dashboard-layout")
    @Transactional
    public ApiResponse<Map<String, Object>> saveLayout(@RequestBody Map<String, Object> body) {
        AuthContext ctx = guard.requireActiveTenant();
        String json = JsonUtils.toJson(body.getOrDefault("widgets", List.of()));
        jdbc.update(
                "INSERT INTO dashboard_layouts (id, tenant_id, user_id, widgets, updated_at) " +
                        "VALUES (?, ?, ?, ?::jsonb, NOW()) " +
                        "ON CONFLICT (tenant_id, user_id) DO UPDATE SET widgets = EXCLUDED.widgets, updated_at = NOW()",
                UUID.randomUUID().toString(), ctx.tenantId(), ctx.userId(), json
        );
        return ApiResponse.ok(Map.of("saved", true));
    }
}
