'use client';

import { ReactNode, useEffect, useRef, useState } from 'react';

/** Khung cuộn ngang cho bảng. Chỉ nhận tiêu điểm bàn phím khi bảng rộng hơn màn hình và cần cuộn. */
export function LedgerScroll({ label, children }: { label: string; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const [scrollable, setScrollable] = useState(false);

  useEffect(() => {
    const box = ref.current;
    if (!box) return;
    const measure = () => setScrollable(box.scrollWidth > box.clientWidth + 1);
    const observer = new ResizeObserver(measure);
    observer.observe(box);
    if (box.firstElementChild) observer.observe(box.firstElementChild);
    return () => observer.disconnect();
  }, []);

  return (
    <div
      ref={ref}
      className="ledger-wrap"
      {...(scrollable ? { tabIndex: 0, role: 'region', 'aria-label': `${label}, cuộn ngang để xem hết` } : {})}
    >
      {children}
    </div>
  );
}
