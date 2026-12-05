'use client';

import { ReactNode, useEffect } from 'react';
import { useRouter } from 'next/navigation';
import { ShieldAlert } from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { UserRole } from '@/lib/api/types';

interface RoleGuardProps {
  allowedRoles?: UserRole[];
  children: ReactNode;
}

export function RoleGuard({ allowedRoles, children }: RoleGuardProps) {
  const router = useRouter();
  const { user, isLoading, hasAnyRole } = useAuth();

  useEffect(() => {
    if (!isLoading && !user) {
      router.replace('/login');
    }
  }, [isLoading, user, router]);

  if (isLoading || !user) {
    return (
      <div className="flex min-h-[60vh] items-center justify-center text-slate-400">
        Đang kiểm tra quyền truy cập...
      </div>
    );
  }

  if (!hasAnyRole(allowedRoles)) {
    return (
      <div className="mx-auto mt-12 max-w-lg rounded-xl border border-rose-500/30 bg-rose-950/20 p-6 text-slate-200">
        <div className="flex items-center gap-3 text-rose-400">
          <ShieldAlert className="h-6 w-6 shrink-0" />
          <h2 className="text-lg font-semibold">Không có quyền truy cập (403)</h2>
        </div>
        <p className="mt-2 text-sm text-slate-300">
          Tài khoản <span className="font-mono text-white">{user.username}</span> (vai trò:{' '}
          {user.roles.join(', ')}) không được phép truy cập chức năng này.
        </p>
      </div>
    );
  }

  return <>{children}</>;
}