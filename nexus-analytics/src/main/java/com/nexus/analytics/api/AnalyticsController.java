package com.nexus.analytics.api;

import com.nexus.analytics.application.AnalyticsService;
import com.nexus.shared.api.ApiResponse;
import com.nexus.shared.security.Permissions;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/dashboard")
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "') or hasAuthority('" + Permissions.OMS_ORDER_VIEW + "')")
    public ApiResponse<AnalyticsService.DashboardKpis> dashboard() {
        return ApiResponse.ok(analyticsService.getDashboardKpis());
    }

    @GetMapping("/reports/orders.csv")
    @PreAuthorize("hasAuthority('" + Permissions.ANALYTICS_REPORT_VIEW + "')")
    public ResponseEntity<String> exportOrdersCsv() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=nexus-orders-report.csv")
                .contentType(MediaType.parseMediaType("text/csv"))
                .body(analyticsService.exportOrdersCsv());
    }
}
