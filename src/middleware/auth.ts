import crypto from 'node:crypto';
import type { NextFunction, Request, Response } from 'express';
import { and, eq } from 'drizzle-orm';
import jwt from 'jsonwebtoken';
import { db } from '../db/index.js';
import { apiKeys, rbacPolicies, tenantUsers, tenants, warehouses } from '../db/schema.js';
import { adminAuth } from '../lib/firebase-admin.js';
import { cache } from '../services/cache.js';
import { logJson } from '../services/logger.js';
import {
  ALL_MODULES,
  ALL_PERMISSIONS,
  AppError,
  DEFAULT_RBAC_MATRIX,
  SystemRoles,
  type PermissionKey,
  type SystemRole,
  type TenantModuleKey,
  apiError,
} from '../types/api.js';

export interface AuthContext {
  userId: string;
  tenantId: string;
  email: string;
  fullName: string;
  role: SystemRole;
  superAdmin: boolean;
  warehouseScope: string; // "All Warehouses" or specific warehouse id/name
  impersonatedBy: string | null;
  tenant: typeof tenants.$inferSelect;
  permissions: string[];
  enabledModules: string[];
}

declare global {
  namespace Express {
    interface Request {
      auth?: AuthContext;
    }
  }
}

// Ephemeral cryptographically random fallback if JWT_SECRET is not set in environment (never hardcoded)
const EPHEMERAL_FALLBACK_SECRET = crypto.randomBytes(32).toString('hex');

export function getJwtSecret(): string {
  return process.env['JWT_SECRET'] && process.env['JWT_SECRET'].trim().length >= 16
    ? process.env['JWT_SECRET'].trim()
    : EPHEMERAL_FALLBACK_SECRET;
}

export const JWT_ACCESS_MINUTES = Number.parseInt(process.env['JWT_ACCESS_MINUTES'] || '15', 10) || 15;
export const JWT_REFRESH_DAYS = Number.parseInt(process.env['JWT_REFRESH_DAYS'] || '7', 10) || 7;

export function sha256(value: string): string {
  return crypto.createHash('sha256').update(value, 'utf8').digest('hex');
}

export function signAccessToken(payload: {
  sub: string;
  tenantId: string;
  email: string;
  fullName?: string;
  role: string;
  superAdmin?: boolean;
  warehouseScope?: string | null;
  tokenVersion: number;
  impersonatedBy?: string | null;
  expiresInMinutes?: number;
}): string {
  return jwt.sign(
    {
      sub: payload.sub,
      tenantId: payload.tenantId,
      email: payload.email,
      fullName: payload.fullName ?? payload.email,
      role: payload.role,
      superAdmin: payload.superAdmin ?? payload.role === SystemRoles.PLATFORM_SUPER_ADMIN,
      warehouseScope: payload.warehouseScope || 'All Warehouses',
      tokenVersion: payload.tokenVersion,
      impersonatedBy: payload.impersonatedBy ?? null,
      jti: crypto.randomUUID(),
    },
    getJwtSecret(),
    { expiresIn: `${payload.expiresInMinutes ?? JWT_ACCESS_MINUTES}m` },
  );
}

export async function resolveEffectivePermissions(tenantId: string, role: string): Promise<string[]> {
  if (role === SystemRoles.PLATFORM_SUPER_ADMIN) {
    return [...ALL_PERMISSIONS];
  }
  const cached = cache.getRbacPermissions(tenantId, role);
  if (cached) return cached;

  const rows = await db
    .select()
    .from(rbacPolicies)
    .where(and(eq(rbacPolicies.tenantId, tenantId), eq(rbacPolicies.role, role)))
    .limit(1);
  const perms = rows.length > 0 ? rows[0].permissions : [...(DEFAULT_RBAC_MATRIX[role as SystemRole] ?? [])];
  cache.setRbacPermissions(tenantId, role, perms);
  return perms;
}

