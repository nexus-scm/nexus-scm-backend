import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import { Router } from 'express';
import { desc, eq, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import { auditLogs, rbacPolicies, refreshTokens, tenantUsers, tenants, warehouses } from '../db/schema.js';
import { requireAuth, requirePlatformSuperAdmin, signAccessToken } from '../middleware/auth.js';
import { writeAuditLog } from '../services/audit.js';
import { cache } from '../services/cache.js';
import { eventBus } from '../services/eventBus.js';
import {
  ALL_MODULES,
  AppError,
  DEFAULT_RBAC_MATRIX,
  KafkaTopics,
  SystemRoles,
  ok,
} from '../types/api.js';

export const platformRouter = Router();

// Exit impersonation is callable by an impersonating token (before super-admin gate)
platformRouter.post('/impersonation/exit', requireAuth, async (req, res, next) => {
  try {
    const auth = req.auth!;
    if (!auth.impersonatedBy) {
      throw new AppError('INVALID_STATE_TRANSITION', 'Current session is not an active impersonation session', [], undefined, 409);
    }

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.impersonatedBy,
      actorRole: SystemRoles.PLATFORM_SUPER_ADMIN,
      impersonatedBy: auth.impersonatedBy,
      action: 'SUPER_ADMIN_IMPERSONATION_END',
      target: auth.tenant.code,
      severity: 'GOVERNANCE',
      req,
    });

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.PLATFORM_GOVERNANCE,
      partitionKey: auth.tenantId,
      eventType: 'platform.impersonation.ended',
      sourceModule: 'PLATFORM',
      actor: auth.impersonatedBy,
      summary: `Super Admin ${auth.impersonatedBy} exited impersonation of ${auth.tenant.code}`,
      payload: { tenantId: auth.tenantId, impersonatedBy: auth.impersonatedBy },
    });

    res.json(ok({ exited: true, tenantId: auth.tenantId }, 'Impersonation session terminated'));
  } catch (err) {
    next(err);
  }
});

// Rule 1: ALL /api/v1/platform/* routes strictly require Platform Super Admin
platformRouter.use(requireAuth, requirePlatformSuperAdmin);

