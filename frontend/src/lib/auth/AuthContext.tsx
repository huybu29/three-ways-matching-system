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
import { AuthUser, LoginRequest, LoginResponse, UserRole } from '@/lib/api/types';

interface AuthContextValue {
  user: AuthUser | null;
  isLoading: boolean;
  login: (credentials: LoginRequest) => Promise<void>;
  logout: () => void;
  hasAnyRole: (allowedRoles?: UserRole[]) => boolean;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);
const USER_STORAGE_KEY = 'tmw_auth_user';

export function AuthProvider({ children }: { children: ReactNode }) {
  const router = useRouter();
  const [user, setUser] = useState<AuthUser | null>(null);
  const [isLoading, setIsLoading] = useState(true);

  useEffect(() => {
    const token = getStoredToken();
    const rawUser =
      typeof window !== 'undefined' ? window.localStorage.getItem(USER_STORAGE_KEY) : null;

    if (token && rawUser) {
      try {
        setUser(JSON.parse(rawUser) as AuthUser);
      } catch {
        clearStoredSession();
      }
    }
    setIsLoading(false);
  }, []);

  const login = useCallback(
    async (credentials: LoginRequest) => {
      const { data } = await apiClient.post<LoginResponse>('/api/auth/login', credentials);
      setStoredSession(data.access_token, JSON.stringify(data.user));
      setUser(data.user);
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
      if (user.roles.includes('ADMIN')) return true;
      return allowedRoles.some((role) => user.roles.includes(role));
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