/**
 * Warehouse Scope Enforcement:
 * "All Warehouses" (or empty/null) -> unrestricted.
 * Otherwise, matches either warehouseId, warehouse code, or warehouse name.
 */
export function hasGlobalWarehouseScope(scope: string | null | undefined): boolean {
  return !scope || scope.trim() === '' || scope.trim().toLowerCase() === 'all warehouses';
}

export async function assertWarehouseScope(auth: AuthContext, targetWarehouseIdOrName: string): Promise<void> {
  if (auth.superAdmin || hasGlobalWarehouseScope(auth.warehouseScope)) return;
  const scope = auth.warehouseScope.trim().toLowerCase();
  const target = targetWarehouseIdOrName.trim().toLowerCase();
  if (target === scope) return;

  // Resolve warehouse id <-> name/code mapping inside the tenant
  const tenantWhs = await db
    .select({ id: warehouses.id, code: warehouses.code, name: warehouses.name })
    .from(warehouses)
    .where(eq(warehouses.tenantId, auth.tenantId));

  const matched = tenantWhs.find(
    (w) =>
      w.id.toLowerCase() === scope ||
      w.code.toLowerCase() === scope ||
      w.name.toLowerCase() === scope,
  );
  if (
    matched &&
    (matched.id.toLowerCase() === target ||
      matched.code.toLowerCase() === target ||
      matched.name.toLowerCase() === target)
  ) {
    return;
  }

  throw new AppError(
    'WAREHOUSE_SCOPE_VIOLATION',
    `Access restricted to warehouse scope '${auth.warehouseScope}'; cannot operate on '${targetWarehouseIdOrName}'`,
    403,
  );
}

export async function resolveScopedWarehouseIds(auth: AuthContext): Promise<string[] | null> {
  if (auth.superAdmin || hasGlobalWarehouseScope(auth.warehouseScope)) return null;
  const scope = auth.warehouseScope.trim().toLowerCase();
  const tenantWhs = await db
    .select({ id: warehouses.id, code: warehouses.code, name: warehouses.name })
    .from(warehouses)
    .where(eq(warehouses.tenantId, auth.tenantId));

  const matches = tenantWhs.filter(
    (w) =>
      w.id.toLowerCase() === scope ||
      w.code.toLowerCase() === scope ||
      w.name.toLowerCase() === scope,
  );
  return matches.length > 0 ? matches.map((m) => m.id) : [auth.warehouseScope];
}

async function resolveAuthContextFromApiKey(rawKey: string): Promise<AuthContext> {
  const keyHash = sha256(rawKey);
  const [keyRow] = await db
    .select()
    .from(apiKeys)
    .where(and(eq(apiKeys.keyHash, keyHash), eq(apiKeys.revoked, false)))
    .limit(1);

  if (!keyRow) {
    throw new AppError('INVALID_API_KEY', 'API key is invalid or revoked', 401);
  }

  const [tenantRow] = await db.select().from(tenants).where(eq(tenants.id, keyRow.tenantId)).limit(1);
  if (!tenantRow) {
    throw new AppError('INVALID_API_KEY', 'API key tenant not found', 401);
  }

  void db.update(apiKeys).set({ lastUsedAt: new Date() }).where(eq(apiKeys.id, keyRow.id));

  const perms =
    keyRow.scopes.includes('*') || keyRow.scopes.includes('ALL')
      ? [...ALL_PERMISSIONS]
      : keyRow.scopes.filter((s) => (ALL_PERMISSIONS as readonly string[]).includes(s));

  return {
    userId: `apikey:${keyRow.id}`,
    tenantId: keyRow.tenantId,
    email: `${keyRow.keyPrefix}@api-key.nexus`,
    fullName: `API Key (${keyRow.name})`,
    role: SystemRoles.CLIENT_TENANT_ADMIN,
    superAdmin: false,
    warehouseScope: 'All Warehouses',
    impersonatedBy: null,
    tenant: tenantRow,
    permissions: perms.length > 0 ? perms : [...ALL_PERMISSIONS],
    enabledModules: tenantRow.enabledModules,
  };
}

