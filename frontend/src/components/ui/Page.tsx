'use client';

import { ReactNode, useEffect } from 'react';

export function PageHeader({
  title,
  description,
  actions,
}: {
  title: string;
  description?: ReactNode;
  actions?: ReactNode;
}) {
  useEffect(() => {
    document.title = `${title} | Đối chiếu ba chiều`;
  }, [title]);

  return (
    <header className="mb-5 flex min-h-[2.375rem] flex-wrap items-start justify-between gap-x-6 gap-y-3">
      <div>
        <h1>{title}</h1>
        {description && <p className="mt-1.5 max-w-[70ch] text-ink-soft">{description}</p>}
      </div>
      {actions && <div className="no-print flex flex-wrap gap-3">{actions}</div>}
    </header>
  );
}

export function FilterBar({ children }: { children: ReactNode }) {
  return <div className="filter-bar no-print mb-4 flex flex-wrap items-end gap-3">{children}</div>;
}

/** Dòng trạng thái của bảng khi đang tải hoặc chưa có dữ liệu. */
export function EmptyRow({
  columns,
  loading,
  failed,
  children,
}: {
  columns: number;
  loading?: boolean;
  failed?: boolean;
  children: ReactNode;
}) {
  return (
    <tr>
      <td colSpan={columns} className="!py-8 text-ink-soft">
        {loading ? 'Đang tải…' : failed ? 'Chưa tải được dữ liệu.' : children}
      </td>
    </tr>
  );
}

export function LoadMore({
  hasMore,
  loading,
  onLoad,
  label,
}: {
  hasMore: boolean;
  loading: boolean;
  onLoad: () => void;
  label: string;
}) {
  if (!hasMore) return null;
  return (
    <div className="no-print mt-4">
      <button type="button" className="btn" disabled={loading} onClick={onLoad}>
        {loading ? 'Đang tải…' : label}
      </button>
    </div>
  );
}
