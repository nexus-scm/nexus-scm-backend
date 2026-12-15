import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import { Router } from 'express';
import { and, desc, eq, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import { auditLogs, rbacPolicies, refreshTokens, tenantUsers, tenants } from '../db/schema.js';
import { requireActiveTenant, requireAuth, requirePermission } from '../middleware/auth.js';
import { writeAuditLog } from '../services/audit.js';
import { cache } from '../services/cache.js';
import {
  ALL_PERMISSIONS,
  AppError,
  DEFAULT_RBAC_MATRIX,
  Permissions,
  SystemRoles,
  csvCell,
  ok,
  paginate,
} from '../types/api.js';

export const tenantAdminRouter = Router();

tenantAdminRouter.use(requireAuth, requireActiveTenant);

const ALLOWED_CLIENT_ROLES = new Set<string>([
  SystemRoles.CLIENT_TENANT_ADMIN,
  SystemRoles.VP_SUPPLY_CHAIN,
  SystemRoles.WAREHOUSE_MANAGER,
  SystemRoles.INVENTORY_CONTROLLER,
  SystemRoles.FINANCE_RECONCILIATION,
]);

function formatTenantUser(u: typeof tenantUsers.$inferSelect) {
  return {
    id: u.id,
    tenantId: u.tenantId,
    fullName: u.fullName,
    email: u.email,
    role: u.role,
    warehouseScope: u.warehouseScope || 'All Warehouses',
    mfaEnabled: u.mfaEnabled,
    lastActive: u.lastActive,
    status: u.status,
  };
}

// ---------- USERS (/admin/users AND /users) ----------

const listUsersHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const rows = await db
      .select()
      .from(tenantUsers)
      .where(eq(tenantUsers.tenantId, req.auth!.tenantId))
      .orderBy(desc(tenantUsers.createdAt));

    res.json(ok(rows.map(formatTenantUser)));
  } catch (err) {
    next(err);
  }
};

const inviteUserHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const fullName = String(req.body?.fullName || '').trim();
    const email = String(req.body?.email || '').trim().toLowerCase();
    const role = String(req.body?.role || SystemRoles.WAREHOUSE_MANAGER).trim();
    const warehouseScope = String(req.body?.warehouseScope || 'All Warehouses').trim() || 'All Warehouses';
    const tempPassword = String(req.body?.password || 'Welcome@123');

    if (!fullName || !email || !email.includes('@')) {
      throw new AppError('VALIDATION_ERROR', 'Valid fullName and email are required', [], {
        fullName: !fullName ? 'Required' : '',
        email: !email.includes('@') ? 'Valid email required' : '',
      }, 400);
    }

    if (role === SystemRoles.PLATFORM_SUPER_ADMIN && !auth.superAdmin) {
      throw new AppError(
        'FORBIDDEN_ROLE_ESCALATION',
        'Client Tenant Admin cannot assign Platform Super Admin role',
        [],
        undefined,
        403,
      );
    }
    if (!ALLOWED_CLIENT_ROLES.has(role) && !auth.superAdmin) {
      throw new AppError('VALIDATION_ERROR', `Invalid role '${role}'`, [], { role: 'Unsupported role' }, 400);
    }

    const [tenant] = await db.select().from(tenants).where(eq(tenants.id, auth.tenantId)).limit(1);
    if (!tenant) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    }

    const currentUsers = await db
      .select()
      .from(tenantUsers)
      .where(and(eq(tenantUsers.tenantId, auth.tenantId), eq(tenantUsers.status, 'ACTIVE')));

    if (currentUsers.length >= tenant.seatLimit) {
      throw new AppError(
        'SEAT_QUOTA_EXCEEDED',
        `Active seat limit (${tenant.seatLimit}) reached on ${tenant.plan} plan`,
        [`activeUsers: ${currentUsers.length}`, `seatLimit: ${tenant.seatLimit}`],
        undefined,
        422,
      );
    }

    const existing = await db
      .select()
      .from(tenantUsers)
      .where(and(eq(tenantUsers.tenantId, auth.tenantId), eq(tenantUsers.email, email)))
      .limit(1);
    if (existing.length > 0) {
      throw new AppError('DUPLICATE_RESOURCE', `User with email '${email}' already exists in this tenant`, [], undefined, 409);
    }

    const passwordHash = await bcrypt.hash(tempPassword, 10);
    const [created] = await db
      .insert(tenantUsers)
      .values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        fullName,
        email,
        passwordHash,
        role,
        warehouseScope,
        mfaEnabled: tenant.mfaRequired,
        status: 'INVITED',
      })
      .returning();

    await db
      .update(tenants)
      .set({ activeUsers: currentUsers.length + 1, updatedAt: new Date() })
      .where(eq(tenants.id, auth.tenantId));

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'USER_INVITED',
      target: `${email} (${role})`,
      severity: 'SECURITY',
      afterState: { email, role, warehouseScope },
      req,
    });

    res.status(201).json(ok(formatTenantUser(created), `User ${email} invited`));
  } catch (err) {
    next(err);
  }
};

const patchUserHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const [target] = await db
      .select()
      .from(tenantUsers)
      .where(and(eq(tenantUsers.id, String(req.params.id)), eq(tenantUsers.tenantId, auth.tenantId)))
      .limit(1);

    if (!target) {
      throw new AppError('RESOURCE_NOT_FOUND', 'User not found', [], undefined, 404);
    }

    const nextRole = typeof req.body?.role === 'string' ? req.body.role.trim() : target.role;
    const nextStatus = typeof req.body?.status === 'string' ? req.body.status.toUpperCase() : target.status;
    const nextScope =
      typeof req.body?.warehouseScope === 'string'
        ? req.body.warehouseScope.trim() || 'All Warehouses'
        : target.warehouseScope;

    if (nextRole === SystemRoles.PLATFORM_SUPER_ADMIN && !auth.superAdmin) {
      throw new AppError(
        'FORBIDDEN_ROLE_ESCALATION',
        'Cannot escalate user to Platform Super Admin',
        [],
        undefined,
        403,
      );
    }

    // Protect against demoting or suspending the LAST active Client Tenant Admin
    const removingAdmin =
      target.role === SystemRoles.CLIENT_TENANT_ADMIN &&
      (nextRole !== SystemRoles.CLIENT_TENANT_ADMIN || nextStatus === 'SUSPENDED');

    if (removingAdmin) {
      const otherAdmins = await db
        .select()
        .from(tenantUsers)
        .where(
          and(
            eq(tenantUsers.tenantId, auth.tenantId),
            eq(tenantUsers.role, SystemRoles.CLIENT_TENANT_ADMIN),
            eq(tenantUsers.status, 'ACTIVE'),
          ),
        );
      if (otherAdmins.filter((a) => a.id !== target.id).length === 0) {
        throw new AppError(
          'LAST_TENANT_ADMIN_LOCKED',
          'Cannot demote or suspend the last active Client Tenant Admin',
          [],
          undefined,
          409,
        );
      }
    }

    const updates: Partial<typeof tenantUsers.$inferInsert> = {
      role: nextRole,
      status: nextStatus,
      warehouseScope: nextScope,
    };
    if (nextStatus === 'SUSPENDED') {
      updates.tokenVersion = target.tokenVersion + 1;
    }

    const [updated] = await db
      .update(tenantUsers)
      .set(updates)
      .where(eq(tenantUsers.id, target.id))
      .returning();

    if (nextStatus === 'SUSPENDED') {
      await db.update(refreshTokens).set({ revoked: true }).where(eq(refreshTokens.userId, target.id));
    }

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'USER_UPDATED',
      target: target.email,
      severity: 'SECURITY',
      beforeState: { role: target.role, status: target.status, warehouseScope: target.warehouseScope },
      afterState: { role: updated.role, status: updated.status, warehouseScope: updated.warehouseScope },
      req,
    });

    res.json(ok(formatTenantUser(updated), 'User updated'));
  } catch (err) {
    next(err);
  }
};

const revokeSessionsHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const [target] = await db
      .select()
      .from(tenantUsers)
      .where(and(eq(tenantUsers.id, String(req.params.id)), eq(tenantUsers.tenantId, auth.tenantId)))
      .limit(1);

    if (!target) {
      throw new AppError('RESOURCE_NOT_FOUND', 'User not found', [], undefined, 404);
    }

    await db.transaction(async (tx) => {
      await tx
        .update(tenantUsers)
        .set({ tokenVersion: sql`${tenantUsers.tokenVersion} + 1` })
        .where(eq(tenantUsers.id, target.id));
      await tx.update(refreshTokens).set({ revoked: true }).where(eq(refreshTokens.userId, target.id));
    });

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'USER_SESSIONS_REVOKED',
      target: target.email,
      severity: 'SECURITY',
      req,
    });

    res.json(ok({ userId: target.id, revoked: true }, `All active sessions revoked for ${target.email}`));
  } catch (err) {
    next(err);
  }
};

tenantAdminRouter.get('/admin/users', requirePermission(Permissions.TENANT_USER_MANAGE), listUsersHandler);
tenantAdminRouter.post('/admin/users/invite', requirePermission(Permissions.TENANT_USER_MANAGE), inviteUserHandler);
tenantAdminRouter.patch('/admin/users/:id', requirePermission(Permissions.TENANT_USER_MANAGE), patchUserHandler);
tenantAdminRouter.post('/admin/users/:id/revoke-sessions', requirePermission(Permissions.TENANT_USER_MANAGE), revokeSessionsHandler);

// Legacy aliases
tenantAdminRouter.get('/users', requirePermission(Permissions.TENANT_USER_MANAGE), listUsersHandler);
tenantAdminRouter.post('/users/invite', requirePermission(Permissions.TENANT_USER_MANAGE), inviteUserHandler);
tenantAdminRouter.patch('/users/:id', requirePermission(Permissions.TENANT_USER_MANAGE), patchUserHandler);
tenantAdminRouter.post('/users/:id/revoke-sessions', requirePermission(Permissions.TENANT_USER_MANAGE), revokeSessionsHandler);

// ---------- RBAC MATRIX (/admin/rbac AND /rbac) ----------

const getRbacHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const rows = await db
      .select()
      .from(rbacPolicies)
      .where(eq(rbacPolicies.tenantId, req.auth!.tenantId));

    const matrix: Record<string, string[]> = {};
    for (const [role, defaults] of Object.entries(DEFAULT_RBAC_MATRIX)) {
      if (role === SystemRoles.PLATFORM_SUPER_ADMIN) continue;
      const found = rows.find((r) => r.role === role);
      matrix[role] = found ? found.permissions : [...defaults];
    }

    res.json(ok({ permissions: ALL_PERMISSIONS, matrix }));
  } catch (err) {
    next(err);
  }
};

const putRbacHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const auth = req.auth!;
    const role = String(req.body?.role || '').trim();
    if (!ALLOWED_CLIENT_ROLES.has(role)) {
      throw new AppError('FORBIDDEN_ROLE_ESCALATION', `Role '${role}' cannot be edited at tenant level`, [], undefined, 403);
    }

    // Support both single toggle { role, permission, enabled } and bulk { role, permissions: string[] }
    const [existing] = await db
      .select()
      .from(rbacPolicies)
      .where(and(eq(rbacPolicies.tenantId, auth.tenantId), eq(rbacPolicies.role, role)))
      .limit(1);

    const currentPerms = existing ? [...existing.permissions] : [...(DEFAULT_RBAC_MATRIX[role as keyof typeof DEFAULT_RBAC_MATRIX] ?? [])];
    let nextPerms: string[];

    if (Array.isArray(req.body?.permissions)) {
      nextPerms = req.body.permissions.filter(
        (p: unknown): p is string => typeof p === 'string' && (ALL_PERMISSIONS as readonly string[]).includes(p),
      );
    } else if (typeof req.body?.permission === 'string') {
      const perm = req.body.permission.trim();
      const enabled = Boolean(req.body.enabled);
      if (!(ALL_PERMISSIONS as readonly string[]).includes(perm)) {
        throw new AppError('VALIDATION_ERROR', `Unknown permission key '${perm}'`, [], { permission: 'Invalid key' }, 400);
      }
      const set = new Set(currentPerms);
      if (enabled) set.add(perm);
      else set.delete(perm);
      nextPerms = Array.from(set);
    } else {
      throw new AppError('VALIDATION_ERROR', 'Provide { role, permission, enabled } or { role, permissions[] }', [], undefined, 400);
    }

    // Prevent tenant admin lockout
    if (role === SystemRoles.CLIENT_TENANT_ADMIN && !nextPerms.includes(Permissions.TENANT_USER_MANAGE)) {
      throw new AppError(
        'LOCKOUT_PREVENTED',
        'Cannot remove TENANT.USER.MANAGE from Client Tenant Admin',
        [],
        undefined,
        409,
      );
    }

    if (existing) {
      await db
        .update(rbacPolicies)
        .set({ permissions: nextPerms, updatedAt: new Date() })
        .where(eq(rbacPolicies.id, existing.id));
    } else {
      await db.insert(rbacPolicies).values({
        id: crypto.randomUUID(),
        tenantId: auth.tenantId,
        role,
        permissions: nextPerms,
      });
    }

    cache.invalidateTenantRbac(auth.tenantId);

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'RBAC_POLICY_UPDATED',
      target: role,
      severity: 'SECURITY',
      beforeState: { permissions: currentPerms },
      afterState: { permissions: nextPerms },
      req,
    });

    res.json(ok({ role, permissions: nextPerms }, `RBAC updated for ${role}`));
  } catch (err) {
    next(err);
  }
};

tenantAdminRouter.get('/admin/rbac', requirePermission(Permissions.TENANT_USER_MANAGE), getRbacHandler);
tenantAdminRouter.put('/admin/rbac', requirePermission(Permissions.TENANT_USER_MANAGE), putRbacHandler);
tenantAdminRouter.get('/rbac', requirePermission(Permissions.TENANT_USER_MANAGE), getRbacHandler);
tenantAdminRouter.put('/rbac', requirePermission(Permissions.TENANT_USER_MANAGE), putRbacHandler);

// ---------- BRANDING & ENTITLEMENTS (/admin/branding, /admin/entitlements, /tenant/settings) ----------

const getBrandingHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const [t] = await db.select().from(tenants).where(eq(tenants.id, req.auth!.tenantId)).limit(1);
    if (!t) throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    res.json(
      ok({
        id: t.id,
        code: t.code,
        name: t.name,
        portalName: t.portalName,
        accentColor: t.accentColor,
        customDomain: t.customDomain,
        ssoEnabled: t.ssoEnabled,
        mfaRequired: t.mfaRequired,
        plan: t.plan,
        region: t.region,
        status: t.status,
      }),
    );
  } catch (err) {
    next(err);
  }
};

const putBrandingHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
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
      .where(eq(tenants.id, auth.tenantId))
      .returning();

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'TENANT_SETTINGS_UPDATED',
      target: updated.code,
      severity: 'SECURITY',
      afterState: updates as Record<string, unknown>,
      req,
    });

    res.json(ok(updated, 'Tenant branding and security settings updated'));
  } catch (err) {
    next(err);
  }
};

tenantAdminRouter.get('/admin/branding', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), getBrandingHandler);
tenantAdminRouter.put('/admin/branding', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), putBrandingHandler);
tenantAdminRouter.get('/tenant/settings', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), getBrandingHandler);
tenantAdminRouter.put('/tenant/settings', requirePermission(Permissions.TENANT_SETTINGS_MANAGE), putBrandingHandler);

