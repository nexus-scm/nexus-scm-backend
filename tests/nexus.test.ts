import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { describe, it } from 'node:test';

const BASE_URL = process.env.TEST_BASE_URL || 'http://127.0.0.1:3000';
const API = `${BASE_URL}/api/v1`;

interface ApiEnvelope<T = unknown> {
  success: boolean;
  data: T;
  message?: string;
  error: {
    code: string;
    message: string;
    details?: string[];
    fieldErrors?: Record<string, string>;
    traceId?: string;
  } | null;
  timestamp: string;
}

async function reqJson<T = any>(
  url: string,
  options: {
    method?: string;
    token?: string;
    body?: unknown;
    headers?: Record<string, string>;
  } = {},
): Promise<{ status: number; headers: Headers; body: ApiEnvelope<T> }> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers || {}),
  };
  if (options.token) {
    headers['Authorization'] = `Bearer ${options.token}`;
  }
  const res = await fetch(url, {
    method: options.method || 'GET',
    headers,
    body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
  });
  const body = (await res.json()) as ApiEnvelope<T>;
  return { status: res.status, headers: res.headers, body };
}

async function login(email: string, password = 'password123') {
  const res = await reqJson<{
    accessToken: string;
    refreshToken: string;
    user: { id: string; email: string; role: string; tenantId: string; warehouseScope: string | null };
  }>(`${API}/auth/login`, {
    method: 'POST',
    body: { email, password },
  });
  assert.equal(res.status, 200, `Login failed for ${email}: ${JSON.stringify(res.body)}`);
  assert.equal(res.body.success, true);
  assert.ok(res.body.data.accessToken);
  assert.ok(res.body.data.refreshToken);
  return res.body.data;
}

