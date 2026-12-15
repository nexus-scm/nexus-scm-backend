import {
  boolean,
  doublePrecision,
  index,
  integer,
  jsonb,
  pgTable,
  text,
  timestamp,
  uniqueIndex,
} from 'drizzle-orm/pg-core';

// 1. TENANTS (Platform Control Plane)
export const tenants = pgTable('tenants', {
  id: text('id').primaryKey(),
  code: text('code').notNull().unique(),
  name: text('name').notNull(),
  portalName: text('portal_name').notNull(),
  accentColor: text('accent_color').notNull().default('#2563EB'),
  plan: text('plan').notNull().default('Starter'), // Starter | Growth | Enterprise
  region: text('region').notNull().default('US-EAST'),
  activeUsers: integer('active_users').notNull().default(1),
  seatLimit: integer('seat_limit').notNull().default(25),
  monthlyOrders: integer('monthly_orders').notNull().default(0),
  orderQuota: integer('order_quota').notNull().default(25000),
  mrr: doublePrecision('mrr').notNull().default(1500),
  customDomain: text('custom_domain'),
  ssoEnabled: boolean('sso_enabled').notNull().default(false),
  mfaRequired: boolean('mfa_required').notNull().default(false),
  enabledModules: jsonb('enabled_modules').$type<string[]>().notNull().default([]),
  status: text('status').notNull().default('ACTIVE'), // ACTIVE | SUSPENDED
  createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
});

// 2. TENANT USERS & AUTH
export const tenantUsers = pgTable(
  'tenant_users',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id')
      .notNull()
      .references(() => tenants.id, { onDelete: 'cascade' }),
    firebaseUid: text('firebase_uid').unique(),
    fullName: text('full_name').notNull(),
    email: text('email').notNull().unique(),
    passwordHash: text('password_hash').notNull(),
    role: text('role').notNull(),
    warehouseScope: text('warehouse_scope'),
    mfaEnabled: boolean('mfa_enabled').notNull().default(false),
    lastActive: timestamp('last_active', { withTimezone: true }),
    status: text('status').notNull().default('ACTIVE'), // ACTIVE | INVITED | SUSPENDED
    tokenVersion: integer('token_version').notNull().default(1),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_tenant_users_tenant').on(t.tenantId, t.email)],
);

