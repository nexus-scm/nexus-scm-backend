import crypto from 'node:crypto';
import bcrypt from 'bcryptjs';
import { Router } from 'express';
import { and, desc, eq, ilike, or, sql } from 'drizzle-orm';
import { db } from '../db/index.js';
import {
  customers,
  inventoryBalances,
  notifications,
  passwordResetTokens,
  purchaseOrders,
  refreshTokens,
  salesOrders,
  shipments,
  suppliers,
  tenantUsers,
  tenants,
  warehouses,
} from '../db/schema.js';
import {
  JWT_REFRESH_DAYS,
  requireActiveTenant,
  requireAuth,
  resolveEffectivePermissions,
  resolveScopedWarehouseIds,
  sha256,
  signAccessToken,
} from '../middleware/auth.js';
import { writeAuditLog } from '../services/audit.js';
import { cache } from '../services/cache.js';
import { eventBus } from '../services/eventBus.js';
import { ALL_MODULES, AppError, KafkaTopics, SystemRoles, ok } from '../types/api.js';

export const authRouter = Router();

function formatUserProfile(
  user: typeof tenantUsers.$inferSelect,
  permissions: string[],
) {
  const superAdmin = user.role === SystemRoles.PLATFORM_SUPER_ADMIN;
  return {
    id: user.id,
    tenantId: user.tenantId,
    email: user.email,
    fullName: user.fullName,
    superAdmin,
    status: user.status,
    role: user.role,
    roles: [user.role],
    permissions,
    warehouseScope: user.warehouseScope || 'All Warehouses',
    mfaEnabled: user.mfaEnabled,
  };
}

