export type UserRole =
  | 'ADMIN'
  | 'MATCHER'
  | 'APPROVER'
  | 'POSTER'
  | 'AUDITOR';

export interface AuthUser {
  id: string;
  username: string;
  roles: UserRole[];
}

export interface LoginRequest {
  username: string;
  password: string;
}

export interface LoginResponse {
  access_token: string;
  token_type: string;
  expires_in: number;
  user: AuthUser;
}

export interface CursorResponse<T> {
  items: T[];
  next_cursor: string | null;
  has_more: boolean;
}

export interface ProblemFieldError {
  field: string;
  message: string;
}

export interface CapacitySnapshotDetail {
  po_line_id: string;
  ordered_qty: string;
  allocated_qty: string;
  reserved_qty: string;
  received_qty: string;
  remaining_qty: string;
  ordered_amount: string;
  allocated_amount: string;
  reserved_amount: string;
  received_amount: string;
  remaining_amount: string;
}

export interface ProblemDetailError {
  status: number;
  code: string;
  title: string;
  detail: string;
  traceId?: string;
  errors?: ProblemFieldError[];
  capacity?: CapacitySnapshotDetail;
  retryAfterSeconds?: number;
}

export function normalizeCapacitySnapshotDetail(raw: unknown): CapacitySnapshotDetail | undefined {
  if (!raw || typeof raw !== 'object') return undefined;
  const c = raw as Record<string, unknown>;
  const pick = (snake: string, camel: string, fallback = '0'): string => {
    const val = c[snake] ?? c[camel];
    return val !== undefined && val !== null ? String(val) : fallback;
  };
  const poLineId = pick('po_line_id', 'poLineId', '');
  if (!poLineId) return undefined;

  return {
    po_line_id: poLineId,
    ordered_qty: pick('ordered_qty', 'orderedQty'),
    allocated_qty: pick('allocated_qty', 'allocatedQty'),
    reserved_qty: pick('reserved_qty', 'reservedQty'),
    received_qty: pick('received_qty', 'receivedQty'),
    remaining_qty: pick('remaining_qty', 'remainingQty'),
    ordered_amount: pick('ordered_amount', 'orderedAmount'),
    allocated_amount: pick('allocated_amount', 'allocatedAmount'),
    reserved_amount: pick('reserved_amount', 'reservedAmount'),
    received_amount: pick('received_amount', 'receivedAmount'),
    remaining_amount: pick('remaining_amount', 'remainingAmount'),
  };
}

export function isProblemDetailError(error: unknown): error is ProblemDetailError {
  return (
    typeof error === 'object' &&
    error !== null &&
    'status' in error &&
    'code' in error &&
    'detail' in error
  );
}

export function normalizeCursorResponse<T>(raw: unknown): CursorResponse<T> {
  const obj = (raw ?? {}) as Record<string, unknown>;
  const meta = (obj.meta ?? {}) as Record<string, unknown>;

  const items = Array.isArray(obj.data)
    ? (obj.data as T[])
    : Array.isArray(obj.items)
      ? (obj.items as T[])
      : Array.isArray(raw)
        ? (raw as T[])
        : [];

  const nextCursor =
    typeof meta.next_cursor === 'string'
      ? meta.next_cursor
      : typeof obj.next_cursor === 'string'
        ? obj.next_cursor
        : typeof obj.nextCursor === 'string'
          ? obj.nextCursor
          : null;

  const hasMore =
    typeof meta.has_next === 'boolean'
      ? meta.has_next
      : typeof obj.has_more === 'boolean'
        ? obj.has_more
        : Boolean(nextCursor);

  return {
    items,
    next_cursor: nextCursor,
    has_more: hasMore,
  };
}

export function unwrapEntity<T>(raw: unknown): T {
  if (
    typeof raw === 'object' &&
    raw !== null &&
    'data' in raw &&
    !Array.isArray((raw as Record<string, unknown>).data) &&
    typeof (raw as Record<string, unknown>).data === 'object' &&
    (raw as Record<string, unknown>).data !== null
  ) {
    return (raw as { data: T }).data;
  }
  return raw as T;
}