'use client';

import { ReactNode, useState } from 'react';
import Link from 'next/link';
import { usePathname } from 'next/navigation';
import { Menu, X } from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { UserRole } from '@/lib/api/types';
import { roleNames } from '@/lib/labels';
import { NoticeProvider } from '@/components/ui/Notice';
import { BrandMark } from './BrandMark';

interface NavItem {
  href: string;
  label: string;
  roles?: UserRole[];
}

const NAV_GROUPS: Array<{ title?: string; items: NavItem[] }> = [
  { items: [{ href: '/tasks', label: 'Việc cần làm' }] },
  {
    title: 'Chứng từ',
    items: [
      { href: '/purchase-orders', label: 'Đơn đặt hàng', roles: ['ADMIN', 'MATCHER', 'APPROVER'] },
      { href: '/goods-receipts', label: 'Phiếu nhập kho', roles: ['ADMIN', 'MATCHER'] },
      { href: '/invoices', label: 'Hóa đơn', roles: ['ADMIN', 'MATCHER', 'APPROVER'] },
    ],
  },
  {
    title: 'Xử lý',
    items: [
      { href: '/matching', label: 'Đối chiếu' },
      { href: '/exceptions', label: 'Ngoại lệ', roles: ['ADMIN', 'MATCHER', 'APPROVER', 'AUDITOR'] },
      { href: '/approvals', label: 'Duyệt và ghi sổ', roles: ['ADMIN', 'APPROVER', 'POSTER', 'AUDITOR'] },
    ],
  },
  {
    title: 'Danh mục',
    items: [
      { href: '/suppliers', label: 'Nhà cung cấp' },
      { href: '/policies', label: 'Chính sách dung sai' },
    ],
  },
  {
    title: 'Kiểm soát',
    items: [
      { href: '/reports/vat-input', label: 'Thuế GTGT đầu vào', roles: ['ADMIN', 'AUDITOR', 'POSTER'] },
      { href: '/audit-logs', label: 'Nhật ký kiểm toán', roles: ['ADMIN', 'AUDITOR'] },
    ],
  },
];

export function DashboardShell({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const { user, logout, hasAnyRole } = useAuth();
  const [menuOpenAt, setMenuOpenAt] = useState<string | null>(null);
  const menuOpen = menuOpenAt === pathname;

  const groups = NAV_GROUPS.map((group) => ({
    ...group,
    items: group.items.filter((item) => hasAnyRole(item.roles)),
  })).filter((group) => group.items.length > 0);

  return (
    <div className="min-h-screen lg:grid lg:grid-cols-[13.5rem_minmax(0,1fr)]">
      <a
        href="#noi-dung"
        className="btn btn-primary fixed left-3 top-3 z-50 -translate-y-20 focus:translate-y-0"
      >
        Bỏ qua menu
      </a>

      <div className="no-print border-b border-rule bg-desk lg:sticky lg:top-0 lg:flex lg:h-screen lg:flex-col lg:border-b-0 lg:border-r">
        <header className="flex items-center justify-between gap-3 px-4 py-3 lg:px-5 lg:pb-3 lg:pt-6">
          <Link href="/tasks" className="flex items-center gap-2.5 text-ink no-underline hover:text-ink">
            <BrandMark size={30} />
            <span className="whitespace-nowrap font-bold leading-tight [font-stretch:88%]">Đối chiếu ba chiều</span>
          </Link>
          <button
            type="button"
            className="btn btn-small lg:hidden"
            aria-expanded={menuOpen}
            aria-controls="menu-chinh"
            onClick={() => setMenuOpenAt(menuOpen ? null : pathname)}
          >
            {menuOpen ? <X size={18} aria-hidden /> : <Menu size={18} aria-hidden />}
            Menu
          </button>
        </header>

        <div
          id="menu-chinh"
          className={`${menuOpen ? 'block' : 'hidden'} min-h-0 flex-1 pb-3 lg:flex lg:flex-col lg:pb-0`}
        >
          <nav aria-label="Menu chính" className="min-h-0 flex-1 overflow-y-auto pb-4 lg:pt-2">
            {groups.map((group) => (
              <div key={group.title ?? group.items[0].href} className="mt-4 first:mt-0">
                {group.title && <p className="px-5 pb-1 text-sm text-ink-soft">{group.title}</p>}
                <ul>
                  {group.items.map((item) => {
                    const current = pathname === item.href || pathname.startsWith(`${item.href}/`);
                    return (
                      <li key={item.href}>
                        <Link
                          href={item.href}
                          aria-current={current ? 'page' : undefined}
                          className={`block border-l-3 py-1.5 pl-[17px] pr-3 no-underline -outline-offset-2 ${
                            current
                              ? 'border-pen bg-paper font-semibold text-ink'
                              : 'border-transparent text-ink hover:bg-paper hover:text-ink'
                          }`}
                        >
                          {item.label}
                        </Link>
                      </li>
                    );
                  })}
                </ul>
              </div>
            ))}
          </nav>

          {user && (
            <section aria-label="Tài khoản" className="border-t border-rule px-5 py-4">
              <p className="font-semibold">{user.username}</p>
              <p className="text-sm text-ink-soft">{roleNames(user.roles)}</p>
              <button type="button" onClick={logout} className="btn btn-row mt-1.5">
                Đăng xuất
              </button>
            </section>
          )}
        </div>
      </div>

      <main id="noi-dung" tabIndex={-1} className="min-w-0 px-4 py-6 outline-none sm:px-6 lg:px-9 lg:py-7">
        <div className="mx-auto max-w-[84rem]">
          <NoticeProvider>{children}</NoticeProvider>
        </div>
      </main>
    </div>
  );
}
