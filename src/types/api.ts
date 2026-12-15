export interface ErrorDetail {
  code: string;
  message: string;
  details: string[];
  fieldErrors?: Record<string, string>;
  traceId?: string;
}

export interface ApiResponse<T> {
  success: boolean;
  data: T | null;
  message?: string;
  error: ErrorDetail | null;
  timestamp: string;
}

export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  last: boolean;
}

export function ok<T>(data: T, message?: string): ApiResponse<T> {
  const res: ApiResponse<T> = {
    success: true,
    data,
    error: null,
    timestamp: new Date().toISOString(),
  };
  if (message) {
    res.message = message;
  }
  return res;
}

export function apiError(
  code: string,
  message: string,
  details: string[] = [],
  fieldErrors?: Record<string, string>,
  traceId?: string,
): ApiResponse<null> {
  const errorObj: ErrorDetail = { code, message, details };
  if (fieldErrors && Object.keys(fieldErrors).length > 0) {
    errorObj.fieldErrors = fieldErrors;
  }
  if (traceId) {
    errorObj.traceId = traceId;
  }
  return {
    success: false,
    data: null,
    message,
    error: errorObj,
    timestamp: new Date().toISOString(),
  };
}

export function paginate<T>(
  items: T[],
  pageParam?: unknown,
  sizeParam?: unknown,
  totalOverride?: number,
): PageResponse<T> {
  const page = Math.max(0, Number.parseInt(String(pageParam ?? '0'), 10) || 0);
  const rawSize = Number.parseInt(String(sizeParam ?? '25'), 10) || 25;
  const size = Math.min(Math.max(1, rawSize), 200);
  const totalElements = typeof totalOverride === 'number' ? totalOverride : items.length;
  const totalPages = Math.max(1, Math.ceil(totalElements / size));
  const content = typeof totalOverride === 'number' ? items : items.slice(page * size, page * size + size);

  return {
    content,
    page,
    size,
    totalElements,
    totalPages,
    last: page >= totalPages - 1,
  };
}

/**
 * Sanitizes CSV cell values against spreadsheet formula injection (=, +, -, @, tab, CR).
 */
export function csvCell(value: unknown): string {
  let str = String(value ?? '');
  if (/^[=+\-@\t\r]/.test(str)) {
    str = `'${str}`;
  }
  return `"${str.replace(/"/g, '""')}"`;
}

export class AppError extends Error {
  public readonly code: string;
  public readonly status: number;
  public readonly details: string[];
  public readonly fieldErrors?: Record<string, string>;

  constructor(
    code: string,
    message: string,
    statusOrDetails: number | string[] = 400,
    detailsOrFieldErrors?: string[] | Record<string, string>,
    fieldErrorsOrStatus?: Record<string, string> | number,
  ) {
    super(message);
    this.code = code;
    if (typeof statusOrDetails === 'number') {
      this.status = statusOrDetails;
      this.details = Array.isArray(detailsOrFieldErrors) ? detailsOrFieldErrors : [];
      this.fieldErrors =
        typeof fieldErrorsOrStatus === 'object' ? fieldErrorsOrStatus : undefined;
    } else {
      this.details = statusOrDetails;
      this.fieldErrors =
        detailsOrFieldErrors && !Array.isArray(detailsOrFieldErrors)
          ? detailsOrFieldErrors
          : undefined;
      this.status = typeof fieldErrorsOrStatus === 'number' ? fieldErrorsOrStatus : 400;
    }
  }
}

export const SystemRoles = {
  PLATFORM_SUPER_ADMIN: 'Platform Super Admin',
  CLIENT_TENANT_ADMIN: 'Client Tenant Admin',
  VP_SUPPLY_CHAIN: 'VP Supply Chain',
  WAREHOUSE_MANAGER: 'Warehouse Manager',
  INVENTORY_CONTROLLER: 'Inventory Controller',
  FINANCE_RECONCILIATION: 'Finance & Reconciliation',
} as const;

export type SystemRole = (typeof SystemRoles)[keyof typeof SystemRoles];
export const ALL_SYSTEM_ROLES: SystemRole[] = Object.values(SystemRoles);

