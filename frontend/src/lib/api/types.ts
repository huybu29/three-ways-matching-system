export type UserRole = 'ADMIN' | 'MATCHER' | 'APPROVER' | 'POSTER' | 'AUDITOR';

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

export interface ProblemDetailError {
  status: number;
  code: string;
  title: string;
  detail: string;
  retryAfterSeconds?: number;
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