// 3. REFRESH TOKENS (Rotation & Blacklisting)
export const refreshTokens = pgTable(
  'refresh_tokens',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    userId: text('user_id')
      .notNull()
      .references(() => tenantUsers.id, { onDelete: 'cascade' }),
    tokenHash: text('token_hash').notNull().unique(),
    familyId: text('family_id').notNull(),
    expiresAt: timestamp('expires_at', { withTimezone: true }).notNull(),
    revoked: boolean('revoked').notNull().default(false),
    replacedByHash: text('replaced_by_hash'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_refresh_tokens_family').on(t.tenantId, t.familyId)],
);

// 4. RBAC POLICIES (Per-tenant role -> permissions matrix)
export const rbacPolicies = pgTable(
  'rbac_policies',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id')
      .notNull()
      .references(() => tenants.id, { onDelete: 'cascade' }),
    role: text('role').notNull(),
    permissions: jsonb('permissions').$type<string[]>().notNull().default([]),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_rbac_tenant_role').on(t.tenantId, t.role)],
);

// 5. AUDIT LOGS (Append-only immutable audit trail)
export const auditLogs = pgTable(
  'audit_logs',
  {
    id: text('id').primaryKey(),
    timestamp: timestamp('timestamp', { withTimezone: true }).defaultNow().notNull(),
    tenantId: text('tenant_id').notNull(),
    actorEmail: text('actor_email').notNull(),
    actorRole: text('actor_role').notNull(),
    impersonatedBy: text('impersonated_by'),
    action: text('action').notNull(),
    target: text('target').notNull(),
    severity: text('severity').notNull().default('INFO'), // INFO | SECURITY | GOVERNANCE
    beforeState: jsonb('before_state').$type<Record<string, unknown>>(),
    afterState: jsonb('after_state').$type<Record<string, unknown>>(),
    ipAddress: text('ip_address'),
    requestId: text('request_id'),
    metadata: jsonb('metadata').$type<Record<string, unknown>>().default({}),
  },
  (t) => [index('idx_audit_logs_tenant_ts').on(t.tenantId, t.timestamp)],
);

// 6. DASHBOARD LAYOUTS
export const dashboardLayouts = pgTable(
  'dashboard_layouts',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    userId: text('user_id').notNull(),
    widgets: jsonb('widgets')
      .$type<Array<{ id: string; title: string; visible: boolean; colSpan: number; order: number }>>()
      .notNull()
      .default([]),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_dashboard_layout_tenant_user').on(t.tenantId, t.userId)],
);

// 7. NOTIFICATIONS & APPROVALS
export const notifications = pgTable(
  'notifications',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    title: text('title').notNull(),
    message: text('message').notNull(),
    type: text('type').notNull(), // PO_APPROVAL | ORDER_APPROVAL | SETTLEMENT_APPROVAL | ALERT
    entityType: text('entity_type').notNull(),
    entityId: text('entity_id').notNull(),
    status: text('status').notNull().default('PENDING'), // PENDING | APPROVED | DISMISSED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_notifications_tenant_status').on(t.tenantId, t.status)],
);

// 8. WAREHOUSES (WMS)
export const warehouses = pgTable(
  'warehouses',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    code: text('code').notNull(),
    name: text('name').notNull(),
    region: text('region').notNull(),
    utilizationPct: integer('utilization_pct').notNull().default(65),
    activeWaves: integer('active_waves').notNull().default(0),
    openGrns: integer('open_grns').notNull().default(0),
    pickRatePerHr: integer('pick_rate_per_hr').notNull().default(180),
    dockDoorsTotal: integer('dock_doors_total').notNull().default(16),
    dockDoorsActive: integer('dock_doors_active').notNull().default(8),
    status: text('status').notNull().default('ACTIVE'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_warehouses_tenant_code').on(t.tenantId, t.code)],
);

// 9. BIN LOCATIONS (WMS)
export const binLocations = pgTable(
  'bin_locations',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    zone: text('zone').notNull(),
    aisle: text('aisle').notNull(),
    bin: text('bin').notNull(),
    type: text('type').notNull().default('PICK_FACE'),
    capacityPct: integer('capacity_pct').notNull().default(50),
    skuAssigned: text('sku_assigned'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_bin_locations_tenant_wh').on(t.tenantId, t.warehouseId)],
);

// 10. INVENTORY BALANCES (IMS — Optimistic Locking via version)
export const inventoryBalances = pgTable(
  'inventory_balances',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    sku: text('sku').notNull(),
    name: text('name').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    batch: text('batch'),
    binLocation: text('bin_location').notNull(),
    abcClass: text('abc_class').notNull().default('A'),
    onHand: integer('on_hand').notNull().default(0),
    reserved: integer('reserved').notNull().default(0),
    available: integer('available').notNull().default(0),
    reorderPoint: integer('reorder_point').notNull().default(20),
    unitCost: doublePrecision('unit_cost').notNull().default(0),
    expiryDate: text('expiry_date'),
    lastCycleCount: text('last_cycle_count'),
    channelBuffers: jsonb('channel_buffers')
      .$type<{ shopify: number; amazon: number; edi: number }>()
      .notNull()
      .default({ shopify: 5, amazon: 5, edi: 5 }),
    status: text('status').notNull().default('IN_STOCK'),
    version: integer('version').notNull().default(1),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_inventory_tenant_sku_wh').on(t.tenantId, t.sku, t.warehouseId)],
);

// 11. LOT BATCHES (FEFO & Serial Tracking)
export const lotBatches = pgTable(
  'lot_batches',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    lotNumber: text('lot_number').notNull(),
    sku: text('sku').notNull(),
    productName: text('product_name').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    binLocation: text('bin_location').notNull(),
    mfgDate: text('mfg_date').notNull(),
    expiryDate: text('expiry_date').notNull(),
    qtyOnHand: integer('qty_on_hand').notNull().default(0),
    serialTracking: boolean('serial_tracking').notNull().default(false),
    serials: jsonb('serials').$type<string[]>().notNull().default([]),
    status: text('status').notNull().default('ACTIVE'), // ACTIVE | EXPIRING_SOON | QUARANTINED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_lot_batches_tenant_sku').on(t.tenantId, t.sku)],
);

// 12. PRODUCT BUNDLES / VIRTUAL KITS
export const productBundles = pgTable(
  'product_bundles',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    kitSku: text('kit_sku').notNull(),
    name: text('name').notNull(),
    channelPrice: doublePrecision('channel_price').notNull().default(0),
    warehouseId: text('warehouse_id').notNull(),
    components: jsonb('components')
      .$type<Array<{ sku: string; name?: string; qty: number }>>()
      .notNull()
      .default([]),
    status: text('status').notNull().default('ACTIVE'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_bundles_tenant_kitsku').on(t.tenantId, t.kitSku)],
);

// 13. CYCLE COUNT TASKS
export const cycleCountTasks = pgTable(
  'cycle_count_tasks',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    taskNumber: text('task_number').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    binLocation: text('bin_location').notNull(),
    sku: text('sku').notNull(),
    systemQty: integer('system_qty').notNull().default(0),
    countedQty: integer('counted_qty'),
    assignedTo: text('assigned_to').notNull(),
    status: text('status').notNull().default('PENDING'), // PENDING | VARIANCE | APPROVED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_cycle_counts_tenant_status').on(t.tenantId, t.status)],
);

// 14. STOCK MOVEMENTS (Immutable Inventory Ledger)
export const stockMovements = pgTable(
  'stock_movements',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    sku: text('sku').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    movementType: text('movement_type').notNull(),
    qtyDelta: integer('qty_delta').notNull(),
    referenceType: text('reference_type').notNull(),
    referenceId: text('reference_id').notNull(),
    reason: text('reason').notNull(),
    actorEmail: text('actor_email').notNull(),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_stock_movements_tenant_sku').on(t.tenantId, t.sku, t.createdAt)],
);

// 15. SALES ORDERS (OMS — Optimistic Locking via version)
export const salesOrders = pgTable(
  'sales_orders',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    orderNumber: text('order_number').notNull(),
    channel: text('channel').notNull(), // Shopify | Amazon | B2B EDI | Direct | Flipkart | Store POS
    customer: text('customer').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    itemsCount: integer('items_count').notNull().default(0),
    totalAmount: doublePrecision('total_amount').notNull().default(0),
    slaDeadline: text('sla_deadline').notNull(),
    slaDueAt: timestamp('sla_due_at', { withTimezone: true }).notNull(),
    priority: text('priority').notNull().default('STANDARD'), // STANDARD | EXPRESS | SAME_DAY
    status: text('status').notNull().default('NEW'), // NEW | ALLOCATED | PARTIALLY_ALLOCATED | PICKING | SHIPPED | DELIVERED | EXCEPTION | CANCELLED
    exceptionReason: text('exception_reason'),
    parentOrderNumber: text('parent_order_number'),
    splitLabel: text('split_label'),
    waveNumber: text('wave_number'),
    awb: text('awb'),
    carrier: text('carrier'),
    packedWeightKg: doublePrecision('packed_weight_kg'),
    boxType: text('box_type'),
    version: integer('version').notNull().default(1),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [
    uniqueIndex('uq_orders_tenant_num').on(t.tenantId, t.orderNumber),
    index('idx_orders_tenant_status').on(t.tenantId, t.status),
  ],
);

// 16. SALES ORDER LINES
export const salesOrderLines = pgTable(
  'sales_order_lines',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    orderId: text('order_id')
      .notNull()
      .references(() => salesOrders.id, { onDelete: 'cascade' }),
    sku: text('sku').notNull(),
    name: text('name').notNull(),
    qty: integer('qty').notNull(),
    allocated: integer('allocated').notNull().default(0),
    price: doublePrecision('price').notNull(),
  },
  (t) => [index('idx_order_lines_tenant_order').on(t.tenantId, t.orderId)],
);

// 17. ORDER TIMELINE
export const orderTimeline = pgTable(
  'order_timeline',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    orderId: text('order_id')
      .notNull()
      .references(() => salesOrders.id, { onDelete: 'cascade' }),
    eventType: text('event_type').notNull(),
    message: text('message').notNull(),
    actor: text('actor').notNull(),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_order_timeline_tenant_order').on(t.tenantId, t.orderId)],
);

// 18. INBOUND GRNs (WMS)
export const inboundGrns = pgTable(
  'inbound_grns',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    grnNumber: text('grn_number').notNull(),
    poNumber: text('po_number').notNull(),
    supplier: text('supplier').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    sku: text('sku').notNull(),
    receivedQty: integer('received_qty').notNull().default(0),
    expectedQty: integer('expected_qty').notNull().default(0),
    dock: text('dock').notNull(),
    putawayBin: text('putaway_bin').notNull(),
    status: text('status').notNull().default('RECEIVED'), // RECEIVED | PUTAWAY_COMPLETED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_inbound_grns_tenant_wh').on(t.tenantId, t.warehouseId)],
);

// 19. PICKING WAVES (WMS)
export const pickingWaves = pgTable(
  'picking_waves',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    waveNumber: text('wave_number').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    zone: text('zone').notNull(),
    orderIds: jsonb('order_ids').$type<string[]>().notNull().default([]),
    units: integer('units').notNull().default(0),
    pickerTeam: text('picker_team').notNull(),
    progressPct: integer('progress_pct').notNull().default(0),
    strategy: text('strategy').notNull(), // Batch Pick | Zone Pick | Waveless Continuous | Single-Line Express
    status: text('status').notNull().default('NEW'), // NEW | PICKING | COMPLETED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_picking_waves_tenant_wh').on(t.tenantId, t.warehouseId)],
);

// 20. YARD APPOINTMENTS (WMS)
export const yardAppointments = pgTable(
  'yard_appointments',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    appointmentNumber: text('appointment_number').notNull(),
    carrier: text('carrier').notNull(),
    trailerId: text('trailer_id').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    dock: text('dock').notNull(),
    type: text('type').notNull(), // INBOUND | OUTBOUND
    scheduledTime: text('scheduled_time').notNull(),
    poOrManifest: text('po_or_manifest').notNull(),
    status: text('status').notNull().default('SCHEDULED'), // SCHEDULED | CHECKED_IN | AT_DOCK | DEPARTED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_yard_appointments_tenant_wh').on(t.tenantId, t.warehouseId)],
);

// 21. CARRIER RATE CARDS (TMS)
export const carrierRateCards = pgTable(
  'carrier_rate_cards',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    carrier: text('carrier').notNull(),
    service: text('service').notNull(),
    baseRate: doublePrecision('base_rate').notNull(),
    perKgRate: doublePrecision('per_kg_rate').notNull(),
    etaDays: integer('eta_days').notNull(),
    reliabilityPct: doublePrecision('reliability_pct').notNull().default(98.5),
    zones: jsonb('zones').$type<string[]>().notNull().default([]),
  },
  (t) => [index('idx_carrier_rates_tenant').on(t.tenantId, t.carrier)],
);

// 22. SHIPMENTS (TMS)
export const shipments = pgTable(
  'shipments',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    awb: text('awb').notNull(),
    orderNumber: text('order_number').notNull(),
    carrier: text('carrier').notNull(),
    service: text('service').notNull(),
    manifest: text('manifest').notNull(),
    destination: text('destination').notNull(),
    eta: text('eta').notNull(),
    cost: doublePrecision('cost').notNull().default(0),
    weightKg: doublePrecision('weight_kg').notNull().default(1),
    attempts: integer('attempts').notNull().default(1),
    ndrReason: text('ndr_reason'),
    manifestClosed: boolean('manifest_closed').notNull().default(false),
    status: text('status').notNull().default('IN_TRANSIT'), // IN_TRANSIT | DELIVERED | NDR | EXCEPTION | RTO
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [
    uniqueIndex('uq_shipments_tenant_awb').on(t.tenantId, t.awb),
    index('idx_shipments_tenant_status').on(t.tenantId, t.status),
  ],
);

// 23. SUPPLIERS (PROCUREMENT)
export const suppliers = pgTable(
  'suppliers',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    code: text('code').notNull(),
    name: text('name').notNull(),
    category: text('category').notNull(),
    leadTimeDays: integer('lead_time_days').notNull().default(7),
    onTimePct: doublePrecision('on_time_pct').notNull().default(96.0),
    qualityScore: doublePrecision('quality_score').notNull().default(98.0),
    activePos: integer('active_pos').notNull().default(0),
    paymentTerms: text('payment_terms').notNull().default('NET30'),
    status: text('status').notNull().default('ACTIVE'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_suppliers_tenant_code').on(t.tenantId, t.code)],
);

// 24. PURCHASE ORDERS (PROCUREMENT)
export const purchaseOrders = pgTable(
  'purchase_orders',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    poNumber: text('po_number').notNull(),
    supplier: text('supplier').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    sku: text('sku').notNull(),
    qty: integer('qty').notNull(),
    itemsCount: integer('items_count').notNull().default(1),
    totalAmount: doublePrecision('total_amount').notNull().default(0),
    expectedDate: text('expected_date').notNull(),
    matchStatus: text('match_status').notNull().default('PENDING'), // MATCHED | PENDING | DISPUTED
    status: text('status').notNull().default('DRAFT'), // DRAFT | APPROVED | IN_TRANSIT | COMPLETED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_po_tenant_num').on(t.tenantId, t.poNumber)],
);

// 25. PRODUCTS (PIM)
export const products = pgTable(
  'products',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    sku: text('sku').notNull(),
    name: text('name').notNull(),
    category: text('category').notNull(),
    brand: text('brand').notNull(),
    unitPrice: doublePrecision('unit_price').notNull().default(0),
    completenessPct: integer('completeness_pct').notNull().default(85),
    channels: jsonb('channels').$type<string[]>().notNull().default([]),
    lastSynced: timestamp('last_synced', { withTimezone: true }),
    status: text('status').notNull().default('PUBLISHED'), // PUBLISHED | DRAFT
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_products_tenant_sku').on(t.tenantId, t.sku)],
);

// 26. CUSTOMERS (OMS)
export const customers = pgTable(
  'customers',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    code: text('code').notNull(),
    name: text('name').notNull(),
    segment: text('segment').notNull(),
    tier: text('tier').notNull(),
    ordersYtd: integer('orders_ytd').notNull().default(0),
    creditLimit: doublePrecision('credit_limit').notNull().default(50000),
    creditUsed: doublePrecision('credit_used').notNull().default(0),
    status: text('status').notNull().default('ACTIVE'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_customers_tenant_code').on(t.tenantId, t.code)],
);

// 27. STORE OPS TASKS (BOPIS / Ship-from-Store / BORIS Return)
export const storeOpsTasks = pgTable(
  'store_ops_tasks',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    ticket: text('ticket').notNull(),
    orderNumber: text('order_number').notNull(),
    store: text('store').notNull(),
    customer: text('customer').notNull(),
    type: text('type').notNull(), // BOPIS | Ship-from-Store | BORIS Return
    items: integer('items').notNull().default(1),
    slaRemaining: text('sla_remaining').notNull().default('45m'),
    status: text('status').notNull().default('PENDING'), // PENDING | PICKING | READY | COMPLETED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_store_ops_tenant_status').on(t.tenantId, t.status)],
);

// 28. RETURNS / RMA
export const returnsTable = pgTable(
  'returns',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    rmaNumber: text('rma_number').notNull(),
    orderNumber: text('order_number').notNull(),
    sku: text('sku').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    reason: text('reason').notNull(),
    qty: integer('qty').notNull().default(1),
    refundAmount: doublePrecision('refund_amount').notNull().default(0),
    qcStatus: text('qc_status').notNull().default('PENDING'), // PENDING | PASSED | FAILED
    status: text('status').notNull().default('REQUESTED'), // REQUESTED | RESTOCKED | QUARANTINED | EXCEPTION
    sourceShipmentId: text('source_shipment_id').unique(),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_returns_tenant_status').on(t.tenantId, t.status)],
);

// 29. MARKETPLACE SETTLEMENTS (BILLING_3PL)
export const settlements = pgTable(
  'settlements',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    ref: text('ref').notNull(),
    channel: text('channel').notNull(),
    period: text('period').notNull(),
    grossAmount: doublePrecision('gross_amount').notNull(),
    fees: doublePrecision('fees').notNull(),
    netPayout: doublePrecision('net_payout').notNull(),
    variance: doublePrecision('variance').notNull().default(0),
    disputeNote: text('dispute_note'),
    status: text('status').notNull().default('PENDING'), // RECONCILED | PENDING | DISPUTED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_settlements_tenant_status').on(t.tenantId, t.status)],
);

// 30. 3PL BILLS (BILLING_3PL)
export const threePlBills = pgTable(
  'three_pl_bills',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    client: text('client').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    pallets: integer('pallets').notNull().default(0),
    ordersPicked: integer('orders_picked').notNull().default(0),
    storageFee: doublePrecision('storage_fee').notNull().default(0),
    pickPackFee: doublePrecision('pick_pack_fee').notNull().default(0),
    vasFee: doublePrecision('vas_fee').notNull().default(0),
    total: doublePrecision('total').notNull().default(0),
    invoiceNo: text('invoice_no'),
    status: text('status').notNull().default('PENDING'), // PENDING | INVOICED | RECONCILED
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_three_pl_tenant_status').on(t.tenantId, t.status)],
);

// 31. WORKFLOW RULES
export const workflowRules = pgTable(
  'workflow_rules',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    name: text('name').notNull(),
    triggerTopic: text('trigger_topic').notNull(),
    conditionExpr: text('condition_expr').notNull(),
    actionType: text('action_type').notNull(),
    actionConfig: jsonb('action_config').$type<Record<string, unknown>>().notNull().default({}),
    enabled: boolean('enabled').notNull().default(true),
    executions: integer('executions').notNull().default(0),
    version: integer('version').notNull().default(1),
    publishedAt: timestamp('published_at', { withTimezone: true }),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_workflow_rules_tenant').on(t.tenantId, t.triggerTopic)],
);

// 32. WORKFLOW VISUAL DAG GRAPH
export const workflowGraphs = pgTable(
  'workflow_graphs',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull().unique(),
    nodes: jsonb('nodes').$type<Array<Record<string, unknown>>>().notNull().default([]),
    edges: jsonb('edges').$type<Array<Record<string, unknown>>>().notNull().default([]),
    version: integer('version').notNull().default(1),
    published: boolean('published').notNull().default(false),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
);

// 33. TRANSACTIONAL OUTBOX (domain_events for Kafka + DLQ + Replay)
export const domainEvents = pgTable(
  'domain_events',
  {
    id: text('id').primaryKey(),
    eventId: text('event_id').notNull().unique(),
    tenantId: text('tenant_id').notNull(),
    topic: text('topic').notNull(),
    partitionKey: text('partition_key').notNull(),
    eventType: text('event_type').notNull(),
    sourceModule: text('source_module').notNull(),
    summary: text('summary').notNull(),
    payload: jsonb('payload').$type<Record<string, unknown>>().notNull().default({}),
    status: text('status').notNull().default('PENDING'), // PENDING | PUBLISHED | DLQ | REPLAYED
    attempts: integer('attempts').notNull().default(0),
    lastError: text('last_error'),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
    publishedAt: timestamp('published_at', { withTimezone: true }),
  },
  (t) => [
    index('idx_domain_events_tenant_topic').on(t.tenantId, t.topic, t.createdAt),
    index('idx_domain_events_status').on(t.status, t.createdAt),
  ],
);

// 34. OUTBOUND WEBHOOKS
export const webhooks = pgTable(
  'webhooks',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    name: text('name').notNull(),
    url: text('url').notNull(),
    events: jsonb('events').$type<string[]>().notNull().default([]),
    secret: text('secret').notNull(),
    status: text('status').notNull().default('ACTIVE'), // ACTIVE | PAUSED | FAILING
    latencyMs: integer('latency_ms').notNull().default(0),
    lastStatusCode: integer('last_status_code'),
    failureCount: integer('failure_count').notNull().default(0),
    lastDeliveredAt: timestamp('last_delivered_at', { withTimezone: true }),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_webhooks_tenant').on(t.tenantId)],
);

// 35. API KEYS (SHA-256 hash stored, masked prefix exposed)
export const apiKeys = pgTable(
  'api_keys',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    name: text('name').notNull(),
    keyPrefix: text('key_prefix').notNull(),
    keyHash: text('key_hash').notNull().unique(),
    scopes: jsonb('scopes').$type<string[]>().notNull().default([]),
    lastUsedAt: timestamp('last_used_at', { withTimezone: true }),
    revoked: boolean('revoked').notNull().default(false),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_api_keys_tenant').on(t.tenantId)],
);

// 36. IDEMPOTENCY KEYS (Redis fallback + PostgreSQL durability)
export const idempotencyKeys = pgTable(
  'idempotency_keys',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    idempotencyKey: text('idempotency_key').notNull(),
    method: text('method').notNull(),
    path: text('path').notNull(),
    statusCode: integer('status_code').notNull(),
    responseBody: jsonb('response_body').$type<unknown>(),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_idempotency_tenant_key').on(t.tenantId, t.idempotencyKey)],
);

// 37. RF PACK-SHIP / PICK / RECEIVE SESSIONS (15m operator lock)
export const rfSessions = pgTable(
  'rf_sessions',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    mode: text('mode').notNull(), // PACK_SHIP | PICK_RF | RECEIVE_GRN
    referenceId: text('reference_id').notNull(),
    referenceNumber: text('reference_number').notNull(),
    warehouseId: text('warehouse_id').notNull(),
    operatorId: text('operator_id').notNull(),
    operatorEmail: text('operator_email').notNull(),
    scannedLines: jsonb('scanned_lines').$type<Record<string, number>>().notNull().default({}),
    scannedSerials: jsonb('scanned_serials').$type<string[]>().notNull().default([]),
    status: text('status').notNull().default('ACTIVE'), // ACTIVE | SEALED | EXPIRED | CANCELLED
    lockedUntil: timestamp('locked_until', { withTimezone: true }).notNull(),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
    updatedAt: timestamp('updated_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [
    index('idx_rf_sessions_tenant_ref').on(t.tenantId, t.referenceId, t.status),
    index('idx_rf_sessions_operator').on(t.tenantId, t.operatorId),
  ],
);

// 38. PROCESSED EVENTS (Idempotent Kafka consumer deduplication)
export const processedEvents = pgTable(
  'processed_events',
  {
    id: text('id').primaryKey(),
    eventId: text('event_id').notNull(),
    consumerGroup: text('consumer_group').notNull(),
    processedAt: timestamp('processed_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [uniqueIndex('uq_processed_event_group').on(t.eventId, t.consumerGroup)],
);

// 39. PASSWORD RESET TOKENS (SHA-256 hashed, single-use)
export const passwordResetTokens = pgTable(
  'password_reset_tokens',
  {
    id: text('id').primaryKey(),
    tenantId: text('tenant_id').notNull(),
    userId: text('user_id').notNull(),
    tokenHash: text('token_hash').notNull().unique(),
    expiresAt: timestamp('expires_at', { withTimezone: true }).notNull(),
    usedAt: timestamp('used_at', { withTimezone: true }),
    createdAt: timestamp('created_at', { withTimezone: true }).defaultNow().notNull(),
  },
  (t) => [index('idx_pwd_reset_user').on(t.userId)],
);

