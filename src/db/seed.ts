import bcrypt from 'bcryptjs';
import crypto from 'node:crypto';
import * as dotenv from 'dotenv';
import { db } from './index.js';
import {
  apiKeys,
  auditLogs,
  binLocations,
  carrierRateCards,
  customers,
  cycleCountTasks,
  domainEvents,
  inboundGrns,
  inventoryBalances,
  lotBatches,
  notifications,
  orderTimeline,
  pickingWaves,
  productBundles,
  products,
  purchaseOrders,
  rbacPolicies,
  returnsTable,
  salesOrderLines,
  salesOrders,
  settlements,
  shipments,
  stockMovements,
  storeOpsTasks,
  suppliers,
  tenantUsers,
  tenants,
  threePlBills,
  warehouses,
  webhooks,
  workflowGraphs,
  workflowRules,
  yardAppointments,
} from './schema.js';
import {
  ALL_MODULES,
  ALL_SYSTEM_ROLES,
  DEFAULT_RBAC_MATRIX,
  KafkaTopics,
  Modules,
  SystemRoles,
} from '../types/api.js';

dotenv.config();

const GROWTH_MODULES = ALL_MODULES.filter(
  (m) => m !== Modules.BILLING_3PL && m !== Modules.AI_COPILOT && m !== Modules.WORKFLOWS,
);

function sha256(val: string): string {
  return crypto.createHash('sha256').update(val, 'utf8').digest('hex');
}