// GET /api/v1/admin/entitlements
tenantAdminRouter.get('/admin/entitlements', async (req, res, next) => {
  try {
    const [t] = await db.select().from(tenants).where(eq(tenants.id, req.auth!.tenantId)).limit(1);
    if (!t) throw new AppError('RESOURCE_NOT_FOUND', 'Tenant not found', [], undefined, 404);
    res.json(
      ok({
        tenantId: t.id,
        code: t.code,
        plan: t.plan,
        region: t.region,
        status: t.status,
        activeUsers: t.activeUsers,
        seatLimit: t.seatLimit,
        seatUsagePct: Math.round((t.activeUsers / Math.max(1, t.seatLimit)) * 100),
        monthlyOrders: t.monthlyOrders,
        orderQuota: t.orderQuota,
        orderQuotaPct: Math.round((t.monthlyOrders / Math.max(1, t.orderQuota)) * 100),
        mrr: t.mrr,
        enabledModules: t.enabledModules,
      }),
    );
  } catch (err) {
    next(err);
  }
});

// ---------- AUDIT LOGS (/admin/audit-logs AND /audit/logs) ----------

const getAuditLogsHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const severity = String(req.query['severity'] || '').toUpperCase();
    const actorEmail = String(req.query['actorEmail'] || '').trim().toLowerCase();
    const page = Math.max(0, Number.parseInt(String(req.query['page'] || '0'), 10) || 0);
    const size = Math.min(200, Math.max(1, Number.parseInt(String(req.query['size'] || '25'), 10) || 25));

    let rows = await db
      .select()
      .from(auditLogs)
      .where(eq(auditLogs.tenantId, req.auth!.tenantId))
      .orderBy(desc(auditLogs.timestamp));

    if (severity && severity !== 'ALL') {
      rows = rows.filter((r) => r.severity === severity);
    }
    if (actorEmail) {
      rows = rows.filter((r) => r.actorEmail.toLowerCase().includes(actorEmail));
    }

    const mapped = rows.map((l) => ({
      id: l.id,
      timestamp: l.timestamp,
      tenantId: l.tenantId,
      actorEmail: l.actorEmail,
      actorRole: l.actorRole,
      impersonatedBy: l.impersonatedBy,
      action: l.action,
      target: l.target,
      severity: l.severity,
      requestId: l.requestId,
    }));

    res.json(ok(paginate(mapped.slice(page * size, (page + 1) * size), page, size, mapped.length)));
  } catch (err) {
    next(err);
  }
};

const exportAuditCsvHandler = async (req: import('express').Request, res: import('express').Response, next: import('express').NextFunction) => {
  try {
    const rows = await db
      .select()
      .from(auditLogs)
      .where(eq(auditLogs.tenantId, req.auth!.tenantId))
      .orderBy(desc(auditLogs.timestamp))
      .limit(5000);

    const header = 'id,timestamp,tenantId,actorEmail,actorRole,action,target,severity,requestId';
    const lines = rows.map((r) =>
      [
        csvCell(r.id),
        csvCell(r.timestamp.toISOString()),
        csvCell(r.tenantId),
        csvCell(r.actorEmail),
        csvCell(r.actorRole),
        csvCell(r.action),
        csvCell(r.target),
        csvCell(r.severity),
        csvCell(r.requestId ?? ''),
      ].join(','),
    );
    res.setHeader('Content-Type', 'text/csv; charset=utf-8');
    res.setHeader('Content-Disposition', 'attachment; filename="nexus-audit-logs.csv"');
    res.send([header, ...lines].join('\n'));
  } catch (err) {
    next(err);
  }
};

tenantAdminRouter.get('/admin/audit-logs', requirePermission(Permissions.TENANT_SETTINGS_MANAGE, Permissions.TENANT_USER_MANAGE), getAuditLogsHandler);
tenantAdminRouter.get('/admin/audit-logs/export-csv', requirePermission(Permissions.TENANT_SETTINGS_MANAGE, Permissions.TENANT_USER_MANAGE), exportAuditCsvHandler);
tenantAdminRouter.get('/audit/logs', requirePermission(Permissions.TENANT_SETTINGS_MANAGE, Permissions.TENANT_USER_MANAGE), getAuditLogsHandler);
tenantAdminRouter.get('/audit/logs/export-csv', requirePermission(Permissions.TENANT_SETTINGS_MANAGE, Permissions.TENANT_USER_MANAGE), exportAuditCsvHandler);
