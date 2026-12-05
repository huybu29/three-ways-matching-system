export type UserRole = 'ADMIN' | 'BUYER' | 'ACCOUNTANT' | 'APPROVER' | 'MATCHER';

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