export async function runSeed(): Promise<void> {
  const demoPasswordHash = await bcrypt.hash('password123', 10);

  // 1. Seed 4 Tenants
  const seedTenants = [
    {
      id: 'ten-1',
      code: 'global-retail',
      name: 'Global Retail Corp',
      portalName: 'Global Retail SCM Cloud',
      accentColor: '#2563EB',
      plan: 'Enterprise',
      region: 'US-EAST',
      activeUsers: 48,
      seatLimit: 250,
      monthlyOrders: 142800,
      orderQuota: 500000,
      mrr: 14500,
      customDomain: 'scm.globalretail.io',
      ssoEnabled: true,
      mfaRequired: true,
      enabledModules: [...ALL_MODULES],
      status: 'ACTIVE',
    },
    {
      id: 'ten-2',
      code: 'freshcart-d2c',
      name: 'FreshCart D2C',
      portalName: 'FreshCart Ops Hub',
      accentColor: '#10B981',
      plan: 'Growth',
      region: 'US-WEST',
      activeUsers: 19,
      seatLimit: 50,
      monthlyOrders: 41200,
      orderQuota: 100000,
      mrr: 4900,
      customDomain: 'ops.freshcart.co',
      ssoEnabled: false,
      mfaRequired: true,
      enabledModules: [...GROWTH_MODULES],
      status: 'ACTIVE',
    },
    {
      id: 'ten-3',
      code: 'global-3pl',
      name: 'Global 3PL Logistics',
      portalName: 'Global 3PL Control Tower',
      accentColor: '#7C3AED',
      plan: 'Enterprise',
      region: 'EU-WEST',
      activeUsers: 92,
      seatLimit: 300,
      monthlyOrders: 289500,
      orderQuota: 1000000,
      mrr: 18900,
      customDomain: 'portal.global3pl.com',
      ssoEnabled: true,
      mfaRequired: true,
      enabledModules: [...ALL_MODULES],
      status: 'ACTIVE',
    },
    {
      id: 'ten-4',
      code: 'aurora-apparel',
      name: 'Aurora Apparel Group',
      portalName: 'Aurora Supply Chain',
      accentColor: '#F59E0B',
      plan: 'Starter',
      region: 'US-EAST',
      activeUsers: 6,
      seatLimit: 15,
      monthlyOrders: 4120,
      orderQuota: 25000,
      mrr: 1500,
      customDomain: 'scm.aurora-apparel.com',
      ssoEnabled: false,
      mfaRequired: false,
      enabledModules: ['OMS', 'IMS', 'WMS', 'ANALYTICS'],
      status: 'SUSPENDED',
    },
  ];

  for (const t of seedTenants) {
    await db.insert(tenants).values(t).onConflictDoNothing();
  }

  // 2. Seed Per-Tenant RBAC Matrix
  for (const t of seedTenants) {
    for (const role of ALL_SYSTEM_ROLES) {
      if (role === SystemRoles.PLATFORM_SUPER_ADMIN) continue;
      await db
        .insert(rbacPolicies)
        .values({
          id: `rbac-${t.id}-${role.toLowerCase().replace(/[^a-z0-9]/g, '-')}`,
          tenantId: t.id,
          role,
          permissions: DEFAULT_RBAC_MATRIX[role],
        })
        .onConflictDoNothing();
    }
  }

  // 3. Seed 5 Demo Users
  const seedUsers = [
    {
      id: 'usr-superadmin',
      tenantId: 'ten-1',
      fullName: 'Elena Vance (Platform Owner)',
      email: 'superadmin@nexus-scm.io',
      passwordHash: demoPasswordHash,
      role: SystemRoles.PLATFORM_SUPER_ADMIN,
      warehouseScope: null,
      mfaEnabled: true,
      status: 'ACTIVE',
    },
    {
      id: 'usr-gr-admin',
      tenantId: 'ten-1',
      fullName: 'Marcus Chen',
      email: 'admin@globalretail.io',
      passwordHash: demoPasswordHash,
      role: SystemRoles.CLIENT_TENANT_ADMIN,
      warehouseScope: null,
      mfaEnabled: true,
      status: 'ACTIVE',
    },
    {
      id: 'usr-gr-vp',
      tenantId: 'ten-1',
      fullName: 'Priya Nair',
      email: 'vp.supplychain@globalretail.io',
      passwordHash: demoPasswordHash,
      role: SystemRoles.VP_SUPPLY_CHAIN,
      warehouseScope: null,
      mfaEnabled: true,
      status: 'ACTIVE',
    },
    {
      id: 'usr-gr-wh',
      tenantId: 'ten-1',
      fullName: 'Mateo Alvarez',
      email: 'm.alvarez@globalretail.io',
      passwordHash: demoPasswordHash,
      role: SystemRoles.WAREHOUSE_MANAGER,
      warehouseScope: 'wh-newark-02',
      mfaEnabled: false,
      status: 'ACTIVE',
    },
    {
      id: 'usr-fc-admin',
      tenantId: 'ten-2',
      fullName: 'Hannah Brooks',
      email: 'admin@freshcart.co',
      passwordHash: demoPasswordHash,
      role: SystemRoles.CLIENT_TENANT_ADMIN,
      warehouseScope: null,
      mfaEnabled: true,
      status: 'ACTIVE',
    },
  ];

  for (const u of seedUsers) {
    await db.insert(tenantUsers).values(u).onConflictDoNothing();
  }

  // 4. Seed 4 Warehouses (Newark FC-02, Chicago Hub-01, LA West-03, Dallas DC-04)
  const seedWarehouses = [
    {
      id: 'wh-newark-02',
      tenantId: 'ten-1',
      code: 'FC-02',
      name: 'Newark FC-02',
      region: 'US-EAST',
      utilizationPct: 84,
      activeWaves: 4,
      openGrns: 2,
      pickRatePerHr: 215,
      dockDoorsTotal: 24,
      dockDoorsActive: 18,
      status: 'ACTIVE',
    },
    {
      id: 'wh-chicago-01',
      tenantId: 'ten-1',
      code: 'HUB-01',
      name: 'Chicago Hub-01',
      region: 'US-MIDWEST',
      utilizationPct: 68,
      activeWaves: 3,
      openGrns: 1,
      pickRatePerHr: 192,
      dockDoorsTotal: 20,
      dockDoorsActive: 12,
      status: 'ACTIVE',
    },
    {
      id: 'wh-la-03',
      tenantId: 'ten-1',
      code: 'WEST-03',
      name: 'LA West-03',
      region: 'US-WEST',
      utilizationPct: 76,
      activeWaves: 2,
      openGrns: 1,
      pickRatePerHr: 204,
      dockDoorsTotal: 18,
      dockDoorsActive: 11,
      status: 'ACTIVE',
    },
    {
      id: 'wh-dallas-04',
      tenantId: 'ten-1',
      code: 'DC-04',
      name: 'Dallas DC-04',
      region: 'US-SOUTH',
      utilizationPct: 61,
      activeWaves: 1,
      openGrns: 0,
      pickRatePerHr: 176,
      dockDoorsTotal: 16,
      dockDoorsActive: 7,
      status: 'ACTIVE',
    },
  ];
  for (const w of seedWarehouses) {
    await db.insert(warehouses).values(w).onConflictDoNothing();
  }

  // 5. Bin Locations
  const seedBins = [
    { id: 'bin-01', tenantId: 'ten-1', warehouseId: 'wh-newark-02', zone: 'ZONE-A', aisle: 'A1', bin: 'A1-04-B', type: 'PICK_FACE', capacityPct: 72, skuAssigned: 'NX-PRO-HEADSET' },
    { id: 'bin-02', tenantId: 'ten-1', warehouseId: 'wh-newark-02', zone: 'ZONE-A', aisle: 'A2', bin: 'A2-11-C', type: 'PICK_FACE', capacityPct: 18, skuAssigned: 'NX-SMART-WATCH' },
    { id: 'bin-03', tenantId: 'ten-1', warehouseId: 'wh-chicago-01', zone: 'ZONE-B', aisle: 'B3', bin: 'B3-02-A', type: 'BULK_RESERVE', capacityPct: 64, skuAssigned: 'NX-SMART-WATCH' },
    { id: 'bin-04', tenantId: 'ten-1', warehouseId: 'wh-la-03', zone: 'ZONE-C', aisle: 'C1', bin: 'C1-08-A', type: 'COLD_CHAIN', capacityPct: 55, skuAssigned: 'NX-USB-DOCK' },
  ];
  for (const b of seedBins) {
    await db.insert(binLocations).values(b).onConflictDoNothing();
  }

  // 6. Inventory Balances (Newark has shortage on NX-SMART-WATCH; Chicago has surplus!)
  const seedBalances = [
    {
      id: 'inv-01',
      tenantId: 'ten-1',
      sku: 'NX-PRO-HEADSET',
      name: 'AeroPro ANC Wireless Headset',
      warehouseId: 'wh-newark-02',
      batch: 'LOT-2026-A1',
      binLocation: 'A1-04-B',
      abcClass: 'A',
      onHand: 420,
      reserved: 35,
      available: 385,
      reorderPoint: 80,
      unitCost: 112.5,
      expiryDate: '2028-06-30',
      lastCycleCount: '2026-12-01',
      channelBuffers: { shopify: 10, amazon: 15, edi: 20 },
      status: 'IN_STOCK',
      version: 1,
    },
    {
      id: 'inv-02',
      tenantId: 'ten-1',
      sku: 'NX-SMART-WATCH',
      name: 'Chronos Ultra Smart Watch',
      warehouseId: 'wh-newark-02',
      batch: 'LOT-2026-W2',
      binLocation: 'A2-11-C',
      abcClass: 'A',
      onHand: 14,
      reserved: 10,
      available: 4, // Causes shortage on ORD-2026-88414 (needs 25)
      reorderPoint: 30,
      unitCost: 165.0,
      expiryDate: '2027-03-15',
      lastCycleCount: '2026-12-05',
      channelBuffers: { shopify: 5, amazon: 5, edi: 5 },
      status: 'LOW_STOCK',
      version: 1,
    },
    {
      id: 'inv-03',
      tenantId: 'ten-1',
      sku: 'NX-SMART-WATCH',
      name: 'Chronos Ultra Smart Watch',
      warehouseId: 'wh-chicago-01',
      batch: 'LOT-2026-W3',
      binLocation: 'B3-02-A',
      abcClass: 'A',
      onHand: 240,
      reserved: 15,
      available: 225,
      reorderPoint: 40,
      unitCost: 165.0,
      expiryDate: '2027-11-30',
      lastCycleCount: '2026-12-08',
      channelBuffers: { shopify: 10, amazon: 10, edi: 15 },
      status: 'IN_STOCK',
      version: 1,
    },
    {
      id: 'inv-04',
      tenantId: 'ten-1',
      sku: 'NX-USB-DOCK',
      name: 'Thunderbolt 4 Pro Dock',
      warehouseId: 'wh-newark-02',
      batch: 'LOT-2026-D1',
      binLocation: 'A1-09-A',
      abcClass: 'B',
      onHand: 185,
      reserved: 20,
      available: 165,
      reorderPoint: 45,
      unitCost: 78.0,
      expiryDate: '2029-01-01',
      lastCycleCount: '2026-12-02',
      channelBuffers: { shopify: 8, amazon: 10, edi: 12 },
      status: 'IN_STOCK',
      version: 1,
    },
  ];
  for (const inv of seedBalances) {
    await db.insert(inventoryBalances).values(inv).onConflictDoNothing();
  }

  // 7. FEFO Lots & Serial Tracking
  const seedLots = [
    {
      id: 'lot-01',
      tenantId: 'ten-1',
      lotNumber: 'LOT-2026-W2',
      sku: 'NX-SMART-WATCH',
      productName: 'Chronos Ultra Smart Watch',
      warehouseId: 'wh-newark-02',
      binLocation: 'A2-11-C',
      mfgDate: '2026-01-15',
      expiryDate: '2027-01-10',
      qtyOnHand: 14,
      serialTracking: true,
      serials: ['IMEI-8820194401', 'IMEI-8820194402', 'IMEI-8820194403'],
      status: 'EXPIRING_SOON',
    },
    {
      id: 'lot-02',
      tenantId: 'ten-1',
      lotNumber: 'LOT-2026-A1',
      sku: 'NX-PRO-HEADSET',
      productName: 'AeroPro ANC Wireless Headset',
      warehouseId: 'wh-newark-02',
      binLocation: 'A1-04-B',
      mfgDate: '2026-06-01',
      expiryDate: '2028-06-30',
      qtyOnHand: 420,
      serialTracking: true,
      serials: ['SN-AP-99010', 'SN-AP-99011', 'SN-AP-99012'],
      status: 'ACTIVE',
    },
  ];
  for (const lot of seedLots) {
    await db.insert(lotBatches).values(lot).onConflictDoNothing();
  }

  // 8. Virtual Product Bundle
  await db
    .insert(productBundles)
    .values({
      id: 'bnd-01',
      tenantId: 'ten-1',
      kitSku: 'KIT-EXEC-WORKSTATION',
      name: 'Executive Remote Workstation Kit (Headset + Dock)',
      channelPrice: 429.0,
      warehouseId: 'wh-newark-02',
      components: [
        { sku: 'NX-PRO-HEADSET', name: 'AeroPro ANC Wireless Headset', qty: 1 },
        { sku: 'NX-USB-DOCK', name: 'Thunderbolt 4 Pro Dock', qty: 1 },
      ],
      status: 'ACTIVE',
    })
    .onConflictDoNothing();

  // 9. Cycle Count Task
  await db
    .insert(cycleCountTasks)
    .values({
      id: 'cc-01',
      tenantId: 'ten-1',
      taskNumber: 'CC-2026-041',
      warehouseId: 'wh-newark-02',
      binLocation: 'A2-11-C',
      sku: 'NX-SMART-WATCH',
      systemQty: 14,
      countedQty: null,
      assignedTo: 'm.alvarez@globalretail.io',
      status: 'PENDING',
    })
    .onConflictDoNothing();

  // 10. Sales Orders (including 1 EXCEPTION shortage order ORD-2026-88414)
  const now = Date.now();
  const seedOrders = [
    {
      id: 'ord-01',
      tenantId: 'ten-1',
      orderNumber: 'ORD-2026-88414',
      channel: 'B2B EDI',
      customer: 'Nordstrom Enterprise Retail',
      warehouseId: 'wh-newark-02',
      itemsCount: 25,
      totalAmount: 7475.0,
      slaDeadline: '3h 20m remaining',
      slaDueAt: new Date(now + 3.3 * 3600_000),
      priority: 'SAME_DAY',
      status: 'EXCEPTION',
      exceptionReason: 'Stock shortage: NX-SMART-WATCH (need 25, ATP 4 at wh-newark-02)',
    },
    {
      id: 'ord-02',
      tenantId: 'ten-1',
      orderNumber: 'ORD-2026-88415',
      channel: 'Shopify',
      customer: 'Maya Lin',
      warehouseId: 'wh-newark-02',
      itemsCount: 2,
      totalAmount: 549.0,
      slaDeadline: '8h remaining',
      slaDueAt: new Date(now + 8 * 3600_000),
      priority: 'EXPRESS',
      status: 'ALLOCATED',
      waveNumber: 'WV-2026-109',
    },
    {
      id: 'ord-03',
      tenantId: 'ten-1',
      orderNumber: 'ORD-2026-88416',
      channel: 'Amazon',
      customer: 'Derek Vance',
      warehouseId: 'wh-chicago-01',
      itemsCount: 4,
      totalAmount: 1196.0,
      slaDeadline: 'Delivered',
      slaDueAt: new Date(now - 6 * 3600_000),
      priority: 'STANDARD',
      status: 'SHIPPED',
      awb: 'AWB-FDX-9940122',
      carrier: 'FedEx',
      packedWeightKg: 2.1,
      boxType: 'MED-CORR-14x10x8',
    },
  ];
  for (const o of seedOrders) {
    await db.insert(salesOrders).values(o).onConflictDoNothing();
  }

  const seedLines = [
    { id: 'ol-01', tenantId: 'ten-1', orderId: 'ord-01', sku: 'NX-SMART-WATCH', name: 'Chronos Ultra Smart Watch', qty: 25, allocated: 0, price: 299.0 },
    { id: 'ol-02', tenantId: 'ten-1', orderId: 'ord-02', sku: 'NX-PRO-HEADSET', name: 'AeroPro ANC Wireless Headset', qty: 1, allocated: 1, price: 299.0 },
    { id: 'ol-03', tenantId: 'ten-1', orderId: 'ord-02', sku: 'NX-USB-DOCK', name: 'Thunderbolt 4 Pro Dock', qty: 1, allocated: 1, price: 250.0 },
    { id: 'ol-04', tenantId: 'ten-1', orderId: 'ord-03', sku: 'NX-SMART-WATCH', name: 'Chronos Ultra Smart Watch', qty: 4, allocated: 4, price: 299.0 },
  ];
  for (const l of seedLines) {
    await db.insert(salesOrderLines).values(l).onConflictDoNothing();
  }

  await db
    .insert(orderTimeline)
    .values({
      id: 'ot-01',
      tenantId: 'ten-1',
      orderId: 'ord-01',
      eventType: 'ALLOCATION_EXCEPTION',
      message: 'ATP shortage at Newark FC-02: need 25 x NX-SMART-WATCH, only 4 available. Chicago Hub-01 has 225 ATP.',
      actor: 'dom-allocator',
    })
    .onConflictDoNothing();

  // 11. WMS GRNs, Waves, Yard Appointments
  await db
    .insert(inboundGrns)
    .values({
      id: 'grn-01',
      tenantId: 'ten-1',
      grnNumber: 'GRN-2026-501',
      poNumber: 'PO-2026-3001',
      supplier: 'Shenzhen Precision Audio Ltd',
      warehouseId: 'wh-newark-02',
      sku: 'NX-SMART-WATCH',
      receivedQty: 150,
      expectedQty: 150,
      dock: 'DOCK-03',
      putawayBin: 'A2-11-C',
      status: 'RECEIVED',
    })
    .onConflictDoNothing();

  await db
    .insert(pickingWaves)
    .values({
      id: 'wv-01',
      tenantId: 'ten-1',
      waveNumber: 'WV-2026-109',
      warehouseId: 'wh-newark-02',
      zone: 'ZONE-A',
      orderIds: ['ord-02'],
      units: 2,
      pickerTeam: 'Alpha Shift',
      progressPct: 45,
      strategy: 'Batch Pick',
      status: 'PICKING',
    })
    .onConflictDoNothing();

  await db
    .insert(yardAppointments)
    .values({
      id: 'yrd-01',
      tenantId: 'ten-1',
      appointmentNumber: 'YRD-8801',
      carrier: 'XPO Logistics',
      trailerId: 'TRL-XPO-4482',
      warehouseId: 'wh-newark-02',
      dock: 'DOCK-03',
      type: 'INBOUND',
      scheduledTime: '2026-12-15T14:30:00Z',
      poOrManifest: 'PO-2026-3001',
      status: 'AT_DOCK',
    })
    .onConflictDoNothing();

  // 12. Carrier Rate Cards & Shipments (with 1 NDR!)
  const seedRates = [
    { id: 'rc-01', tenantId: 'ten-1', carrier: 'FedEx', service: 'Priority Overnight', baseRate: 14.5, perKgRate: 3.4, etaDays: 1, reliabilityPct: 99.1, zones: ['US-EAST', 'US-MIDWEST', 'US-WEST'] },
    { id: 'rc-02', tenantId: 'ten-1', carrier: 'UPS', service: '2nd Day Air', baseRate: 11.2, perKgRate: 2.6, etaDays: 2, reliabilityPct: 98.4, zones: ['US-EAST', 'US-MIDWEST', 'US-SOUTH'] },
    { id: 'rc-03', tenantId: 'ten-1', carrier: 'DHL', service: 'Express Worldwide', baseRate: 16.0, perKgRate: 3.9, etaDays: 2, reliabilityPct: 98.9, zones: ['US-EAST', 'EU-WEST'] },
  ];
  for (const r of seedRates) {
    await db.insert(carrierRateCards).values(r).onConflictDoNothing();
  }

  await db
    .insert(shipments)
    .values({
      id: 'shp-01',
      tenantId: 'ten-1',
      awb: 'AWB-FDX-9940122',
      orderNumber: 'ORD-2026-88416',
      carrier: 'FedEx',
      service: 'Priority Overnight',
      manifest: 'MAN-20261215-FDX',
      destination: 'Austin, TX 78701',
      eta: '2026-12-16',
      cost: 21.64,
      weightKg: 2.1,
      attempts: 2,
      ndrReason: 'Consignee unavailable — gate access code required',
      manifestClosed: false,
      status: 'NDR',
    })
    .onConflictDoNothing();

  // 13. Suppliers & Purchase Orders
  await db
    .insert(suppliers)
    .values({
      id: 'sup-01',
      tenantId: 'ten-1',
      code: 'SUP-SPA',
      name: 'Shenzhen Precision Audio Ltd',
      category: 'Consumer Electronics',
      leadTimeDays: 9,
      onTimePct: 97.4,
      qualityScore: 99.1,
      activePos: 2,
      paymentTerms: 'NET45',
      status: 'ACTIVE',
    })
    .onConflictDoNothing();

  await db
    .insert(purchaseOrders)
    .values([
      {
        id: 'po-01',
        tenantId: 'ten-1',
        poNumber: 'PO-2026-3001',
        supplier: 'Shenzhen Precision Audio Ltd',
        warehouseId: 'wh-newark-02',
        sku: 'NX-SMART-WATCH',
        qty: 150,
        itemsCount: 1,
        totalAmount: 24750.0,
        expectedDate: '2026-12-16',
        matchStatus: 'PENDING',
        status: 'IN_TRANSIT',
      },
      {
        id: 'po-02',
        tenantId: 'ten-1',
        poNumber: 'PO-2026-3002',
        supplier: 'Shenzhen Precision Audio Ltd',
        warehouseId: 'wh-la-03',
        sku: 'NX-PRO-HEADSET',
        qty: 300,
        itemsCount: 1,
        totalAmount: 33750.0,
        expectedDate: '2026-12-22',
        matchStatus: 'PENDING',
        status: 'DRAFT',
      },
    ])
    .onConflictDoNothing();

  // 14. PIM Products, Customers, Store Ops, Returns
  const seedProducts = [
    { id: 'prod-01', tenantId: 'ten-1', sku: 'NX-PRO-HEADSET', name: 'AeroPro ANC Wireless Headset', category: 'Audio', brand: 'AeroPro', unitPrice: 299.0, completenessPct: 98, channels: ['Shopify', 'Amazon', 'B2B EDI'], lastSynced: new Date(), status: 'PUBLISHED' },
    { id: 'prod-02', tenantId: 'ten-1', sku: 'NX-SMART-WATCH', name: 'Chronos Ultra Smart Watch', category: 'Wearables', brand: 'Chronos', unitPrice: 299.0, completenessPct: 95, channels: ['Shopify', 'Amazon', 'Flipkart'], lastSynced: new Date(), status: 'PUBLISHED' },
    { id: 'prod-03', tenantId: 'ten-1', sku: 'NX-USB-DOCK', name: 'Thunderbolt 4 Pro Dock', category: 'Accessories', brand: 'NexusTech', unitPrice: 250.0, completenessPct: 88, channels: ['Shopify', 'Direct'], lastSynced: new Date(), status: 'PUBLISHED' },
  ];
  for (const p of seedProducts) {
    await db.insert(products).values(p).onConflictDoNothing();
  }

  await db
    .insert(customers)
    .values({
      id: 'cust-01',
      tenantId: 'ten-1',
      code: 'CUST-NORD',
      name: 'Nordstrom Enterprise Retail',
      segment: 'Enterprise B2B',
      tier: 'Platinum',
      ordersYtd: 142,
      creditLimit: 500000,
      creditUsed: 124500,
      status: 'ACTIVE',
    })
    .onConflictDoNothing();

  await db
    .insert(storeOpsTasks)
    .values({
      id: 'sop-01',
      tenantId: 'ten-1',
      ticket: 'SOP-7701',
      orderNumber: 'ORD-2026-88415',
      store: 'Manhattan SoHo Flagship #101',
      customer: 'Maya Lin',
      type: 'BOPIS',
      items: 2,
      slaRemaining: '32m',
      status: 'PICKING',
    })
    .onConflictDoNothing();

  await db
    .insert(returnsTable)
    .values({
      id: 'rma-01',
      tenantId: 'ten-1',
      rmaNumber: 'RMA-2026-4410',
      orderNumber: 'ORD-2026-88390',
      sku: 'NX-PRO-HEADSET',
      warehouseId: 'wh-newark-02',
      reason: 'Customer ordered wrong color — unopened box',
      qty: 2,
      refundAmount: 598.0,
      qcStatus: 'PENDING',
      status: 'REQUESTED',
    })
    .onConflictDoNothing();

  // 15. Settlements & 3PL Bills
  await db
    .insert(settlements)
    .values({
      id: 'stl-01',
      tenantId: 'ten-1',
      ref: 'STL-AMZ-2026-W50',
      channel: 'Amazon',
      period: '2026-12-01 to 2026-12-14',
      grossAmount: 184200.0,
      fees: 22104.0,
      netPayout: 162096.0,
      variance: 142.5,
      disputeNote: 'FBA weight dimension overcharge on 12 shipments',
      status: 'PENDING',
    })
    .onConflictDoNothing();

  await db
    .insert(threePlBills)
    .values({
      id: 'tpl-01',
      tenantId: 'ten-1',
      client: 'LuxeWear Direct',
      warehouseId: 'wh-newark-02',
      pallets: 185,
      ordersPicked: 4820,
      storageFee: 4625.0,
      pickPackFee: 11568.0,
      vasFee: 940.0,
      total: 17133.0,
      invoiceNo: null,
      status: 'PENDING',
    })
    .onConflictDoNothing();

  // 16. Pending Approval Notifications
  await db
    .insert(notifications)
    .values([
      {
        id: 'ntf-01',
        tenantId: 'ten-1',
        title: 'PO Approval Required: PO-2026-3002',
        message: 'Shenzhen Precision Audio Ltd — 300 x NX-PRO-HEADSET ($33,750.00)',
        type: 'PO_APPROVAL',
        entityType: 'PURCHASE_ORDER',
        entityId: 'po-02',
        status: 'PENDING',
      },
      {
        id: 'ntf-02',
        tenantId: 'ten-1',
        title: 'Settlement Reconciliation: STL-AMZ-2026-W50',
        message: 'Amazon payout $162,096.00 ready for finance approval ($142.50 variance flagged)',
        type: 'SETTLEMENT_APPROVAL',
        entityType: 'SETTLEMENT',
        entityId: 'stl-01',
        status: 'PENDING',
      },
    ])
    .onConflictDoNothing();

  // 17. Workflow Rules & Visual DAG Graph
  await db
    .insert(workflowRules)
    .values({
      id: 'wf-01',
      tenantId: 'ten-1',
      name: 'Auto-Escalate Stock Shortage Exceptions',
      triggerTopic: KafkaTopics.OMS_ORDERS,
      conditionExpr: 'eventType == "oms.order.allocation_exception"',
      actionType: 'CREATE_ALERT',
      actionConfig: { notifyRole: 'VP Supply Chain', autoSuggestReroute: true },
      enabled: true,
      version: 1,
      publishedAt: new Date(),
    })
    .onConflictDoNothing();

  await db
    .insert(workflowGraphs)
    .values({
      id: 'wfg-01',
      tenantId: 'ten-1',
      nodes: [
        { id: 'n1', type: 'trigger', label: 'Kafka: nexus.oms.orders.v1', x: 80, y: 120 },
        { id: 'n2', type: 'condition', label: 'ATP Shortage Detected?', x: 340, y: 120 },
        { id: 'n3', type: 'action', label: 'DOM Split / Reroute to Chicago Hub-01', x: 620, y: 80 },
        { id: 'n4', type: 'action', label: 'Notify Control Tower SSE', x: 620, y: 200 },
      ],
      edges: [
        { id: 'e1', source: 'n1', target: 'n2' },
        { id: 'e2', source: 'n2', target: 'n3', label: 'yes' },
        { id: 'e3', source: 'n2', target: 'n4', label: 'always' },
      ],
      version: 1,
      published: true,
    })
    .onConflictDoNothing();

  // 18. Webhooks, API Keys, Stock Movements, Domain Events & Audit Logs
  await db
    .insert(webhooks)
    .values({
      id: 'whk-01',
      tenantId: 'ten-1',
      name: 'ERP Order & Shipment Sync',
      url: 'https://erp.globalretail.example/webhooks/nexus',
      events: ['oms.order.created', 'tms.awb.generated', 'wms.grn.putaway_completed'],
      secret: 'whsec_demo_global_retail_signing_key',
      status: 'ACTIVE',
      lastStatusCode: 200,
      failureCount: 0,
      lastDeliveredAt: new Date(),
    })
    .onConflictDoNothing();

  await db
    .insert(apiKeys)
    .values({
      id: 'key-01',
      tenantId: 'ten-1',
      name: 'Shopify Connector Production Key',
      keyPrefix: 'nx_live_984a2c...e1f0',
      keyHash: sha256('nx_live_demo_shopify_connector_key_global_retail'),
      scopes: ['oms:write', 'ims:read', 'pim:write'],
      revoked: false,
    })
    .onConflictDoNothing();

  await db
    .insert(stockMovements)
    .values({
      id: 'sm-01',
      tenantId: 'ten-1',
      sku: 'NX-PRO-HEADSET',
      warehouseId: 'wh-newark-02',
      movementType: 'GRN_PUTAWAY',
      qtyDelta: 420,
      referenceType: 'SEED',
      referenceId: 'INIT-2026',
      reason: 'Initial opening inventory balance',
      actorEmail: 'system@nexus-scm.io',
    })
    .onConflictDoNothing();

  await db
    .insert(domainEvents)
    .values([
      {
        id: 'evt-01',
        eventId: '00000000-0000-4000-8000-000000000001',
        tenantId: 'ten-1',
        topic: KafkaTopics.OMS_ORDERS,
        partitionKey: 'ORD-2026-88414',
        eventType: 'oms.order.allocation_exception',
        sourceModule: 'OMS',
        summary: 'Order ORD-2026-88414 flagged EXCEPTION due to NX-SMART-WATCH shortage at Newark FC-02',
        payload: { orderNumber: 'ORD-2026-88414', sku: 'NX-SMART-WATCH', needed: 25, atp: 4 },
        status: 'PUBLISHED',
        attempts: 1,
        publishedAt: new Date(),
      },
      {
        id: 'evt-02',
        eventId: '00000000-0000-4000-8000-000000000002',
        tenantId: 'ten-1',
        topic: KafkaTopics.TMS_SHIPMENTS,
        partitionKey: 'AWB-FDX-9940122',
        eventType: 'tms.shipment.ndr_reported',
        sourceModule: 'TMS',
        summary: 'FedEx reported NDR on AWB-FDX-9940122 (gate access code required)',
        payload: { awb: 'AWB-FDX-9940122', orderNumber: 'ORD-2026-88416', attempts: 2 },
        status: 'PUBLISHED',
        attempts: 1,
        publishedAt: new Date(),
      },
    ])
    .onConflictDoNothing();

  await db
    .insert(auditLogs)
    .values([
      {
        id: 'aud-01',
        tenantId: 'ten-1',
        actorEmail: 'superadmin@nexus-scm.io',
        actorRole: SystemRoles.PLATFORM_SUPER_ADMIN,
        action: 'PLATFORM_SEED_COMPLETE',
        target: 'global-retail',
        severity: 'GOVERNANCE',
        metadata: { tenants: 4, warehouses: 4 },
      },
      {
        id: 'aud-02',
        tenantId: 'ten-4',
        actorEmail: 'superadmin@nexus-scm.io',
        actorRole: SystemRoles.PLATFORM_SUPER_ADMIN,
        action: 'TENANT_STATUS_SUSPENDED',
        target: 'aurora-apparel',
        severity: 'GOVERNANCE',
        metadata: { reason: 'Billing grace period exceeded' },
      },
    ])
    .onConflictDoNothing();

  console.log('Idempotent Nexus SCM Cloud seed completed successfully.');
}

// Allow direct CLI execution via `npm run seed`
const isDirect = process.argv[1]?.endsWith('seed.ts') || process.argv[1]?.endsWith('seed.js');
if (isDirect) {
  runSeed()
    .then(() => process.exit(0))
    .catch((err) => {
      console.error('Seed failed:', err);
      process.exit(1);
    });
}