// GET /api/v1/platform/overview
platformRouter.get('/overview', async (_req, res, next) => {
  try {
    const allTenants = await db.select().from(tenants).orderBy(desc(tenants.createdAt));
    const recentLogs = await db
      .select()
      .from(auditLogs)
      .where(eq(auditLogs.severity, 'GOVERNANCE'))
      .orderBy(desc(auditLogs.timestamp))
      .limit(20);

    const activeTenants = allTenants.filter((t) => t.status === 'ACTIVE');
    const suspendedTenants = allTenants.filter((t) => t.status === 'SUSPENDED');
    const activeMrr = activeTenants.reduce((sum, t) => sum + Number(t.mrr || 0), 0);
    const totalMonthlyOrders = allTenants.reduce((sum, t) => sum + Number(t.monthlyOrders || 0), 0);
    const totalUsers = allTenants.reduce((sum, t) => sum + Number(t.activeUsers || 0), 0);

    res.json(
      ok({
        totalTenants: allTenants.length,
        activeTenants: activeTenants.length,
        suspendedTenants: suspendedTenants.length,
        activeMrr,
        totalMrr: activeMrr,
        totalMonthlyOrders,
        totalActiveUsers: totalUsers,
        recentGovernanceLogs: recentLogs.map((l) => ({
          id: l.id,
          timestamp: l.timestamp,
          tenantId: l.tenantId,
          actorEmail: l.actorEmail,
          actorRole: l.actorRole,
          action: l.action,
          target: l.target,
          severity: l.severity,
        })),
      }),
    );
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/platform/tenants?status=&plan=&search=
platformRouter.get('/tenants', async (req, res, next) => {
  try {
    const statusFilter = String(req.query['status'] || '').toUpperCase();
    const planFilter = String(req.query['plan'] || '');
    const search = String(req.query['search'] || '').trim().toLowerCase();

    let rows = await db.select().from(tenants).orderBy(desc(tenants.createdAt));
    if (statusFilter && statusFilter !== 'ALL') {
      rows = rows.filter((t) => t.status === statusFilter);
    }
    if (planFilter && planFilter !== 'ALL') {
      rows = rows.filter((t) => t.plan.toLowerCase() === planFilter.toLowerCase());
    }
    if (search) {
      rows = rows.filter(
        (t) =>
          t.name.toLowerCase().includes(search) ||
          t.code.toLowerCase().includes(search) ||
          t.portalName.toLowerCase().includes(search),
      );
    }
    res.json(ok(rows));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/platform/tenants (3-step Provisioning Wizard: Tenant + RBAC + Default Warehouse + Client Tenant Admin)
platformRouter.post('/tenants', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const code = String(body.code || '')
      .trim()
      .toUpperCase()
      .replace(/[^A-Z0-9_-]/g, '');
    const name = String(body.name || '').trim();
    const portalName = String(body.portalName || `${name} Control Tower`).trim();
    const accentColor = String(body.accentColor || '#2563EB').trim();
    const plan = ['Starter', 'Growth', 'Enterprise'].includes(body.plan) ? body.plan : 'Enterprise';
    const region = String(body.region || 'US-East').trim();
    const seatLimit = Number(body.seatLimit) || (plan === 'Enterprise' ? 100 : plan === 'Growth' ? 40 : 15);
    const orderQuota = Number(body.orderQuota) || (plan === 'Enterprise' ? 250000 : plan === 'Growth' ? 75000 : 15000);
    const mrr = Number(body.mrr) || (plan === 'Enterprise' ? 18500 : plan === 'Growth' ? 6500 : 1900);
    const customDomain = typeof body.customDomain === 'string' && body.customDomain.trim() ? body.customDomain.trim() : null;
    const ssoEnabled = Boolean(body.ssoEnabled);
    const mfaRequired = Boolean(body.mfaRequired);
    const enabledModules: string[] = Array.isArray(body.enabledModules) && body.enabledModules.length > 0
      ? body.enabledModules.filter((m: unknown) => typeof m === 'string' && (ALL_MODULES as readonly string[]).includes(m))
      : [...ALL_MODULES];

    const initialAdminEmail = String(body.initialAdminEmail || body.adminEmail || `admin@${code.toLowerCase()}.nexus-scm.io`)
      .trim()
      .toLowerCase();
    const initialAdminName = String(body.initialAdminName || body.adminName || `${name} Admin`).trim();
    const initialPassword = String(body.initialAdminPassword || 'Admin@123');

    if (!code || !name) {
      throw new AppError('VALIDATION_ERROR', 'Tenant code and name are required', [], {
        code: !code ? 'Required' : '',
        name: !name ? 'Required' : '',
      }, 400);
    }

    const existing = await db.select().from(tenants).where(eq(tenants.code, code)).limit(1);
    if (existing.length > 0) {
      throw new AppError('DUPLICATE_TENANT_CODE', `Tenant code '${code}' already exists`, [], undefined, 409);
    }

    const tenantId = `ten-${code.toLowerCase()}-${Date.now().toString(36)}`;
    const adminUserId = crypto.randomUUID();
    const passwordHash = await bcrypt.hash(initialPassword, 10);

    const createdTenant = await db.transaction(async (tx) => {
      const [t] = await tx
        .insert(tenants)
        .values({
          id: tenantId,
          code,
          name,
          portalName,
          accentColor,
          plan,
          region,
          activeUsers: 1,
          seatLimit,
          monthlyOrders: 0,
          orderQuota,
          mrr,
          customDomain,
          ssoEnabled,
          mfaRequired,
          enabledModules,
          status: 'ACTIVE',
        })
        .returning();

      // Seed default RBAC matrix for all 6 system roles
      for (const [role, perms] of Object.entries(DEFAULT_RBAC_MATRIX)) {
        await tx.insert(rbacPolicies).values({
          id: crypto.randomUUID(),
          tenantId,
          role,
          permissions: [...perms],
        });
      }

      // Seed initial default warehouse node
      await tx.insert(warehouses).values({
        id: `wh-${code.toLowerCase()}-01`,
        tenantId,
        code: `${code.slice(0, 4)}-FC01`,
        name: `${name} Primary FC-01`,
        region,
        utilizationPct: 0,
        activeWaves: 0,
        openGrns: 0,
        pickRatePerHr: 120,
        dockDoorsTotal: 16,
        dockDoorsActive: 4,
        status: 'HEALTHY',
      });

      // Seed initial Client Tenant Admin
      await tx.insert(tenantUsers).values({
        id: adminUserId,
        tenantId,
        fullName: initialAdminName,
        email: initialAdminEmail,
        passwordHash,
        role: SystemRoles.CLIENT_TENANT_ADMIN,
        warehouseScope: 'All Warehouses',
        mfaEnabled: mfaRequired,
        status: 'ACTIVE',
      });

      return t;
    });

    await writeAuditLog({
      tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'TENANT_PROVISIONED',
      target: `${code} (${name})`,
      severity: 'GOVERNANCE',
      afterState: { tenantId, code, plan, enabledModules },
      req,
    });

    await eventBus.publish({
      tenantId,
      topic: KafkaTopics.PLATFORM_GOVERNANCE,
      partitionKey: tenantId,
      eventType: 'platform.tenant.provisioned',
      sourceModule: 'PLATFORM',
      actor: auth.email,
      summary: `Provisioned tenant ${code} (${plan}) with ${enabledModules.length} modules`,
      payload: { tenantId, code, plan, enabledModules, initialAdminEmail },
    });

    res.status(201).json(
      ok(
        {
          tenant: createdTenant,
          initialAdmin: { id: adminUserId, email: initialAdminEmail, fullName: initialAdminName, role: SystemRoles.CLIENT_TENANT_ADMIN },
        },
        `Tenant ${code} provisioned successfully`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// PATCH /api/v1/platform/tenants/:id/status
platformRouter.patch('/tenants/:id/status', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const status = String(req.body?.status || '').toUpperCase();
    if (status !== 'ACTIVE' && status !== 'SUSPENDED') {
      throw new AppError('VALIDATION_ERROR', 'status must be ACTIVE or SUSPENDED', [], { status: 'Invalid status' }, 400);
    }

    const [before] = await db.select().from(tenants).where(eq(tenants.id, req.params.id)).limit(1);
    if (!before) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    }

    const [updated] = await db
      .update(tenants)
      .set({ status, updatedAt: new Date() })
      .where(eq(tenants.id, req.params.id))
      .returning();

    if (status === 'SUSPENDED') {
      cache.markTenantSuspended(updated.id);
      // Immediately revoke all active sessions & refresh tokens for this tenant
      await db.update(refreshTokens).set({ revoked: true }).where(eq(refreshTokens.tenantId, updated.id));
      await db
        .update(tenantUsers)
        .set({ tokenVersion: sql`${tenantUsers.tokenVersion} + 1` })
        .where(eq(tenantUsers.tenantId, updated.id));
    } else {
      cache.markTenantActive(updated.id);
    }

    await writeAuditLog({
      tenantId: updated.id,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: status === 'SUSPENDED' ? 'TENANT_SUSPENDED' : 'TENANT_ACTIVATED',
      target: updated.code,
      severity: 'GOVERNANCE',
      beforeState: { status: before.status },
      afterState: { status: updated.status },
      req,
    });

    await eventBus.publish({
      tenantId: updated.id,
      topic: KafkaTopics.PLATFORM_GOVERNANCE,
      partitionKey: updated.id,
      eventType: 'platform.tenant.status_changed',
      sourceModule: 'PLATFORM',
      actor: auth.email,
      summary: `Tenant ${updated.code} status changed to ${status}`,
      payload: { tenantId: updated.id, status },
    });

    res.json(ok(updated, `Tenant status updated to ${status}`));
  } catch (err) {
    next(err);
  }
});

// PATCH /api/v1/platform/tenants/:id/branding
platformRouter.patch('/tenants/:id/branding', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const updates: Partial<typeof tenants.$inferInsert> = { updatedAt: new Date() };
    if (typeof body.portalName === 'string') updates.portalName = body.portalName.trim();
    if (typeof body.accentColor === 'string') updates.accentColor = body.accentColor.trim();
    if (typeof body.customDomain === 'string' || body.customDomain === null) updates.customDomain = body.customDomain;
    if (typeof body.ssoEnabled === 'boolean') updates.ssoEnabled = body.ssoEnabled;
    if (typeof body.mfaRequired === 'boolean') updates.mfaRequired = body.mfaRequired;

    const [updated] = await db
      .update(tenants)
      .set(updates)
      .where(eq(tenants.id, req.params.id))
      .returning();

    if (!updated) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    }

    await writeAuditLog({
      tenantId: updated.id,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'TENANT_BRANDING_UPDATED',
      target: updated.code,
      severity: 'GOVERNANCE',
      afterState: updates as Record<string, unknown>,
      req,
    });

    res.json(ok(updated, 'Tenant branding updated'));
  } catch (err) {
    next(err);
  }
});

// PATCH /api/v1/platform/tenants/:id/modules
platformRouter.patch('/tenants/:id/modules', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const enabledModules: unknown = req.body?.enabledModules;
    if (!Array.isArray(enabledModules)) {
      throw new AppError('VALIDATION_ERROR', 'enabledModules array is required', [], { enabledModules: 'Must be an array' }, 400);
    }

    const filtered = enabledModules.filter(
      (m): m is string => typeof m === 'string' && (ALL_MODULES as readonly string[]).includes(m),
    );

    const [updated] = await db
      .update(tenants)
      .set({ enabledModules: filtered, updatedAt: new Date() })
      .where(eq(tenants.id, req.params.id))
      .returning();

    if (!updated) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    }

    await writeAuditLog({
      tenantId: updated.id,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'TENANT_MODULES_UPDATED',
      target: updated.code,
      severity: 'GOVERNANCE',
      afterState: { enabledModules: filtered },
      req,
    });

    res.json(ok(updated, 'Tenant module entitlements updated'));
  } catch (err) {
    next(err);
  }
});

