'use client';

import { ReactNode, useId, useLayoutEffect, useRef } from 'react';
import { X } from 'lucide-react';

interface DialogProps {
  title: string;
  onClose: () => void;
  children: ReactNode;
  width?: string;
}

/**
 * Hộp thoại dựng trên thẻ dialog của trình duyệt: tự giữ tiêu điểm bên trong,
 * đóng bằng phím Esc và trả tiêu điểm về nút đã mở nó.
 */
export function Dialog({ title, onClose, children, width = '40rem' }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  useLayoutEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (!dialog.open) dialog.showModal();
    return () => dialog.close();
  }, []);

  return (
    <dialog
      ref={ref}
      className="dialog"
      style={{ ['--dialog-width' as string]: width }}
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
    >
      <div className="sticky top-0 z-10 flex items-start justify-between gap-4 border-b border-rule bg-paper px-5 py-4">
        <h2 id={titleId}>{title}</h2>
        <button type="button" onClick={onClose} className="btn btn-row -my-1 min-w-8 !text-ink-soft hover:!text-ink" aria-label="Đóng hộp thoại">
          <X size={18} aria-hidden />
        </button>
      </div>
      <div className="px-5 py-5">{children}</div>
    </dialog>
  );
}

export function DialogActions({ children }: { children: ReactNode }) {
  return (
    <div className="mt-6 flex flex-wrap items-center justify-end gap-3 border-t border-rule pt-4">{children}</div>
  );
}
