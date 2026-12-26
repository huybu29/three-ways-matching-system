'use client';

import { FormEvent, ReactNode, useState } from 'react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { TextAreaField } from '@/components/ui/Field';
import { ProblemDetailError } from '@/lib/api/types';

/** Hỏi lại trước một việc khó hoàn tác, kèm ô lý do khi cần. */
export function ReasonDialog({
  title,
  children,
  reasonLabel,
  reasonRequired,
  confirmLabel,
  danger,
  pending,
  error,
  onConfirm,
  onClose,
  onReload,
}: {
  title: string;
  children: ReactNode;
  reasonLabel?: string;
  reasonRequired?: boolean;
  confirmLabel: string;
  danger?: boolean;
  pending: boolean;
  error: ProblemDetailError | null;
  onConfirm: (reason: string) => void;
  onClose: () => void;
  onReload?: () => void;
}) {
  const [reason, setReason] = useState('');

  return (
    <Dialog title={title} onClose={onClose} width="34rem">
      <ApiErrorAlert error={error} onReloadResource={onReload} />
      <form
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          onConfirm(reason.trim());
        }}
      >
        <div className="space-y-2">{children}</div>
        {reasonLabel && (
          <TextAreaField
            className="mt-5"
            label={reasonLabel}
            required={reasonRequired}
            maxLength={500}
            value={reason}
            onChange={(e) => setReason(e.target.value)}
          />
        )}
        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className={`btn ${danger ? 'btn-danger' : 'btn-primary'}`} disabled={pending}>
            {pending ? 'Đang xử lý…' : confirmLabel}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