// PATCH /api/v1/platform/tenants/:id/subscription
platformRouter.patch('/tenants/:id/subscription', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const body = req.body ?? {};
    const updates: Partial<typeof tenants.$inferInsert> = { updatedAt: new Date() };
    if (['Starter', 'Growth', 'Enterprise'].includes(body.plan)) updates.plan = body.plan;
    if (typeof body.seatLimit === 'number' && body.seatLimit > 0) updates.seatLimit = body.seatLimit;
    if (typeof body.orderQuota === 'number' && body.orderQuota > 0) updates.orderQuota = body.orderQuota;
    if (typeof body.mrr === 'number' && body.mrr >= 0) updates.mrr = body.mrr;

    const [updated] = await db
      .update(tenants)
      .set(updates)
      .where(eq(tenants.id, req.params.id))
      .returning();

    if (!updated) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    }

    await writeAuditLog({
      tenantId: updated.id,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'TENANT_SUBSCRIPTION_UPDATED',
      target: updated.code,
      severity: 'GOVERNANCE',
      afterState: updates as Record<string, unknown>,
      req,
    });

    res.json(ok(updated, 'Tenant subscription updated'));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/platform/tenants/:id/impersonate
platformRouter.post('/tenants/:id/impersonate', async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [targetTenant] = await db.select().from(tenants).where(eq(tenants.id, req.params.id)).limit(1);
    if (!targetTenant) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Target tenant not found', [], undefined, 404);
    }

    const impersonationToken = signAccessToken({
      sub: `imp:${auth.userId}`,
      tenantId: targetTenant.id,
      email: auth.email,
      fullName: `Impersonated (${auth.email})`,
      role: SystemRoles.CLIENT_TENANT_ADMIN,
      superAdmin: false,
      warehouseScope: 'All Warehouses',
      tokenVersion: 1,
      impersonatedBy: auth.email,
      expiresInMinutes: 30,
    });

    await writeAuditLog({
      tenantId: targetTenant.id,
      actorEmail: auth.email,
      actorRole: auth.role,
      impersonatedBy: auth.email,
      action: 'SUPER_ADMIN_IMPERSONATION_START',
      target: targetTenant.code,
      severity: 'GOVERNANCE',
      req,
    });

    await eventBus.publish({
      tenantId: targetTenant.id,
      topic: KafkaTopics.PLATFORM_GOVERNANCE,
      partitionKey: targetTenant.id,
      eventType: 'platform.impersonation.started',
      sourceModule: 'PLATFORM',
      actor: auth.email,
      summary: `Super Admin ${auth.email} started 30m impersonation of ${targetTenant.code}`,
      payload: { targetTenantId: targetTenant.id, impersonatedBy: auth.email },
    });

    res.json(
      ok(
        {
          accessToken: impersonationToken,
          impersonatedBy: auth.email,
          expiresInMinutes: 30,
          tenant: targetTenant,
          role: SystemRoles.CLIENT_TENANT_ADMIN,
        },
        `Impersonation token issued for tenant ${targetTenant.code}`,
      ),
    );
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/platform/audit-logs (cross-tenant governance log)
platformRouter.get('/audit-logs', async (req, res, next) => {
  try {
    const severity = String(req.query['severity'] || '').toUpperCase();
    const rows = await db.select().from(auditLogs).orderBy(desc(auditLogs.timestamp)).limit(200);
    const filtered = severity && severity !== 'ALL' ? rows.filter((r) => r.severity === severity) : rows;
    res.json(
      ok(
        filtered.map((l) => ({
          id: l.id,
          timestamp: l.timestamp,
          tenantId: l.tenantId,
          actorEmail: l.actorEmail,
          actorRole: l.actorRole,
          impersonatedBy: l.impersonatedBy,
          action: l.action,
          target: l.target,
          severity: l.severity,
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
});
