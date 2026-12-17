'use client';

import {
  createContext,
  ReactNode,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
} from 'react';
import { useRouter } from 'next/navigation';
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
const USER_STORAGE_KEY = 'tmw_auth_user';

function normalizeRoles(rawRoles: unknown): UserRole[] {
  if (!Array.isArray(rawRoles)) return [];
  return rawRoles
    .map((r) => String(r).toUpperCase().replace(/^ROLE_/, ''))
    .filter((r): r is UserRole =>
      ['ADMIN', 'BUYER', 'ACCOUNTANT', 'APPROVER', 'MATCHER'].includes(r)
    );
}

function parseJwtUser(token: string): AuthUser | null {
  try {
    const payloadBase64 = token.split('.')[1];
    if (!payloadBase64) return null;
    const normalized = payloadBase64.replace(/-/g, '+').replace(/_/g, '/');
    const json = JSON.parse(atob(normalized)) as {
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
  const [user, setUser] = useState<AuthUser | null>(null);
  const [isLoading, setIsLoading] = useState(true);

  useEffect(() => {
    const token = getStoredToken();
    const rawUser =
      typeof window !== 'undefined' ? window.localStorage.getItem(USER_STORAGE_KEY) : null;

    if (token) {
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
      if (parsedUser) {
        setUser(parsedUser);
      } else {
        clearStoredSession();
      }
    }
    setIsLoading(false);
  }, []);

  const login = useCallback(
    async (credentials: LoginRequest) => {
      const { data } = await apiClient.post<Record<string, unknown>>(
        '/api/auth/login',
        credentials
      );
      const token = String(data.access_token || data.accessToken || '');
      const rawUser = (data.user as Record<string, unknown> | undefined) || data;

      const resolvedUser: AuthUser = {
        id: String(rawUser.id || ''),
        username: String(rawUser.username || credentials.username),
        roles: normalizeRoles(rawUser.roles),
      };

      const finalUser =
        resolvedUser.roles.length > 0 ? resolvedUser : parseJwtUser(token) || resolvedUser;

      setStoredSession(token, JSON.stringify(finalUser));
      setUser(finalUser);
      router.push('/suppliers');
    },
    [router]
  );

  const logout = useCallback(() => {
    clearStoredSession();
    clearEtagCache();
    setUser(null);
    router.push('/login');
  }, [router]);

  const hasAnyRole = useCallback(
    (allowedRoles?: UserRole[]) => {
      if (!user) return false;
      if (!allowedRoles || allowedRoles.length === 0) return true;
      const userRoles = normalizeRoles(user.roles);
      if (userRoles.includes('ADMIN')) return true;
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