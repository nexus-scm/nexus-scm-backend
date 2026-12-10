package com.nexus.ai.application;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Extension port for future ML/AI demand forecasting integration (SageMaker / external ML service).
 */
public interface DemandForecastPort {
    List<ForecastPoint> forecastSkuDemand(UUID tenantId, String sku, int horizonDays);

    record ForecastPoint(LocalDate date, int predictedUnits, double confidenceScore) {}
}
