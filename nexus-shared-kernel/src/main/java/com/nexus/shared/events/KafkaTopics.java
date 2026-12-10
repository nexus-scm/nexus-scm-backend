package com.nexus.shared.events;

/**
 * Versioned domain-oriented Kafka topic names.
 */
public final class KafkaTopics {

    private KafkaTopics() {
    }

    public static final String ORDER_EVENTS_V1 = "nexus.order.events.v1";
    public static final String INVENTORY_EVENTS_V1 = "nexus.inventory.events.v1";
    public static final String PRODUCT_EVENTS_V1 = "nexus.product.events.v1";
    public static final String WAREHOUSE_EVENTS_V1 = "nexus.warehouse.events.v1";
    public static final String PROCUREMENT_EVENTS_V1 = "nexus.procurement.events.v1";
    public static final String LOGISTICS_EVENTS_V1 = "nexus.logistics.events.v1";
    public static final String MARKETPLACE_EVENTS_V1 = "nexus.marketplace.events.v1";
    public static final String RECONCILIATION_EVENTS_V1 = "nexus.reconciliation.events.v1";
    public static final String PLATFORM_EVENTS_V1 = "nexus.platform.events.v1";
}