async function resolveAuthContextFromToken(token: string): Promise<AuthContext> {
  if (cache.isTokenBlacklisted(sha256(token))) {
    throw new AppError('TOKEN_REVOKED', 'Access token has been revoked', 401);
  }

  // 1. Try local Nexus JWT first
  try {
    const decoded = jwt.verify(token, getJwtSecret()) as jwt.JwtPayload;
    const userId = String(decoded.sub || '');
    const tenantId = String(decoded.tenantId || '');
    const tokenRole = String(decoded.role || '');
    const impersonatedBy = decoded.impersonatedBy ? String(decoded.impersonatedBy) : null;
    const tokenVersion = Number(decoded.tokenVersion ?? 1);

    const [tenantRow] = await db.select().from(tenants).where(eq(tenants.id, tenantId)).limit(1);
    if (!tenantRow) {
      throw new AppError('TOKEN_REVOKED', 'Tenant context not found', 401);
    }

    if (impersonatedBy) {
      const permissions = await resolveEffectivePermissions(tenantId, SystemRoles.CLIENT_TENANT_ADMIN);
      return {
        userId,
        tenantId,
        email: String(decoded.email || impersonatedBy),
        fullName: `Impersonated (${impersonatedBy})`,
        role: SystemRoles.CLIENT_TENANT_ADMIN,
        superAdmin: false,
        warehouseScope: 'All Warehouses',
        impersonatedBy,
        tenant: tenantRow,
        permissions,
        enabledModules: tenantRow.enabledModules,
      };
    }

    const [userRow] = await db.select().from(tenantUsers).where(eq(tenantUsers.id, userId)).limit(1);
    if (!userRow) {
      throw new AppError('TOKEN_REVOKED', 'User account not found', 401);
    }
    if (userRow.status === 'SUSPENDED') {
      throw new AppError('TOKEN_REVOKED', 'User account is suspended', 401);
    }
    if (userRow.tokenVersion !== tokenVersion) {
      throw new AppError('TOKEN_REVOKED', 'Session was revoked; please sign in again', 401);
    }

    const role = (tokenRole || userRow.role) as SystemRole;
    const superAdmin = role === SystemRoles.PLATFORM_SUPER_ADMIN;
    const permissions = await resolveEffectivePermissions(tenantId, role);

    return {
      userId: userRow.id,
      tenantId: userRow.tenantId,
      email: userRow.email,
      fullName: userRow.fullName,
      role,
      superAdmin,
      warehouseScope: userRow.warehouseScope || 'All Warehouses',
      impersonatedBy: null,
      tenant: tenantRow,
      permissions,
      enabledModules: superAdmin ? [...ALL_MODULES] : tenantRow.enabledModules,
    };
  } catch (jwtErr) {
    if (jwtErr instanceof AppError) {
      throw jwtErr;
    }
    if (jwtErr instanceof jwt.TokenExpiredError) {
      throw new AppError('TOKEN_EXPIRED', 'Access token has expired', 401);
    }
  }

  // 2. Fallback: verify Firebase Auth ID token cryptographically
  try {
    const firebaseDecoded = await adminAuth.verifyIdToken(token);
    const email = (firebaseDecoded.email || '').toLowerCase();
    const uid = firebaseDecoded.uid;

    let [userRow] = await db.select().from(tenantUsers).where(eq(tenantUsers.firebaseUid, uid)).limit(1);

    if (!userRow && email) {
      [userRow] = await db.select().from(tenantUsers).where(eq(tenantUsers.email, email)).limit(1);
      if (userRow) {
        await db.update(tenantUsers).set({ firebaseUid: uid }).where(eq(tenantUsers.id, userRow.id));
      }
    }

    if (!userRow) {
      const [defaultTenant] = await db.select().from(tenants).where(eq(tenants.status, 'ACTIVE')).limit(1);
      if (!defaultTenant) {
        throw new AppError('TENANT_SUSPENDED', 'No active tenant available', 403);
      }
      const newId = crypto.randomUUID();
      [userRow] = await db
        .insert(tenantUsers)
        .values({
          id: newId,
          tenantId: defaultTenant.id,
          firebaseUid: uid,
          fullName: firebaseDecoded.name || email.split('@')[0] || 'Nexus User',
          email: email || `${uid}@nexus-scm.io`,
          passwordHash: '!firebase-managed',
          role: SystemRoles.CLIENT_TENANT_ADMIN,
          warehouseScope: 'All Warehouses',
          status: 'ACTIVE',
        })
        .onConflictDoUpdate({
          target: tenantUsers.firebaseUid,
          set: { lastActive: new Date() },
        })
        .returning();
    }

    const [tenantRow] = await db.select().from(tenants).where(eq(tenants.id, userRow.tenantId)).limit(1);
    if (!tenantRow) {
      throw new AppError('TOKEN_REVOKED', 'Tenant not found', 401);
    }

    const role = userRow.role as SystemRole;
    const superAdmin = role === SystemRoles.PLATFORM_SUPER_ADMIN;
    const permissions = await resolveEffectivePermissions(userRow.tenantId, role);

    return {
      userId: userRow.id,
      tenantId: userRow.tenantId,
      email: userRow.email,
      fullName: userRow.fullName,
      role,
      superAdmin,
      warehouseScope: userRow.warehouseScope || 'All Warehouses',
      impersonatedBy: null,
      tenant: tenantRow,
      permissions,
      enabledModules: superAdmin ? [...ALL_MODULES] : tenantRow.enabledModules,
    };
  } catch (fbErr) {
    if (fbErr instanceof AppError) throw fbErr;
    throw new AppError('TOKEN_EXPIRED', 'Access token is invalid or expired', 401);
  }
}

