'use client';

import { AlertTriangle, RefreshCw, X } from 'lucide-react';
import { PoLineCapacityBar } from '@/components/po/PoLineCapacityBar';
import { ProblemDetailError } from '@/lib/api/types';

interface CapacityExceededModalProps {
  error: ProblemDetailError | null;
  onClose: () => void;
  onReloadCapacity?: () => void;
}

function fmt(val: string | undefined): string {
  const n = Number(val ?? 0);
  return Number.isFinite(n) ? n.toLocaleString('vi-VN', { maximumFractionDigits: 4 }) : '0';
}

export function CapacityExceededModal({
  error,
  onClose,
  onReloadCapacity,
}: CapacityExceededModalProps) {
  if (!error || error.code !== 'ALLOCATION_CAPACITY_EXCEEDED') return null;

  const cap = error.capacity;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-labelledby="capacity-modal-title"
    >
      <div className="w-full max-w-xl rounded-2xl border border-rose-500/40 bg-slate-900 shadow-2xl">
        <div className="flex items-start justify-between border-b border-slate-800 px-5 py-4">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-rose-500/15 text-rose-400">
              <AlertTriangle className="h-5 w-5" />
            </div>
            <div>
              <h2 id="capacity-modal-title" className="text-sm font-semibold text-white">
                Vượt hạn mức phân bổ PO line (409 ALLOCATION_CAPACITY_EXCEEDED)
              </h2>
              <p className="text-xs text-slate-400">
                Giao dịch giữ chỗ đã bị từ chối để bảo toàn bất biến hạn mức đơn hàng.
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-4 p-5 text-xs">
          <div className="rounded-lg border border-rose-500/30 bg-rose-950/30 p-3 text-rose-200">
            {error.detail}
          </div>

          {cap ? (
            <>
              <div className="space-y-2 rounded-xl border border-slate-800 bg-slate-950/60 p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-medium text-slate-300">PO Line ID</span>
                  <code className="rounded bg-slate-800 px-2 py-0.5 font-mono text-[11px] text-indigo-300">
                    {cap.po_line_id}
                  </code>
                </div>

                <div className="pt-2">
                  <PoLineCapacityBar
                    orderedQty={cap.ordered_qty}
                    allocatedQty={cap.allocated_qty}
                    reservedQty={cap.reserved_qty}
                    availableQty={cap.remaining_qty}
                    receivedQty={cap.received_qty}
                  />
                </div>
              </div>

              <div className="overflow-hidden rounded-xl border border-slate-800">
                <table className="w-full text-left">
                  <thead className="bg-slate-800/70 text-[11px] uppercase tracking-wide text-slate-400">
                    <tr>
                      <th className="px-3 py-2 font-medium">Chỉ tiêu hạn mức</th>
                      <th className="px-3 py-2 text-right font-medium">Số lượng (Qty)</th>
                      <th className="px-3 py-2 text-right font-medium">Giá trị (Amount)</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-800 font-mono text-[11px]">
                    <tr>
                      <td className="px-3 py-2 font-sans text-slate-300">Đặt hàng (Ordered)</td>
                      <td className="px-3 py-2 text-right text-slate-100">{fmt(cap.ordered_qty)}</td>
                      <td className="px-3 py-2 text-right text-slate-100">{fmt(cap.ordered_amount)}</td>
                    </tr>
                    <tr>
                      <td className="px-3 py-2 font-sans text-emerald-300">Đã hạch toán (Allocated)</td>
                      <td className="px-3 py-2 text-right text-emerald-400">{fmt(cap.allocated_qty)}</td>
                      <td className="px-3 py-2 text-right text-emerald-400">{fmt(cap.allocated_amount)}</td>
                    </tr>
                    <tr>
                      <td className="px-3 py-2 font-sans text-amber-300">Đang giữ chỗ (Reserved)</td>
                      <td className="px-3 py-2 text-right text-amber-300">{fmt(cap.reserved_qty)}</td>
                      <td className="px-3 py-2 text-right text-amber-300">{fmt(cap.reserved_amount)}</td>
                    </tr>
                    <tr>
                      <td className="px-3 py-2 font-sans text-slate-300">Đã nhập kho (Received / GRN)</td>
                      <td className="px-3 py-2 text-right text-slate-200">{fmt(cap.received_qty)}</td>
                      <td className="px-3 py-2 text-right text-slate-200">{fmt(cap.received_amount)}</td>
                    </tr>
                    <tr className="bg-rose-950/20 font-semibold">
                      <td className="px-3 py-2 font-sans text-rose-300">Còn lại khả dụng (Remaining)</td>
                      <td className="px-3 py-2 text-right text-rose-300">{fmt(cap.remaining_qty)}</td>
                      <td className="px-3 py-2 text-right text-rose-300">{fmt(cap.remaining_amount)}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </>
          ) : (
            <div className="rounded-lg border border-slate-800 bg-slate-950/60 p-3 text-slate-400">
              Máy chủ không trả kèm object <code>capacity</code> chi tiết. Hãy kiểm tra response body của API hoặc tải lại hạn mức PO.
            </div>
          )}

          {error.traceId && (
            <div className="text-[11px] text-slate-500">
              Trace ID: <code className="font-mono text-slate-400">{error.traceId}</code>
            </div>
          )}
        </div>

        <div className="flex items-center justify-end gap-2 border-t border-slate-800 px-5 py-3">
          {onReloadCapacity && (
            <button
              type="button"
              onClick={() => {
                onReloadCapacity();
                onClose();
              }}
              className="inline-flex items-center gap-1.5 rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-indigo-500"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Tải lại hạn mức PO mới nhất
            </button>
          )}
          <button
            type="button"
            onClick={onClose}
            className="rounded-lg border border-slate-700 bg-slate-800 px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-700"
          >
            Đóng
          </button>
        </div>
      </div>
    </div>
  );
}