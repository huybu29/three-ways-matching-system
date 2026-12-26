'use client';

import { PoLineCapacityBar } from '@/components/po/PoLineCapacityBar';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { ProblemDetailError } from '@/lib/api/types';
import { formatQty } from '@/lib/format';

/** Máy chủ từ chối vì dòng đơn đặt hàng không còn đủ số lượng để giữ chỗ. */
export function CapacityExceededModal({
  error,
  onClose,
  onReload,
}: {
  error: ProblemDetailError;
  onClose: () => void;
  onReload: () => void;
}) {
  const cap = error.capacity;
  return (
    <Dialog title="Đơn đặt hàng không còn đủ số lượng" onClose={onClose} width="34rem">
      {cap ? (
        <>
          <p className="mb-4">
            Đơn đặt {formatQty(cap.ordered_qty)}, hiện chỉ còn ghép được{' '}
            <strong>{formatQty(cap.remaining_qty)}</strong>.
          </p>
          <PoLineCapacityBar
            orderedQty={cap.ordered_qty}
            allocatedQty={cap.allocated_qty}
            reservedQty={cap.reserved_qty}
            availableQty={cap.remaining_qty}
          />
        </>
      ) : (
        <p>{error.detail}</p>
      )}
      <p className="mt-4 text-ink-soft">
        Giảm số lượng ghép, chọn dòng đơn khác, hoặc hủy đối chiếu đang giữ chỗ của hóa đơn khác.
      </p>
      <DialogActions>
        <button type="button" className="btn btn-primary" onClick={onReload}>
          Sửa số lượng ghép
        </button>
      </DialogActions>
    </Dialog>
  );
}