export const Permissions = {
  OMS_ORDER_READ: 'OMS.ORDER.READ',
  OMS_ORDER_CREATE: 'OMS.ORDER.CREATE',
  OMS_ORDER_SPLIT: 'OMS.ORDER.SPLIT',
  IMS_INVENTORY_ADJUST: 'IMS.INVENTORY.ADJUST',
  WMS_WAVE_RELEASE: 'WMS.WAVE.RELEASE',
  WMS_RF_EXECUTE: 'WMS.RF.EXECUTE',
  TMS_DISPATCH: 'TMS.DISPATCH',
  BILLING_SETTLEMENT_APPROVE: 'BILLING.SETTLEMENT.APPROVE',
  WORKFLOW_MANAGE: 'WORKFLOW.MANAGE',
  TENANT_USER_MANAGE: 'TENANT.USER.MANAGE',
  TENANT_SETTINGS_MANAGE: 'TENANT.SETTINGS.MANAGE',
} as const;

export type PermissionKey = (typeof Permissions)[keyof typeof Permissions];
export const ALL_PERMISSIONS: PermissionKey[] = Object.values(Permissions);

export const Modules = {
  OMS: 'OMS',
  IMS: 'IMS',
  WMS: 'WMS',
  TMS: 'TMS',
  PROCUREMENT: 'PROCUREMENT',
  PIM: 'PIM',
  RETURNS: 'RETURNS',
  BILLING_3PL: 'BILLING_3PL',
  ANALYTICS: 'ANALYTICS',
  AI_COPILOT: 'AI_COPILOT',
  WORKFLOWS: 'WORKFLOWS',
} as const;

export type TenantModuleKey = (typeof Modules)[keyof typeof Modules];
export const ALL_MODULES: TenantModuleKey[] = Object.values(Modules);

export const DEFAULT_RBAC_MATRIX: Record<SystemRole, PermissionKey[]> = {
  [SystemRoles.PLATFORM_SUPER_ADMIN]: [...ALL_PERMISSIONS],
  [SystemRoles.CLIENT_TENANT_ADMIN]: [...ALL_PERMISSIONS],
  [SystemRoles.VP_SUPPLY_CHAIN]: [
    Permissions.OMS_ORDER_READ,
    Permissions.OMS_ORDER_CREATE,
    Permissions.OMS_ORDER_SPLIT,
    Permissions.IMS_INVENTORY_ADJUST,
    Permissions.WMS_WAVE_RELEASE,
    Permissions.TMS_DISPATCH,
    Permissions.BILLING_SETTLEMENT_APPROVE,
    Permissions.WORKFLOW_MANAGE,
  ],
  [SystemRoles.WAREHOUSE_MANAGER]: [
    Permissions.OMS_ORDER_READ,
    Permissions.WMS_WAVE_RELEASE,
    Permissions.WMS_RF_EXECUTE,
    Permissions.TMS_DISPATCH,
  ],
  [SystemRoles.INVENTORY_CONTROLLER]: [
    Permissions.OMS_ORDER_READ,
    Permissions.IMS_INVENTORY_ADJUST,
  ],
  [SystemRoles.FINANCE_RECONCILIATION]: [
    Permissions.OMS_ORDER_READ,
    Permissions.BILLING_SETTLEMENT_APPROVE,
  ],
};

export const KafkaTopics = {
  OMS_ORDERS: 'nexus.oms.orders.v1',
  OMS_ROUTING: 'nexus.oms.routing.v1',
  IMS_INVENTORY: 'nexus.ims.inventory.v1',
  IMS_TRANSFERS: 'nexus.ims.transfers.v1',
  IMS_LOTS: 'nexus.ims.lots.v1',
  IMS_CHANNEL_SYNC: 'nexus.ims.channel_sync.v1',
  WMS_INBOUND: 'nexus.wms.inbound.v1',
  WMS_WAVES: 'nexus.wms.waves.v1',
  WMS_RF: 'nexus.wms.rf.v1',
  WMS_WAREHOUSE: 'nexus.wms.warehouse.v1',
  TMS_SHIPMENTS: 'nexus.tms.shipments.v1',
  TMS_LOGISTICS: 'nexus.tms.logistics.v1',
  PROCUREMENT_PO: 'nexus.procurement.po.v1',
  PIM_SYNDICATION: 'nexus.pim.syndication.v1',
  RMA_RETURNS: 'nexus.returns.rma.v1',
  RETURNS_RMA: 'nexus.returns.rma.v1',
  BILLING_SETTLEMENTS: 'nexus.billing.settlements.v1',
  BILLING_3PL: 'nexus.billing.3pl.v1',
  BILLING_FINANCE: 'nexus.billing.finance.v1',
  WORKFLOWS_DEPLOYMENTS: 'nexus.workflow.automation.v1',
  WORKFLOW_AUTOMATION: 'nexus.workflow.automation.v1',
  PLATFORM_GOVERNANCE: 'nexus.platform.tenant.v1',
} as const;
