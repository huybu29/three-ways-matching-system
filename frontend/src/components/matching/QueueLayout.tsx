'use client';

import { ReactNode, useRef } from 'react';
import Link from 'next/link';

export interface QueueItem {
  id: string;
  href: string;
  title: string;
  subtitle: string;
  amount: string;
  footer?: ReactNode;
}

/** Danh sách chứng từ bên trái, chi tiết bên phải. Chọn dòng nào thì địa chỉ trang trỏ đúng chứng từ đó. */
export function QueueLayout({
  listLabel,
  filters,
  items,
  selectedId,
  loading,
  empty,
  children,
}: {
  listLabel: string;
  filters: ReactNode;
  items: QueueItem[];
  selectedId: string | null;
  loading: boolean;
  empty: string;
  children: ReactNode;
}) {
  const detail = useRef<HTMLDivElement>(null);
  /** Màn hình hẹp xếp chi tiết xuống dưới danh sách, nên chọn xong thì đưa người dùng tới đó. */
  const revealDetail = () => {
    if (window.matchMedia('(min-width: 80rem)').matches) return;
    window.setTimeout(() => detail.current?.scrollIntoView({ block: 'start' }), 60);
  };

  return (
    <div className="xl:grid xl:grid-cols-[17.5rem_minmax(0,1fr)] xl:gap-7 2xl:grid-cols-[19rem_minmax(0,1fr)] 2xl:gap-8">
      <section aria-label={listLabel} className="mb-8 xl:mb-0">
        <div className="filter-bar mb-3 space-y-2">{filters}</div>
        <ul className="max-h-[22rem] overflow-y-auto border-y border-ink xl:max-h-[calc(100vh-17rem)]">
          {items.length === 0 && <li className="px-1 py-6 text-ink-soft">{loading ? 'Đang tải…' : empty}</li>}
          {items.map((item) => {
            const current = item.id === selectedId;
            return (
              <li key={item.id} className="border-b border-rule last:border-b-0">
                <Link
                  href={item.href}
                  scroll={false}
                  onClick={revealDetail}
                  aria-current={current ? 'true' : undefined}
                  className={`block border-l-3 px-3 py-2 text-ink no-underline -outline-offset-3 hover:text-ink ${
                    current ? 'border-pen bg-pen-wash' : 'border-transparent hover:bg-desk'
                  }`}
                >
                  <span className="flex items-baseline justify-between gap-3">
                    <span className="font-semibold">{item.title}</span>
                    <span className="text-sm tabular-nums">{item.amount}</span>
                  </span>
                  <span className="block truncate text-sm text-ink-soft">{item.subtitle}</span>
                  {item.footer && <span className="block text-sm">{item.footer}</span>}
                </Link>
              </li>
            );
          })}
        </ul>
      </section>
      <div ref={detail} className="min-w-0 scroll-mt-4">
        {children}
      </div>
    </div>
  );
}
