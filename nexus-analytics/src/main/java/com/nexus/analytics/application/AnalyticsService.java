package com.nexus.analytics.application;

import com.nexus.shared.tenant.TenantContext;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
public class AnalyticsService {

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true)
    public DashboardKpis getDashboardKpis() {
        UUID tenantId = TenantContext.requireTenantId();

        long totalOrders = countQuery("SELECT COUNT(*) FROM oms.sales_orders WHERE tenant_id = :tid", tenantId);
        long exceptionOrders = countQuery("SELECT COUNT(*) FROM oms.sales_orders WHERE tenant_id = :tid AND status = 'EXCEPTION'", tenantId);
        BigDecimal totalRevenue = (BigDecimal) em.createNativeQuery(
                        "SELECT COALESCE(SUM(total_amount), 0) FROM oms.sales_orders WHERE tenant_id = :tid AND status <> 'CANCELLED'")
                .setParameter("tid", tenantId)
                .getSingleResult();
        long lowStockSkus = countQuery(
                "SELECT COUNT(*) FROM inventory.stock_balances WHERE tenant_id = :tid AND (on_hand_quantity - reserved_quantity) <= reorder_point",
                tenantId);
        long activeShipments = countQuery(
                "SELECT COUNT(*) FROM logistics.shipments WHERE tenant_id = :tid AND status IN ('CREATED','MANIFESTED','IN_TRANSIT')",
                tenantId);
        long openPurchaseOrders = countQuery(
                "SELECT COUNT(*) FROM procurement.purchase_orders WHERE tenant_id = :tid AND status IN ('DRAFT','SUBMITTED','APPROVED','PARTIALLY_RECEIVED')",
                tenantId);

        return new DashboardKpis(totalOrders, exceptionOrders, totalRevenue, lowStockSkus, activeShipments, openPurchaseOrders);
    }

    @Transactional(readOnly = true)
    public String exportOrdersCsv() {
        UUID tenantId = TenantContext.requireTenantId();
        @SuppressWarnings("unchecked")
        var rows = em.createNativeQuery(
                        "SELECT order_number, channel, customer_name, status, total_amount, currency, created_at " +
                                "FROM oms.sales_orders WHERE tenant_id = :tid ORDER BY created_at DESC LIMIT 1000")
                .setParameter("tid", tenantId)
                .getResultList();

        StringBuilder sb = new StringBuilder("order_number,channel,customer_name,status,total_amount,currency,created_at\n");
        for (Object obj : rows) {
            Object[] r = (Object[]) obj;
            sb.append(csv(r[0])).append(',').append(csv(r[1])).append(',').append(csv(r[2])).append(',')
                    .append(csv(r[3])).append(',').append(r[4]).append(',').append(csv(r[5])).append(',').append(r[6]).append('\n');
        }
        return sb.toString();
    }

    private long countQuery(String sql, UUID tenantId) {
        return ((Number) em.createNativeQuery(sql).setParameter("tid", tenantId).getSingleResult()).longValue();
    }

    private String csv(Object v) {
        return v == null ? "" : "\"" + v.toString().replace("\"", "\"\"") + "\"";
    }

    public record DashboardKpis(
            long totalOrders, long exceptionOrders, BigDecimal totalRevenue,
            long lowStockSkus, long activeShipments, long openPurchaseOrders
    ) {}
}
