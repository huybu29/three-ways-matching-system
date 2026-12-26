'use client';

import { ReactNode, useEffect } from 'react';
import { useRouter } from 'next/navigation';
import { useAuth } from '@/lib/auth/AuthContext';
import { UserRole } from '@/lib/api/types';
import { roleNames } from '@/lib/labels';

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
    return <p className="p-10 text-ink-soft">Đang tải…</p>;
  }

  if (!hasAnyRole(allowedRoles)) {
    return (
      <div className="note note-warn max-w-xl">
        <h1 className="text-xl">Tài khoản này không mở được trang</h1>
        <p className="mt-2">
          {user.username} đang có vai trò: {roleNames(user.roles)}. Liên hệ quản trị hệ thống nếu bạn cần thêm quyền.
        </p>
      </div>
    );
  }

  return <>{children}</>;
}
