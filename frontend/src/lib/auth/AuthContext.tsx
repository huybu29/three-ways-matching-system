'use client';

import {
  createContext,
  ReactNode,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useSyncExternalStore,
} from 'react';
import { useRouter } from 'next/navigation';
import { useQueryClient } from '@tanstack/react-query';
import {
  apiClient,
  clearEtagCache,
  clearStoredSession,
  getStoredToken,
  setStoredSession,
} from '@/lib/api/axiosClient';
import { AuthUser, LoginRequest, UserRole } from '@/lib/api/types';

interface AuthContextValue {
  user: AuthUser | null;
  isLoading: boolean;
  login: (credentials: LoginRequest) => Promise<void>;
  logout: () => void;
  hasAnyRole: (allowedRoles?: UserRole[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);
const TOKEN_STORAGE_KEY = 'tmw_access_token';
const USER_STORAGE_KEY = 'tmw_auth_user';

const ALLOWED_ROLES: readonly UserRole[] = [
  'ADMIN',
  'APPROVER',
  'MATCHER',
  'POSTER',
  'AUDITOR',
];

const authListeners = new Set<() => void>();

function notifyAuthChange(): void {
  authListeners.forEach((listener) => listener());
}

function subscribeAuth(callback: () => void): () => void {
  authListeners.add(callback);
  const onStorage = (event: StorageEvent) => {
    if (
      event.key === null ||
      event.key === TOKEN_STORAGE_KEY ||
      event.key === USER_STORAGE_KEY
    ) {
      callback();
    }
  };
  window.addEventListener('storage', onStorage);
  return () => {
    authListeners.delete(callback);
    window.removeEventListener('storage', onStorage);
  };
}

const emptySubscribe = () => () => {};
const getServerNull = () => null;
const getClientTrue = () => true;
const getServerFalse = () => false;

function getClientToken(): string | null {
  return getStoredToken();
}

function getClientUserRaw(): string | null {
  if (typeof window === 'undefined') return null;
  return window.localStorage.getItem(USER_STORAGE_KEY);
}

function normalizeRoles(rawRoles: unknown): UserRole[] {
  if (!Array.isArray(rawRoles)) return [];
  return rawRoles
    .map((r) => String(r).toUpperCase().replace(/^ROLE_/, ''))
    .filter((r): r is UserRole => ALLOWED_ROLES.includes(r as UserRole));
}

function parseJwtUser(token: string): AuthUser | null {
  try {
    const payloadBase64 = token.split('.')[1];
    if (!payloadBase64) return null;
    const normalized = payloadBase64.replace(/-/g, '+').replace(/_/g, '/');
    const padded = normalized.padEnd(
      normalized.length + ((4 - (normalized.length % 4)) % 4),
      '='
    );
    const json = JSON.parse(atob(padded)) as {
      sub?: string;
      username?: string;
      roles?: unknown;
    };
    return {
      id: json.sub || '',
      username: json.username || 'user',
      roles: normalizeRoles(json.roles),
    };
  } catch {
    return null;
  }
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const token = useSyncExternalStore(subscribeAuth, getClientToken, getServerNull);
  const rawUser = useSyncExternalStore(subscribeAuth, getClientUserRaw, getServerNull);
  const isHydrated = useSyncExternalStore(emptySubscribe, getClientTrue, getServerFalse);

  const user = useMemo<AuthUser | null>(() => {
    if (!token) return null;
    let parsedUser: AuthUser | null = null;
    if (rawUser && rawUser !== 'undefined') {
      try {
        const obj = JSON.parse(rawUser) as Partial<AuthUser>;
        parsedUser = {
          id: obj.id || '',
          username: obj.username || '',
          roles: normalizeRoles(obj.roles),
        };
      } catch {
        parsedUser = null;
      }
    }
    if (!parsedUser || parsedUser.roles.length === 0) {
      parsedUser = parseJwtUser(token);
    }
    return parsedUser;
  }, [token, rawUser]);

  useEffect(() => {
    if (token && !user) {
      clearStoredSession();
      notifyAuthChange();
    }
  }, [token, user]);

  const isLoading = !isHydrated;

  const login = useCallback(
    async (credentials: LoginRequest) => {
      const { data } = await apiClient.post<Record<string, unknown>>(
        '/api/auth/login',
        credentials
      );
      const accessToken = String(data.access_token || data.accessToken || '');
      const rawUserData = (data.user as Record<string, unknown> | undefined) || data;

      const resolvedUser: AuthUser = {
        id: String(rawUserData.id || ''),
        username: String(rawUserData.username || credentials.username),
        roles: normalizeRoles(rawUserData.roles),
      };

      const finalUser =
        resolvedUser.roles.length > 0
          ? resolvedUser
          : parseJwtUser(accessToken) || resolvedUser;

      setStoredSession(accessToken, JSON.stringify(finalUser));
      notifyAuthChange();
      router.push('/tasks');
    },
    [router]
  );

  const logout = useCallback(() => {
    clearStoredSession();
    clearEtagCache();
    // Người đăng nhập sau không được thấy dữ liệu còn lưu tạm của người trước
    queryClient.clear();
    notifyAuthChange();
    router.push('/login');
  }, [router, queryClient]);

  const hasAnyRole = useCallback(
    (allowedRoles?: UserRole[]) => {
      if (!user) return false;
      if (!allowedRoles || allowedRoles.length === 0) return true;
      const userRoles = normalizeRoles(user.roles);
      return allowedRoles.some((role) => userRoles.includes(role));
    },
    [user]
  );

  const value = useMemo(
    () => ({ user, isLoading, login, logout, hasAnyRole }),
    [user, isLoading, login, logout, hasAnyRole]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth phải được sử dụng bên trong AuthProvider');
  }
  return ctx;
}