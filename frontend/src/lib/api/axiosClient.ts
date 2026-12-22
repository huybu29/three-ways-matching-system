import axios, { AxiosError, AxiosInstance, InternalAxiosRequestConfig } from 'axios';
import {
  ProblemDetailError,
  ProblemFieldError,
  normalizeCapacitySnapshotDetail,
} from './types';

const WRITE_METHODS = new Set(['post', 'put', 'patch', 'delete']);
const STATE_ACTION_SUFFIX = /\/(void|close|approve|reject|post|cancel)$/;
const etagCache = new Map<string, string>();

const TOKEN_STORAGE_KEY = 'tmw_access_token';
const USER_STORAGE_KEY = 'tmw_auth_user';

export function getStoredToken(): string | null {
  if (typeof window === 'undefined') return null;
  return window.localStorage.getItem(TOKEN_STORAGE_KEY);
}

export function setStoredSession(token: string, userJson: string): void {
  if (typeof window === 'undefined') return;
  window.localStorage.setItem(TOKEN_STORAGE_KEY, token);
  window.localStorage.setItem(USER_STORAGE_KEY, userJson);
}

export function clearStoredSession(): void {
  if (typeof window === 'undefined') return;
  window.localStorage.removeItem(TOKEN_STORAGE_KEY);
  window.localStorage.removeItem(USER_STORAGE_KEY);
}

function normalizeResourceKey(url?: string): string {
  if (!url) return '';
  const pathOnly = url.split('?')[0];
  return pathOnly.replace(STATE_ACTION_SUFFIX, '');
}

function requiresIfMatch(method: string, url?: string): boolean {
  if (method === 'put' || method === 'patch' || method === 'delete') {
    return true;
  }
  if (method === 'post' && url) {
    const pathOnly = url.split('?')[0];
    return STATE_ACTION_SUFFIX.test(pathOnly);
  }
  return false;
}

function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    const v = c === 'x' ? r : (r & 0x3) | 0x8;
    return v.toString(16);
  });
}

export function setResourceEtag(resourcePath: string, etag: string): void {
  const key = normalizeResourceKey(resourcePath);
  if (key) {
    etagCache.set(key, etag);
  }
}

export function getResourceEtag(resourcePath: string): string | undefined {
  return etagCache.get(normalizeResourceKey(resourcePath));
}

export function clearEtagCache(): void {
  etagCache.clear();
}

export function createApiClient(baseURL: string): AxiosInstance {
  const client = axios.create({
    baseURL,
    headers: {
      'Content-Type': 'application/json',
    },
  });

  client.interceptors.request.use((config: InternalAxiosRequestConfig) => {
    const token = getStoredToken();
    if (token && !config.headers.has('Authorization')) {
      config.headers.set('Authorization', `Bearer ${token}`);
    }

    const method = (config.method || 'get').toLowerCase();

    if (WRITE_METHODS.has(method) && !config.headers.has('Idempotency-Key')) {
      config.headers.set('Idempotency-Key', generateUuid());
    }

    if (requiresIfMatch(method, config.url) && !config.headers.has('If-Match')) {
      const cachedEtag = etagCache.get(normalizeResourceKey(config.url));
      if (cachedEtag) {
        config.headers.set('If-Match', cachedEtag);
      }
    }

    return config;
  });

  client.interceptors.response.use(
    (response) => {
      const method = (response.config.method || 'get').toLowerCase();
      const etag = response.headers['etag'];
      if (etag && (method === 'get' || method === 'put' || method === 'patch')) {
        const resourceKey = normalizeResourceKey(response.config.url);
        if (resourceKey) {
          etagCache.set(resourceKey, etag);
        }
      }
      return response;
    },
    (error: AxiosError<Record<string, unknown>>) => {
      const status = error.response?.status ?? 0;
      const data = error.response?.data ?? {};

      if (status === 401 && typeof window !== 'undefined') {
        clearStoredSession();
        clearEtagCache();
        if (!window.location.pathname.startsWith('/login')) {
          window.location.href = '/login';
        }
      }

      const retryAfterHeader = error.response?.headers?.['retry-after'];
      const retryAfterSeconds = retryAfterHeader ? Number(retryAfterHeader) : undefined;

      const normalizedError: ProblemDetailError = {
        status,
        code: typeof data.code === 'string' ? data.code : `HTTP_${status}`,
        title: typeof data.title === 'string' ? data.title : 'Lỗi xử lý yêu cầu',
        detail:
          typeof data.detail === 'string'
            ? data.detail
            : error.message || 'Không thể kết nối đến máy chủ.',
        traceId: typeof data.trace_id === 'string' ? data.trace_id : undefined,
        errors: Array.isArray(data.errors) ? (data.errors as ProblemFieldError[]) : undefined,
        capacity: normalizeCapacitySnapshotDetail(data.capacity),
        retryAfterSeconds: Number.isFinite(retryAfterSeconds) ? retryAfterSeconds : undefined,
      };

      return Promise.reject(normalizedError);
    }
  );

  return client;
}

export const apiClient = createApiClient(
  process.env.NEXT_PUBLIC_API_BASE_URL || 'http://localhost:8080'
);