// POST /api/v1/auth/login
authRouter.post('/auth/login', async (req, res, next) => {
  try {
    const email = String(req.body?.email || '').trim().toLowerCase();
    const password = String(req.body?.password || '');
    const tenantCode = typeof req.body?.tenantCode === 'string' ? req.body.tenantCode.trim() : '';

    if (!email || !password) {
      throw new AppError('VALIDATION_ERROR', 'Email and password are required', [], {
        email: !email ? 'Email is required' : '',
        password: !password ? 'Password is required' : '',
      }, 400);
    }

    let userRows = await db
      .select()
      .from(tenantUsers)
      .where(eq(tenantUsers.email, email));

    if (tenantCode && userRows.length > 1) {
      const [t] = await db.select().from(tenants).where(eq(tenants.code, tenantCode)).limit(1);
      if (t) {
        userRows = userRows.filter((u) => u.tenantId === t.id);
      }
    }

    const user = userRows[0];
    if (!user) {
      throw new AppError('INVALID_CREDENTIALS', 'Invalid email or password', [], undefined, 401);
    }

    const valid = await bcrypt.compare(password, user.passwordHash);
    if (!valid) {
      throw new AppError('INVALID_CREDENTIALS', 'Invalid email or password', [], undefined, 401);
    }

    if (user.status === 'SUSPENDED') {
      throw new AppError('TOKEN_REVOKED', 'User account is suspended', [], undefined, 403);
    }

    const [tenant] = await db.select().from(tenants).where(eq(tenants.id, user.tenantId)).limit(1);
    if (!tenant) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Associated tenant not found', [], undefined, 404);
    }

    if (tenant.status === 'SUSPENDED' && user.role !== SystemRoles.PLATFORM_SUPER_ADMIN) {
      cache.markTenantSuspended(tenant.id);
      throw new AppError('TENANT_SUSPENDED', `Tenant ${tenant.code} is currently suspended`, [], undefined, 403);
    }

    const permissions = await resolveEffectivePermissions(tenant.id, user.role);
    const superAdmin = user.role === SystemRoles.PLATFORM_SUPER_ADMIN;

    const accessToken = signAccessToken({
      sub: user.id,
      tenantId: user.tenantId,
      email: user.email,
      fullName: user.fullName,
      role: user.role,
      superAdmin,
      warehouseScope: user.warehouseScope || 'All Warehouses',
      tokenVersion: user.tokenVersion,
    });

    const rawRefresh = crypto.randomBytes(48).toString('base64url');
    const familyId = crypto.randomUUID();
    const expiresAt = new Date(Date.now() + JWT_REFRESH_DAYS * 86400_000);

    await db.insert(refreshTokens).values({
      id: crypto.randomUUID(),
      userId: user.id,
      tenantId: user.tenantId,
      familyId,
      tokenHash: sha256(rawRefresh),
      expiresAt,
      revoked: false,
    });

    await db
      .update(tenantUsers)
      .set({ lastActive: new Date(), status: 'ACTIVE' })
      .where(eq(tenantUsers.id, user.id));

    await writeAuditLog({
      tenantId: user.tenantId,
      actorEmail: user.email,
      actorRole: user.role,
      action: 'USER_LOGIN',
      target: user.email,
      severity: 'SECURITY',
      req,
    });

    res.json(
      ok(
        {
          accessToken,
          refreshToken: rawRefresh,
          user: formatUserProfile(user, permissions),
          tenant: superAdmin ? { ...tenant, enabledModules: [...ALL_MODULES] } : tenant,
        },
        'Authentication successful',
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/auth/refresh (with strict rotation & reuse detection)
authRouter.post('/auth/refresh', async (req, res, next) => {
  try {
    const rawRefresh = String(req.body?.refreshToken || '').trim();
    if (!rawRefresh) {
      throw new AppError('VALIDATION_ERROR', 'refreshToken is required', [], { refreshToken: 'Required' }, 400);
    }

    const tokenHash = sha256(rawRefresh);
    const [existing] = await db
      .select()
      .from(refreshTokens)
      .where(eq(refreshTokens.tokenHash, tokenHash))
      .limit(1);

    if (!existing) {
      throw new AppError('TOKEN_REVOKED', 'Refresh token not recognized', [], undefined, 401);
    }

    // Reuse detection: if already revoked or replaced, revoke the ENTIRE token family immediately
    if (existing.revoked || existing.replacedByHash) {
      await db
        .update(refreshTokens)
        .set({ revoked: true })
        .where(eq(refreshTokens.familyId, existing.familyId));

      await writeAuditLog({
        tenantId: existing.tenantId,
        actorEmail: existing.userId,
        actorRole: 'SYSTEM',
        action: 'REFRESH_TOKEN_REUSE_DETECTED',
        target: existing.familyId,
        severity: 'SECURITY',
        req,
      });

      throw new AppError(
        'REFRESH_TOKEN_REUSE_DETECTED',
        'Refresh token reuse detected; entire session family has been revoked',
        [],
        undefined,
        401,
      );
    }

    if (existing.expiresAt.getTime() < Date.now()) {
      throw new AppError('TOKEN_EXPIRED', 'Refresh token has expired', [], undefined, 401);
    }

    const [user] = await db.select().from(tenantUsers).where(eq(tenantUsers.id, existing.userId)).limit(1);
    const [tenant] = await db.select().from(tenants).where(eq(tenants.id, existing.tenantId)).limit(1);

    if (!user || !tenant || user.status === 'SUSPENDED') {
      throw new AppError('TOKEN_REVOKED', 'User session is no longer valid', [], undefined, 401);
    }
    if (tenant.status === 'SUSPENDED' && user.role !== SystemRoles.PLATFORM_SUPER_ADMIN) {
      throw new AppError('TENANT_SUSPENDED', `Tenant ${tenant.code} is suspended`, [], undefined, 403);
    }

    const nextRefresh = crypto.randomBytes(48).toString('base64url');
    const nextHash = sha256(nextRefresh);

    await db.transaction(async (tx) => {
      await tx
        .update(refreshTokens)
        .set({ revoked: true, replacedByHash: nextHash })
        .where(eq(refreshTokens.id, existing.id));

      await tx.insert(refreshTokens).values({
        id: crypto.randomUUID(),
        userId: user.id,
        tenantId: user.tenantId,
        familyId: existing.familyId,
        tokenHash: nextHash,
        expiresAt: new Date(Date.now() + JWT_REFRESH_DAYS * 86400_000),
        revoked: false,
      });
    });

    const permissions = await resolveEffectivePermissions(tenant.id, user.role);
    const superAdmin = user.role === SystemRoles.PLATFORM_SUPER_ADMIN;

    const accessToken = signAccessToken({
      sub: user.id,
      tenantId: user.tenantId,
      email: user.email,
      fullName: user.fullName,
      role: user.role,
      superAdmin,
      warehouseScope: user.warehouseScope || 'All Warehouses',
      tokenVersion: user.tokenVersion,
    });

    res.json(
      ok({
        accessToken,
        refreshToken: nextRefresh,
        user: formatUserProfile(user, permissions),
      }),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/auth/logout
authRouter.post('/auth/logout', async (req, res, next) => {
  try {
    const rawRefresh = typeof req.body?.refreshToken === 'string' ? req.body.refreshToken.trim() : '';
    const authHeader = req.headers.authorization;
    if (authHeader && authHeader.startsWith('Bearer ')) {
      const accessToken = authHeader.slice('Bearer '.length).trim();
      cache.blacklistToken(sha256(accessToken), 3600);
    }
    if (rawRefresh) {
      const hash = sha256(rawRefresh);
      const [row] = await db
        .select()
        .from(refreshTokens)
        .where(eq(refreshTokens.tokenHash, hash))
        .limit(1);
      if (row) {
        await db.update(refreshTokens).set({ revoked: true }).where(eq(refreshTokens.familyId, row.familyId));
      }
    }
    res.json(ok({ loggedOut: true }, 'Session revoked successfully'));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/auth/forgot-password (always 200 to prevent account enumeration)
authRouter.post('/auth/forgot-password', async (req, res, next) => {
  try {
    const email = String(req.body?.email || '').trim().toLowerCase();
    if (!email || !email.includes('@')) {
      throw new AppError('VALIDATION_ERROR', 'Valid email is required', [], { email: 'Must be a valid email' }, 400);
    }

    const [user] = await db.select().from(tenantUsers).where(eq(tenantUsers.email, email)).limit(1);
    if (user) {
      const rawToken = crypto.randomBytes(32).toString('base64url');
      await db.insert(passwordResetTokens).values({
        id: crypto.randomUUID(),
        tenantId: user.tenantId,
        userId: user.id,
        tokenHash: sha256(rawToken),
        expiresAt: new Date(Date.now() + 30 * 60_000),
      });
      await writeAuditLog({
        tenantId: user.tenantId,
        actorEmail: user.email,
        actorRole: user.role,
        action: 'PASSWORD_RESET_REQUESTED',
        target: user.email,
        severity: 'SECURITY',
        req,
      });
    }

    res.json(
      ok(
        { dispatched: true },
        'If an account exists for that email address, password reset instructions have been issued.',
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/auth/reset-password
authRouter.post('/auth/reset-password', async (req, res, next) => {
  try {
    const token = String(req.body?.token || '').trim();
    const newPassword = String(req.body?.newPassword || '');
    if (!token || newPassword.length < 8) {
      throw new AppError(
        'VALIDATION_ERROR',
        'Reset token and newPassword (minimum 8 characters) are required',
        [],
        { newPassword: 'Must be at least 8 characters' },
        400,
      );
    }

    const [resetRow] = await db
      .select()
      .from(passwordResetTokens)
      .where(eq(passwordResetTokens.tokenHash, sha256(token)))
      .limit(1);

    if (!resetRow || resetRow.usedAt || resetRow.expiresAt.getTime() < Date.now()) {
      throw new AppError('TOKEN_EXPIRED', 'Password reset token is invalid or expired', [], undefined, 401);
    }

    const passwordHash = await bcrypt.hash(newPassword, 10);
    await db.transaction(async (tx) => {
      await tx
        .update(tenantUsers)
        .set({
          passwordHash,
          tokenVersion: sql`${tenantUsers.tokenVersion} + 1`,
        })
        .where(eq(tenantUsers.id, resetRow.userId));

      await tx
        .update(passwordResetTokens)
        .set({ usedAt: new Date() })
        .where(eq(passwordResetTokens.id, resetRow.id));

      await tx
        .update(refreshTokens)
        .set({ revoked: true })
        .where(eq(refreshTokens.userId, resetRow.userId));
    });

    res.json(ok({ reset: true }, 'Password reset successfully; please sign in with your new password'));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/auth/me
authRouter.get('/auth/me', requireAuth, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const workspaces = auth.superAdmin
      ? await db.select().from(tenants)
      : [auth.tenant];

    res.json(
      ok({
        user: {
          id: auth.userId,
          tenantId: auth.tenantId,
          email: auth.email,
          fullName: auth.fullName,
          role: auth.role,
          roles: [auth.role],
          superAdmin: auth.superAdmin,
          status: 'ACTIVE',
          warehouseScope: auth.warehouseScope,
          impersonatedBy: auth.impersonatedBy,
          permissions: auth.permissions,
        },
        tenant: auth.tenant,
        permissions: auth.permissions,
        enabledModules: auth.enabledModules,
        workspaces: workspaces.map((w) => ({
          id: w.id,
          code: w.code,
          name: w.name,
          portalName: w.portalName,
          accentColor: w.accentColor,
          plan: w.plan,
          region: w.region,
          status: w.status,
        })),
      }),
    );
  } catch (err) {
    next(err);
  }
});

// PATCH /api/v1/users/me/profile
authRouter.patch('/users/me/profile', requireAuth, requireActiveTenant, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const fullName = typeof req.body?.fullName === 'string' ? req.body.fullName.trim() : '';
    const warehouseScope = typeof req.body?.warehouseScope === 'string' ? req.body.warehouseScope.trim() : undefined;

    if (!fullName && warehouseScope === undefined) {
      throw new AppError('VALIDATION_ERROR', 'Provide fullName or warehouseScope to update', [], undefined, 400);
    }

    const updates: Partial<typeof tenantUsers.$inferInsert> = {};
    if (fullName) updates.fullName = fullName;
    if (warehouseScope !== undefined && (auth.superAdmin || auth.role === SystemRoles.CLIENT_TENANT_ADMIN)) {
      updates.warehouseScope = warehouseScope || 'All Warehouses';
    }

    const [updated] = await db
      .update(tenantUsers)
      .set(updates)
      .where(and(eq(tenantUsers.id, auth.userId), eq(tenantUsers.tenantId, auth.tenantId)))
      .returning();

    if (!updated) {
      throw new AppError('RESOURCE_NOT_FOUND', 'User profile not found', [], undefined, 404);
    }

    res.json(ok(formatUserProfile(updated, auth.permissions), 'Profile updated'));
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/users/me/change-password
authRouter.post('/users/me/change-password', requireAuth, requireActiveTenant, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const currentPassword = String(req.body?.currentPassword || '');
    const newPassword = String(req.body?.newPassword || '');

    if (!currentPassword || newPassword.length < 8) {
      throw new AppError(
        'VALIDATION_ERROR',
        'currentPassword and newPassword (minimum 8 chars) are required',
        [],
        { newPassword: 'Minimum 8 characters' },
        400,
      );
    }

    const [user] = await db
      .select()
      .from(tenantUsers)
      .where(and(eq(tenantUsers.id, auth.userId), eq(tenantUsers.tenantId, auth.tenantId)))
      .limit(1);

    if (!user || !(await bcrypt.compare(currentPassword, user.passwordHash))) {
      throw new AppError('INVALID_CREDENTIALS', 'Current password is incorrect', [], undefined, 401);
    }

    const passwordHash = await bcrypt.hash(newPassword, 10);
    await db.transaction(async (tx) => {
      await tx
        .update(tenantUsers)
        .set({
          passwordHash,
          tokenVersion: user.tokenVersion + 1,
        })
        .where(eq(tenantUsers.id, user.id));

      await tx.update(refreshTokens).set({ revoked: true }).where(eq(refreshTokens.userId, user.id));
    });

    await writeAuditLog({
      tenantId: auth.tenantId,
      actorEmail: auth.email,
      actorRole: auth.role,
      action: 'PASSWORD_CHANGED',
      target: auth.email,
      severity: 'SECURITY',
      req,
    });

    res.json(ok({ changed: true, tokenVersion: user.tokenVersion + 1 }, 'Password updated; active sessions revoked'));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/workspaces
authRouter.get('/workspaces', requireAuth, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const list = auth.superAdmin ? await db.select().from(tenants) : [auth.tenant];
    res.json(
      ok(
        list.map((w) => ({
          id: w.id,
          code: w.code,
          name: w.name,
          portalName: w.portalName,
          accentColor: w.accentColor,
          plan: w.plan,
          region: w.region,
          status: w.status,
          enabledModules: w.enabledModules,
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/notifications
authRouter.get('/notifications', requireAuth, requireActiveTenant, async (req, res, next) => {
  try {
    const rows = await db
      .select()
      .from(notifications)
      .where(eq(notifications.tenantId, req.auth!.tenantId))
      .orderBy(desc(notifications.createdAt))
      .limit(50);

    res.json(
      ok(
        rows.map((r) => ({
          id: r.id,
          title: r.title,
          message: r.message,
          category: r.type,
          refId: r.entityId ?? undefined,
          entityType: r.entityType,
          status: r.status,
          createdAt: r.createdAt,
        })),
      ),
    );
  } catch (err) {
    next(err);
  }
});

// POST /api/v1/notifications/:id/approve
authRouter.post('/notifications/:id/approve', requireAuth, requireActiveTenant, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const [note] = await db
      .select()
      .from(notifications)
      .where(and(eq(notifications.id, req.params.id), eq(notifications.tenantId, auth.tenantId)))
      .limit(1);

    if (!note) {
      throw new AppError('RESOURCE_NOT_FOUND', 'Notification not found', [], undefined, 404);
    }

    await db.transaction(async (tx) => {
      await tx.update(notifications).set({ status: 'APPROVED' }).where(eq(notifications.id, note.id));
      if (note.entityType === 'PURCHASE_ORDER' && note.entityId) {
        await tx
          .update(purchaseOrders)
          .set({ status: 'APPROVED' })
          .where(
            and(
              eq(purchaseOrders.id, note.entityId),
              eq(purchaseOrders.tenantId, auth.tenantId),
              eq(purchaseOrders.status, 'DRAFT'),
            ),
          );
      }
    });

    await eventBus.publish({
      tenantId: auth.tenantId,
      topic: KafkaTopics.PROCUREMENT_PO,
      partitionKey: note.entityId ?? note.id,
      eventType: 'notification.approved',
      sourceModule: 'PROCUREMENT',
      actor: auth.email,
      summary: `Approved notification "${note.title}"`,
      payload: { notificationId: note.id, entityType: note.entityType, entityId: note.entityId },
    });

    res.json(ok({ id: note.id, status: 'APPROVED', refId: note.entityId }, 'Approval recorded'));
  } catch (err) {
    next(err);
  }
});

// GET /api/v1/search?q=... (Global Cmd+K search across 7 modules, tenant + warehouseScope filtered)
authRouter.get('/search', requireAuth, requireActiveTenant, async (req, res, next) => {
  try {
    const auth = req.auth!;
    const q = String(req.query['q'] || '').trim();
    if (!q) {
      res.json(
        ok({
          query: '',
          orders: [],
          inventory: [],
          warehouses: [],
          shipments: [],
          purchaseOrders: [],
          suppliers: [],
          customers: [],
        }),
      );
      return;
    }

    const pattern = `%${q}%`;
    const scopedWhIds = await resolveScopedWarehouseIds(auth);

    const [ordRows, invRows, whRows, shipRows, poRows, supRows, custRows] = await Promise.all([
      db
        .select()
        .from(salesOrders)
        .where(
          and(
            eq(salesOrders.tenantId, auth.tenantId),
            or(ilike(salesOrders.orderNumber, pattern), ilike(salesOrders.customer, pattern), ilike(salesOrders.awb, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(inventoryBalances)
        .where(
          and(
            eq(inventoryBalances.tenantId, auth.tenantId),
            or(ilike(inventoryBalances.sku, pattern), ilike(inventoryBalances.name, pattern), ilike(inventoryBalances.binLocation, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(warehouses)
        .where(
          and(
            eq(warehouses.tenantId, auth.tenantId),
            or(ilike(warehouses.code, pattern), ilike(warehouses.name, pattern), ilike(warehouses.region, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(shipments)
        .where(
          and(
            eq(shipments.tenantId, auth.tenantId),
            or(ilike(shipments.awb, pattern), ilike(shipments.orderNumber, pattern), ilike(shipments.carrier, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(purchaseOrders)
        .where(
          and(
            eq(purchaseOrders.tenantId, auth.tenantId),
            or(ilike(purchaseOrders.poNumber, pattern), ilike(purchaseOrders.sku, pattern), ilike(purchaseOrders.supplier, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(suppliers)
        .where(
          and(
            eq(suppliers.tenantId, auth.tenantId),
            or(ilike(suppliers.code, pattern), ilike(suppliers.name, pattern)),
          ),
        )
        .limit(10),
      db
        .select()
        .from(customers)
        .where(
          and(
            eq(customers.tenantId, auth.tenantId),
            or(ilike(customers.code, pattern), ilike(customers.name, pattern)),
          ),
        )
        .limit(10),
    ]);

    const filterWh = <T extends { warehouseId: string }>(rows: T[]) =>
      scopedWhIds ? rows.filter((r) => scopedWhIds.includes(r.warehouseId)) : rows;

    res.json(
      ok({
        query: q,
        orders: filterWh(ordRows),
        inventory: filterWh(invRows),
        warehouses: scopedWhIds ? whRows.filter((w) => scopedWhIds.includes(w.id)) : whRows,
        shipments: shipRows,
        purchaseOrders: filterWh(poRows),
        suppliers: supRows,
        customers: custRows,
      }),
    );
  } catch (err) {
    next(err);
  }
});
