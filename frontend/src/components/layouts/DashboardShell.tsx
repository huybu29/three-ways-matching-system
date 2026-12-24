'use client';

import Link from 'next/link';
import { usePathname } from 'next/navigation';
import {
  AlertTriangle,
  Building2,
  CheckCircle2,
  FileCheck2,
  FileSpreadsheet,
  GitCompareArrows,
  LogOut,
  PackageCheck,
  Scale,
  UserCheck,
} from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { UserRole } from '@/lib/api/types';

interface NavItem {
  href: string;
  label: string;
  icon: typeof Building2;
  roles?: UserRole[];
  badge?: string;
}

const NAV_ITEMS: NavItem[] = [
  { href: '/suppliers', label: 'Nhà cung cấp', icon: Building2 },
  { href: '/policies', label: 'Chính sách dung sai', icon: Scale },
  {
    href: '/purchase-orders',
    label: 'Đơn đặt hàng (PO)',
    icon: FileSpreadsheet,
    roles: ['ADMIN',  'MATCHER', 'APPROVER'],
  },
  {
    href: '/goods-receipts',
    label: 'Phiếu nhập kho (GRN)',
    icon: PackageCheck,
    roles: ['ADMIN',  'MATCHER'],
  },
  {
    href: '/invoices',
    label: 'Hóa đơn GTGT',
    icon: FileCheck2,
    roles: ['ADMIN',  'MATCHER', 'APPROVER'],
  },
  {
    href: '/matching',
    label: 'Matching Workspace',
    icon: GitCompareArrows,
    roles: ['ADMIN', 'MATCHER', 'APPROVER', 'POSTER', 'AUDITOR'],
  },
  {
    href: '/approvals',
    label: 'Phê duyệt & Hạch toán',
    icon: CheckCircle2,
    roles: ['ADMIN', 'APPROVER', 'POSTER', 'AUDITOR','MATCHER'],
  },
  {
    href: '/exceptions',
    label: 'Hàng đợi ngoại lệ',
    icon: AlertTriangle,
    roles: ['ADMIN', 'MATCHER', 'APPROVER', 'AUDITOR'],
  },
];

export function DashboardShell({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const { user, logout, hasAnyRole } = useAuth();

  return (
    <div className="flex min-h-screen bg-slate-950 text-slate-100">
      <aside className="flex w-64 shrink-0 flex-col border-r border-slate-800 bg-slate-900/60">
        <div className="border-b border-slate-800 px-5 py-4">
          <div className="text-xs font-semibold uppercase tracking-wider text-indigo-400">
            Three-Way Matching
          </div>
          <div className="mt-0.5 text-sm font-semibold text-white">
            Đối chiếu chứng từ 3 chiều
          </div>
        </div>

        <nav className="flex-1 space-y-1 p-3">
          {NAV_ITEMS.filter((item) => hasAnyRole(item.roles)).map((item) => {
            const Icon = item.icon;
            const active = pathname === item.href || pathname.startsWith(`${item.href}/`);
            return (
              <Link
                key={item.href}
                href={item.href}
                className={`flex items-center justify-between rounded-lg px-3 py-2.5 text-sm font-medium transition ${
                  active
                    ? 'bg-indigo-600/20 text-indigo-300 ring-1 ring-inset ring-indigo-500/40'
                    : 'text-slate-400 hover:bg-slate-800/70 hover:text-slate-100'
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <Icon className="h-4 w-4" />
                  {item.label}
                </span>
                {item.badge && (
                  <span className="rounded bg-slate-800 px-1.5 py-0.5 text-[10px] font-semibold text-slate-400">
                    {item.badge}
                  </span>
                )}
              </Link>
            );
          })}
        </nav>

        {user && (
          <div className="border-t border-slate-800 p-4">
            <div className="flex items-center gap-2.5">
              <div className="flex h-8 w-8 items-center justify-center rounded-full bg-indigo-500/20 text-indigo-300">
                <UserCheck className="h-4 w-4" />
              </div>
              <div className="min-w-0 flex-1">
                <div className="truncate text-sm font-medium text-white">{user.username}</div>
                <div className="truncate text-xs text-slate-400">{user.roles.join(', ')}</div>
              </div>
            </div>
            <button
              type="button"
              onClick={logout}
              className="mt-3 flex w-full items-center justify-center gap-2 rounded-lg border border-slate-700 bg-slate-800/70 px-3 py-1.5 text-xs font-medium text-slate-300 transition hover:bg-slate-800 hover:text-white"
            >
              <LogOut className="h-3.5 w-3.5" />
              Đăng xuất
            </button>
          </div>
        )}
      </aside>

      <main className="flex-1 overflow-x-auto p-6 lg:p-8">{children}</main>
    </div>
  );
}