export async function requireAuth(req: Request, res: Response, next: NextFunction): Promise<void> {
  try {
    const apiKeyHeader = req.headers['x-api-key'];
    if (typeof apiKeyHeader === 'string' && apiKeyHeader.trim().length > 0) {
      req.auth = await resolveAuthContextFromApiKey(apiKeyHeader.trim());
      next();
      return;
    }

    const authHeader = req.headers.authorization;
    let token = '';
    if (authHeader && authHeader.startsWith('Bearer ')) {
      token = authHeader.slice('Bearer '.length).trim();
    } else if (typeof req.query['token'] === 'string' && req.path.includes('/events/stream')) {
      token = req.query['token'].trim();
    }

    if (!token) {
      res
        .status(401)
        .json(apiError('TOKEN_MISSING', 'Missing Authorization Bearer token or X-API-Key header', [], undefined, req.requestId));
      return;
    }

    req.auth = await resolveAuthContextFromToken(token);
    next();
  } catch (err) {
    if (err instanceof AppError) {
      res.status(err.status).json(apiError(err.code, err.message, err.details, err.fieldErrors, req.requestId));
      return;
    }
    res.status(401).json(apiError('TOKEN_EXPIRED', 'Authentication failed', [], undefined, req.requestId));
  }
}

/**
 * Rule 1: Reject any /api/v1/platform/* request unless role === "Platform Super Admin"
 */
export function requirePlatformSuperAdmin(req: Request, res: Response, next: NextFunction): void {
  if (!req.auth) {
    res.status(401).json(apiError('TOKEN_MISSING', 'Authentication required', [], undefined, req.requestId));
    return;
  }
  if (!req.auth.superAdmin || req.auth.impersonatedBy) {
    res
      .status(403)
      .json(apiError('PERMISSION_DENIED', 'Platform Super Admin access required', [], undefined, req.requestId));
    return;
  }
  next();
}

/**
 * Rule 2: Reject any operational request if tenant.status === "SUSPENDED" (except Platform Super Admin / impersonation)
 */
