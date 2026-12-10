package com.nexus.ai.application;

import com.nexus.analytics.application.AnalyticsService;
import com.nexus.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Grounded read-only Copilot tool layer (ADR-006).
 * Validates tenant context and returns deterministic operational facts; never mutates state.
 */
@Service
public class AiCopilotToolService {

    private final AnalyticsService analyticsService;

    public AiCopilotToolService(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @Transactional(readOnly = true)
    public CopilotResponse answerOperationalQuery(String question) {
        TenantContext.requireTenantId();
        AnalyticsService.DashboardKpis kpis = analyticsService.getDashboardKpis();
        String summary = String.format(
                "Grounded tenant snapshot: %d total orders (%d in EXCEPTION), %d low-stock SKUs, %d active shipments, %d open POs.",
                kpis.totalOrders(), kpis.exceptionOrders(), kpis.lowStockSkus(),
                kpis.activeShipments(), kpis.openPurchaseOrders()
        );
        return new CopilotResponse(question, summary, kpis, false);
    }

    public record CopilotResponse(String question, String groundedSummary, AnalyticsService.DashboardKpis snapshot, boolean stateMutated) {}
}