describe('Nexus SCM Cloud — Production Integration Suite', () => {
  it('1. Health probes (/health/live, /health/ready), Prometheus /metrics, and OpenAPI 3.1 spec', async () => {
    const live = await reqJson<{ status: string; service: string }>(`${BASE_URL}/health/live`);
    assert.equal(live.status, 200);
    assert.equal(live.body.success, true);
    assert.equal(live.body.data.status, 'LIVE');

    const ready = await reqJson<{ status: string; dependencies: { postgres: { status: string } } }>(
      `${BASE_URL}/health/ready`,
    );
    assert.equal(ready.status, 200);
    assert.equal(ready.body.success, true);
    assert.equal(ready.body.data.status, 'READY');
    assert.equal(ready.body.data.dependencies.postgres.status, 'UP');

    const metricsRes = await fetch(`${BASE_URL}/metrics`);
    assert.equal(metricsRes.status, 200);
    const metricsText = await metricsRes.text();
    assert.match(metricsText, /nexus_http_requests_total/);

    const specRes = await fetch(`${BASE_URL}/openapi.json`);
    assert.equal(specRes.status, 200);
    const spec = (await specRes.json()) as { openapi: string; paths: Record<string, unknown> };
    assert.equal(spec.openapi, '3.1.0');
    assert.ok(spec.paths['/auth/login']);
    assert.ok(spec.paths['/wms/rf/sessions/{sessionId}/seal-ship']);
  });

  it('2. Auth login, refresh token rotation, and reuse-detection family revocation', async () => {
    const initial = await login('admin@globalretail.io');

    // Rotate once
    const rotated = await reqJson<{ accessToken: string; refreshToken: string }>(`${API}/auth/refresh`, {
      method: 'POST',
      body: { refreshToken: initial.refreshToken },
    });
    assert.equal(rotated.status, 200);
    assert.ok(rotated.body.data.refreshToken);
    assert.notEqual(rotated.body.data.refreshToken, initial.refreshToken);

    // Replay the OLD refresh token -> triggers reuse detection & family revocation
    const reuse = await reqJson(`${API}/auth/refresh`, {
      method: 'POST',
      body: { refreshToken: initial.refreshToken },
    });
    assert.equal(reuse.status, 401);
    assert.equal(reuse.body.success, false);
    assert.equal(reuse.body.error?.code, 'REFRESH_TOKEN_REUSE_DETECTED');
    assert.ok(reuse.body.error?.traceId);

    // Even the newly rotated token in the same family must now be revoked
    const afterRevoke = await reqJson(`${API}/auth/refresh`, {
      method: 'POST',
      body: { refreshToken: rotated.body.data.refreshToken },
    });
    assert.equal(afterRevoke.status, 401);
  });

  it('3. Platform Super Admin isolation (/api/v1/platform/overview)', async () => {
    const tenantAdmin = await login('admin@globalretail.io');
    const forbidden = await reqJson(`${API}/platform/overview`, { token: tenantAdmin.accessToken });
    assert.equal(forbidden.status, 403);
    assert.equal(forbidden.body.success, false);

    const superAdmin = await login('superadmin@nexus-scm.io');
    const allowed = await reqJson<{ activeTenants: number; suspendedTenants: number; fleetMrr: number }>(
      `${API}/platform/overview`,
      { token: superAdmin.accessToken },
    );
    assert.equal(allowed.status, 200);
    assert.equal(allowed.body.success, true);
    assert.ok(allowed.body.data.activeTenants >= 3);
    assert.ok(allowed.body.data.suspendedTenants >= 1);
  });

  it('4. Per-tenant module entitlement gating (FreshCart lacks BILLING_3PL)', async () => {
    const freshCart = await login('admin@freshcart.co');
    const blocked = await reqJson(`${API}/billing/settlements`, { token: freshCart.accessToken });
    assert.equal(blocked.status, 403);
    assert.equal(blocked.body.error?.code, 'MODULE_NOT_ENTITLED');

    const globalRetail = await login('admin@globalretail.io');
    const okRes = await reqJson(`${API}/billing/settlements`, { token: globalRetail.accessToken });
    assert.equal(okRes.status, 200);
    assert.equal(okRes.body.success, true);
  });

  it('5. Warehouse-scope isolation (Newark manager blocked from Chicago Hub-01)', async () => {
    const whMgr = await login('m.alvarez@globalretail.io');

    // Listing warehouses returns only Newark FC-02
    const listRes = await reqJson<Array<{ id: string }>>(`${API}/warehouses`, { token: whMgr.accessToken });
    assert.equal(listRes.status, 200);
    assert.ok(listRes.body.data.every((w) => w.id === 'wh-newark-02'));

    // Mutating Chicago Hub-01 must fail with 403 WAREHOUSE_SCOPE_VIOLATION
    const crossWh = await reqJson(`${API}/warehouses/wh-chicago-01`, {
      method: 'PATCH',
      token: whMgr.accessToken,
      body: { utilizationPct: 50 },
    });
    assert.equal(crossWh.status, 403);
    assert.equal(crossWh.body.error?.code, 'WAREHOUSE_SCOPE_VIOLATION');
  });

  it('6. Blind cycle count masking (systemQty hidden for operators without IMS.INVENTORY.ADJUST)', async () => {
    const whMgr = await login('m.alvarez@globalretail.io');
    const mgrCounts = await reqJson<Array<{ id: string; status: string; systemQty: number | null }>>(
      `${API}/inventory/cycle-counts`,
      { token: whMgr.accessToken },
    );
    assert.equal(mgrCounts.status, 200);
    const pendingForMgr = mgrCounts.body.data.find((c) => c.status === 'PENDING');
    assert.ok(pendingForMgr, 'Expected at least one PENDING cycle count task');
    assert.equal(pendingForMgr.systemQty, null, 'Blind cycle count must mask systemQty as null');

    const admin = await login('admin@globalretail.io');
    const adminCounts = await reqJson<Array<{ id: string; status: string; systemQty: number | null }>>(
      `${API}/inventory/cycle-counts`,
      { token: admin.accessToken },
    );
    assert.equal(adminCounts.status, 200);
    const pendingForAdmin = adminCounts.body.data.find((c) => c.id === pendingForMgr.id);
    assert.ok(typeof pendingForAdmin?.systemQty === 'number', 'Approver should see numeric systemQty');
  });

  it('7. Inventory negative-stock block, idempotent atomic STO transfer, and DOM order split', async () => {
    const admin = await login('admin@globalretail.io');

    // Negative available stock block (inv-02 has onHand=14, reserved=10)
    const negRes = await reqJson(`${API}/inventory/inv-02/adjust`, {
      method: 'POST',
      token: admin.accessToken,
      body: { delta: -1000, reason: 'Invalid negative adjustment test' },
    });
    assert.equal(negRes.status, 422);
    assert.equal(negRes.body.error?.code, 'NEGATIVE_AVAILABLE_STOCK');

    // Atomic STO transfer with Idempotency-Key + Replay verification
    const idemKey = `sto-test-${crypto.randomUUID()}`;
    const transferBody = {
      sku: 'NX-SMART-WATCH',
      fromWarehouse: 'wh-chicago-01',
      toWarehouse: 'wh-newark-02',
      qty: 5,
    };
    const firstTransfer = await reqJson(`${API}/inventory/transfer`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': idemKey },
      body: transferBody,
    });
    assert.equal(firstTransfer.status, 201);
    assert.equal(firstTransfer.body.success, true);

    const replayTransfer = await reqJson(`${API}/inventory/transfer`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': idemKey },
      body: transferBody,
    });
    assert.equal(replayTransfer.status, 201);
    assert.equal(replayTransfer.headers.get('x-idempotent-replay'), 'true');

    // Create fresh 2-line order and execute DOM Split (-S2)
    const newOrder = await reqJson<{ id: string; orderNumber: string }>(`${API}/orders`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': `ord-split-${crypto.randomUUID()}` },
      body: {
        channel: 'Shopify',
        customer: 'DOM Split Test Customer',
        warehouse: 'wh-newark-02',
        priority: 'EXPRESS',
        lines: [
          { sku: 'NX-PRO-HEADSET', name: 'AeroPro ANC Wireless Headset', qty: 1, price: 299 },
          { sku: 'NX-USB-DOCK', name: 'Thunderbolt 4 Pro Dock', qty: 1, price: 250 },
        ],
      },
    });
    assert.equal(newOrder.status, 201);

    const splitRes = await reqJson<{ parent: { orderNumber: string }; child: { orderNumber: string } }>(
      `${API}/orders/${newOrder.body.data.id}/split`,
      {
        method: 'POST',
        token: admin.accessToken,
        body: { targetWarehouse: 'wh-chicago-01' },
      },
    );
    assert.equal(splitRes.status, 201);
    assert.equal(splitRes.body.data.child.orderNumber, `${newOrder.body.data.orderNumber}-S2`);
  });

  it('8. RF Pack-Ship Station (session lock, unexpected SKU, overscan, incomplete seal, idempotent seal-ship + 4x6 AWB)', async () => {
    const admin = await login('admin@globalretail.io');

    // Create & allocate a fresh order for RF Pack-Ship
    const orderRes = await reqJson<{ id: string; orderNumber: string }>(`${API}/orders`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': `rf-ord-${crypto.randomUUID()}` },
      body: {
        channel: 'Shopify',
        customer: 'RF Station Test Buyer',
        warehouse: 'wh-newark-02',
        priority: 'SAME_DAY',
        lines: [{ sku: 'NX-PRO-HEADSET', name: 'AeroPro ANC Wireless Headset', qty: 1, price: 299 }],
      },
    });
    assert.equal(orderRes.status, 201);
    const orderId = orderRes.body.data.id;

    // Start RF session
    const sessRes = await reqJson<{ session: { id: string } }>(`${API}/wms/rf/sessions`, {
      method: 'POST',
      token: admin.accessToken,
      body: { mode: 'PACK_SHIP', referenceId: orderId },
    });
    assert.equal(sessRes.status, 201);
    const sessionId = sessRes.body.data.session.id;

    // Sealing before scanning must return 422 RF_INCOMPLETE_SCAN
    const prematureSeal = await reqJson(`${API}/wms/rf/sessions/${sessionId}/seal-ship`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': `rf-premature-${crypto.randomUUID()}` },
      body: { carrier: 'FedEx', weightKg: 1.5 },
    });
    assert.equal(prematureSeal.status, 422);
    assert.equal(prematureSeal.body.error?.code, 'RF_INCOMPLETE_SCAN');

    // Unexpected SKU scan -> 422 RF_UNEXPECTED_SKU
    const wrongSku = await reqJson(`${API}/wms/rf/sessions/${sessionId}/scan`, {
      method: 'POST',
      token: admin.accessToken,
      body: { barcode: 'SKU-DOES-NOT-MATCH' },
    });
    assert.equal(wrongSku.status, 422);
    assert.equal(wrongSku.body.error?.code, 'RF_UNEXPECTED_SKU');

    // Valid barcode scan
    const goodScan = await reqJson<{ progress: { complete: boolean } }>(
      `${API}/wms/rf/sessions/${sessionId}/scan`,
      {
        method: 'POST',
        token: admin.accessToken,
        body: { barcode: 'NX-PRO-HEADSET', qty: 1, serial: `SN-TEST-${Date.now()}` },
      },
    );
    assert.equal(goodScan.status, 200);
    assert.equal(goodScan.body.data.progress.complete, true);

    // Overscan -> 422 RF_OVERSCAN_EXCEEDED
    const overscan = await reqJson(`${API}/wms/rf/sessions/${sessionId}/scan`, {
      method: 'POST',
      token: admin.accessToken,
      body: { barcode: 'NX-PRO-HEADSET', qty: 1 },
    });
    assert.equal(overscan.status, 422);
    assert.equal(overscan.body.error?.code, 'RF_OVERSCAN_EXCEEDED');

    // Seal & ship with Idempotency-Key -> returns 4x6 AWB_LABEL
    const sealKey = `rf-seal-${crypto.randomUUID()}`;
    const sealed = await reqJson<{ shipment: { awb: string }; label: { documentType: string; format: string } }>(
      `${API}/wms/rf/sessions/${sessionId}/seal-ship`,
      {
        method: 'POST',
        token: admin.accessToken,
        headers: { 'Idempotency-Key': sealKey },
        body: { carrier: 'FedEx', service: 'Priority Overnight', weightKg: 1.4 },
      },
    );
    assert.equal(sealed.status, 201);
    assert.ok(sealed.body.data.shipment.awb.startsWith('AWB-'));
    assert.equal(sealed.body.data.label.documentType, 'AWB_LABEL');
    assert.equal(sealed.body.data.label.format, '4x6_THERMAL');

    // Replay same seal-ship Idempotency-Key returns cached response
    const sealedReplay = await reqJson(`${API}/wms/rf/sessions/${sessionId}/seal-ship`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': sealKey },
      body: { carrier: 'FedEx', service: 'Priority Overnight', weightKg: 1.4 },
    });
    assert.equal(sealedReplay.status, 201);
    assert.equal(sealedReplay.headers.get('x-idempotent-replay'), 'true');
  });

  it('9. NDR -> CONVERT_RTO creates exactly one idempotent RMA per shipment', async () => {
    const admin = await login('admin@globalretail.io');

    // Create a fresh shipment to test CONVERT_RTO idempotency cleanly
    const shipRes = await reqJson<{ id: string; awb: string }>(`${API}/logistics/shipments`, {
      method: 'POST',
      token: admin.accessToken,
      headers: { 'Idempotency-Key': `ndr-shp-${crypto.randomUUID()}` },
      body: {
        orderNumber: 'ORD-2026-88416',
        carrier: 'UPS',
        service: '2nd Day Air',
        destination: 'Seattle, WA 98101',
        weightKg: 1.8,
      },
    });
    assert.equal(shipRes.status, 201);
    const shipId = shipRes.body.data.id;

    const firstRto = await reqJson<{ rma: { id: string; rmaNumber: string } }>(
      `${API}/logistics/shipments/${shipId}/ndr-resolve`,
      {
        method: 'POST',
        token: admin.accessToken,
        body: { action: 'CONVERT_RTO', notes: 'Consignee refused parcel' },
      },
    );
    assert.equal(firstRto.status, 200);
    assert.ok(firstRto.body.data.rma.id);

    const secondRto = await reqJson<{ rma: { id: string; rmaNumber: string } }>(
      `${API}/logistics/shipments/${shipId}/ndr-resolve`,
      {
        method: 'POST',
        token: admin.accessToken,
        body: { action: 'CONVERT_RTO', notes: 'Duplicate retry' },
      },
    );
    assert.equal(secondRto.status, 200);
    assert.equal(
      secondRto.body.data.rma.id,
      firstRto.body.data.rma.id,
      'CONVERT_RTO must be idempotent and return the same RMA record',
    );
  });

  it('10. Workflow DAG cycle rejection, SSRF webhook block, and Outbox event replay', async () => {
    const admin = await login('admin@globalretail.io');

    // Cyclic workflow graph -> 422 WORKFLOW_CYCLE_DETECTED
    const cyclic = await reqJson(`${API}/workflows/graph`, {
      method: 'PUT',
      token: admin.accessToken,
      body: {
        nodes: [
          { id: 't1', type: 'TRIGGER', title: 'Order Created' },
          { id: 'a1', type: 'ACTION', title: 'Step A' },
          { id: 'a2', type: 'ACTION', title: 'Step B' },
        ],
        edges: [
          { from: 't1', to: 'a1' },
          { from: 'a1', to: 'a2' },
          { from: 'a2', to: 'a1' },
        ],
      },
    });
    assert.equal(cyclic.status, 422);
    assert.equal(cyclic.body.error?.code, 'WORKFLOW_CYCLE_DETECTED');

    // Webhook pointing to cloud metadata IP -> 422 WEBHOOK_SSRF_BLOCKED
    const ssrf = await reqJson(`${API}/integrations/webhooks`, {
      method: 'POST',
      token: admin.accessToken,
      body: {
        name: 'Blocked Metadata Webhook',
        url: 'http://169.254.169.254/latest/meta-data/',
        events: ['oms.order.created'],
      },
    });
    assert.equal(ssrf.status, 422);
    assert.equal(ssrf.body.error?.code, 'WEBHOOK_SSRF_BLOCKED');

    // Replay seeded Outbox event evt-01
    const replay = await reqJson<{ id: string; status: string }>(`${API}/integrations/events/evt-01/replay`, {
      method: 'POST',
      token: admin.accessToken,
    });
    assert.equal(replay.status, 200);
    assert.equal(replay.body.success, true);
  });
});