export function requireActiveTenant(req: Request, res: Response, next: NextFunction): void {
  if (!req.auth) {
    res.status(401).json(apiError('TOKEN_MISSING', 'Authentication required', [], undefined, req.requestId));
    return;
  }
  if (req.auth.superAdmin || req.auth.impersonatedBy) {
    next();
    return;
  }
  if (cache.isTenantSuspended(req.auth.tenantId) || req.auth.tenant.status === 'SUSPENDED') {
    res
      .status(403)
      .json(
        apiError(
          'TENANT_SUSPENDED',
          `Tenant ${req.auth.tenant.code} is currently suspended`,
          [],
          undefined,
          req.requestId,
        ),
      );
    return;
  }
  next();
}

/**
 * Rule 3: Reject module endpoints if module key is missing from tenant.enabledModules
 */
export function requireModule(moduleKey: TenantModuleKey) {
  return (req: Request, res: Response, next: NextFunction): void => {
    if (!req.auth) {
      res.status(401).json(apiError('TOKEN_MISSING', 'Authentication required', [], undefined, req.requestId));
      return;
    }
    if (req.auth.superAdmin) {
      next();
      return;
    }
    if (!req.auth.impersonatedBy && (cache.isTenantSuspended(req.auth.tenantId) || req.auth.tenant.status === 'SUSPENDED')) {
      res
        .status(403)
        .json(
          apiError(
            'TENANT_SUSPENDED',
            `Tenant ${req.auth.tenant.code} is currently suspended`,
            [],
            undefined,
            req.requestId,
          ),
        );
      return;
    }
    if (!req.auth.enabledModules.includes(moduleKey)) {
      res
        .status(403)
        .json(
          apiError(
            'MODULE_NOT_ENTITLED',
            `Module '${moduleKey}' is not entitled on your tenant plan`,
            [],
            undefined,
            req.requestId,
          ),
        );
      return;
    }
    next();
  };
}

/**
 * Enforces any of the 11 RBAC permission keys persisted per tenant
 */
export function requirePermission(...required: PermissionKey[]) {
  return (req: Request, res: Response, next: NextFunction): void => {
    if (!req.auth) {
      res.status(401).json(apiError('TOKEN_MISSING', 'Authentication required', [], undefined, req.requestId));
      return;
    }
    if (req.auth.superAdmin) {
      next();
      return;
    }
    const allowed = required.some((perm) => req.auth!.permissions.includes(perm));
    if (!allowed) {
      res
        .status(403)
        .json(
          apiError(
            'PERMISSION_DENIED',
            `Missing required RBAC permission: ${required.join(' or ')}`,
            [],
            undefined,
            req.requestId,
          ),
        );
      return;
    }
    next();
  };
}

export function errorHandler(err: unknown, req: Request, res: Response, _next: NextFunction): void {
  const traceId = req.requestId;

  if (err instanceof AppError) {
    res.status(err.status).json(apiError(err.code, err.message, err.details, err.fieldErrors, traceId));
    return;
  }

  // Body-parser malformed JSON
  if (err instanceof SyntaxError && 'status' in err && (err as { status?: number }).status === 400) {
    res.status(400).json(apiError('MALFORMED_JSON', 'Request body contains invalid JSON', [], undefined, traceId));
    return;
  }

  // PostgreSQL error code mapping (no raw SQL leaks)
  const pgCode = typeof err === 'object' && err !== null && 'code' in err ? String((err as { code?: unknown }).code) : '';
  if (pgCode === '23505') {
    res.status(409).json(apiError('DUPLICATE_RESOURCE', 'A record with the same unique key already exists', [], undefined, traceId));
    return;
  }
  if (pgCode === '23514') {
    res.status(422).json(apiError('VALIDATION_ERROR', 'Operation violated a data integrity constraint', [], undefined, traceId));
    return;
  }

  logJson('ERROR', 'unhandled_api_error', {
    requestId: traceId,
    method: req.method,
    path: req.originalUrl,
    error: err instanceof Error ? err.message : String(err),
  });
  res.status(500).json(apiError('INTERNAL_ERROR', 'Internal server error', [], undefined, traceId));
}
