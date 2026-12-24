'use client';

import { useCallback, useEffect, useState } from 'react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { apiClient } from '@/lib/api/axiosClient';
import {
  CursorResponse,
  isProblemDetailError,
  ProblemDetailError,
} from '@/lib/api/types';

type ExceptionStatus = 'OPEN' | 'RESOLVED' | 'WAIVED' | 'DISMISSED';
type ResolutionAction =
  | 'OVERRIDE_TOLERANCE'
  | 'REQUEST_CREDIT_NOTE'
  | 'REQUEST_GRN'
  | 'REMATCH'
  | 'DISMISS';

interface ExceptionItem {
  id: string;
  invoice_id?: string;
  invoiceId?: string;
  match_id?: string | null;
  matchId?: string | null;
  exception_type?: string;
  exceptionType?: string;
  status: ExceptionStatus;
  message: string;
  details?: Record<string, unknown> | null;
  resolution_note?: string | null;
  resolutionNote?: string | null;
  version: number;
}

const ACTIONS: { value: ResolutionAction; label: string; requireComment: boolean }[] = [
  { value: 'OVERRIDE_TOLERANCE', label: 'Override dung sai', requireComment: true },
  { value: 'REQUEST_CREDIT_NOTE', label: 'Yêu cầu Credit Note', requireComment: false },
  { value: 'REQUEST_GRN', label: 'Yêu cầu nhập GRN', requireComment: false },
  { value: 'REMATCH', label: 'Chạy lại đối chiếu (Rematch)', requireComment: false },
  { value: 'DISMISS', label: 'Bỏ qua (Dismiss)', requireComment: true },
];

export default function ExceptionsPage() {
  const [items, setItems] = useState<ExceptionItem[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('OPEN');
  const [actionById, setActionById] = useState<Record<string, ResolutionAction>>({});
  const [commentById, setCommentById] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);
  const [validationMessage, setValidationMessage] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    setValidationMessage(null);
    try {
      const query = statusFilter ? `?status=${statusFilter}&limit=50` : '?limit=50';
      const res = await apiClient.get<CursorResponse<ExceptionItem>>(`/api/exceptions${query}`);
      setItems(res.data.items ?? []);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setLoading(false);
    }
  }, [statusFilter]);

  useEffect(() => {
    let cancelled = false;
    const query = statusFilter ? `?status=${statusFilter}&limit=50` : '?limit=50';
    apiClient
      .get<CursorResponse<ExceptionItem>>(`/api/exceptions${query}`)
      .then((res) => {
        if (cancelled) return;
        setItems(res.data.items ?? []);
      })
      .catch((err) => {
        if (!cancelled && isProblemDetailError(err)) setPageError(err);
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [statusFilter]);

  async function handleResolve(ex: ExceptionItem) {
    const action = actionById[ex.id] ?? 'REQUEST_GRN';
    const comment = (commentById[ex.id] ?? '').trim();
    const meta = ACTIONS.find((a) => a.value === action);

    setValidationMessage(null);
    setPageError(null);

    if (meta?.requireComment && !comment) {
      setValidationMessage(`Bắt buộc nhập comment khi chọn hành động ${action}.`);
      return;
    }

    setBusyId(ex.id);
    try {
      await apiClient.post(
        `/api/exceptions/${ex.id}/resolve`,
        {
          action,
          comment: comment || undefined,
        },
        {
          headers: {
            'If-Match': `"${ex.version}"`,
            'Idempotency-Key': crypto.randomUUID(),
          },
        }
      );
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setBusyId(null);
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Hàng đợi ngoại lệ</h1>
          <p className="mt-1 text-sm text-slate-400">
            Xử lý các sai lệch dung sai, thiếu GRN hoặc yêu cầu chạy lại đối chiếu 3 chiều.
          </p>
        </div>

        <select
          className="min-w-[160px] rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-200 outline-none"
          value={statusFilter}
          onChange={(e) => {
            setLoading(true);
            setPageError(null);
            setStatusFilter(e.target.value);
          }}
        >
          <option value="OPEN">OPEN</option>
          <option value="RESOLVED">RESOLVED</option>
          <option value="WAIVED">WAIVED</option>
          <option value="DISMISSED">DISMISSED</option>
          <option value="">Tất cả</option>
        </select>
      </div>

      {validationMessage && (
        <div className="rounded-lg border border-amber-500/40 bg-amber-950/40 px-4 py-3 text-sm text-amber-200">
          {validationMessage}
        </div>
      )}

      <ApiErrorAlert error={pageError} onReloadResource={loadData} />

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="px-4 py-3">Loại</th>
              <th className="px-4 py-3">Trạng thái</th>
              <th className="px-4 py-3">Nội dung</th>
              <th className="px-4 py-3">Hành động &amp; Comment</th>
              <th className="px-4 py-3">Xử lý</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td colSpan={5} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách ngoại lệ...
                </td>
              </tr>
            ) : items.length === 0 ? (
              <tr>
                <td colSpan={5} className="px-4 py-8 text-center text-slate-400">
                  Không có ngoại lệ nào.
                </td>
              </tr>
            ) : (
              items.map((ex) => {
                const type = ex.exception_type ?? ex.exceptionType ?? '-';
                const rematchRecommended = ex.details?.rematch_recommended === true;
                const selectedAction = actionById[ex.id] ?? 'REQUEST_GRN';
                const isOpen = ex.status === 'OPEN';
                const disabled = busyId === ex.id || !isOpen;

                return (
                  <tr key={ex.id} className="hover:bg-slate-800/40">
                    <td className="px-4 py-3 font-mono text-xs font-semibold text-indigo-300">
                      {type}
                    </td>
                    <td className="px-4 py-3 text-slate-200">{ex.status}</td>
                    <td className="px-4 py-3 text-slate-300">
                      <div>{ex.message}</div>
                      {rematchRecommended && (
                        <span className="mt-1 inline-block rounded bg-emerald-950/60 px-2 py-0.5 text-xs text-emerald-300 ring-1 ring-emerald-500/30">
                          Gợi ý rematch (đã có GRN mới)
                        </span>
                      )}
                    </td>
                    <td className="space-y-1.5 px-4 py-3">
                      {isOpen ? (
                        <>
                          <select
                            className="w-full rounded-lg border border-slate-700 bg-slate-950 px-2.5 py-1.5 text-xs text-slate-200 outline-none focus:border-indigo-500"
                            value={selectedAction}
                            onChange={(e) =>
                              setActionById((prev) => ({
                                ...prev,
                                [ex.id]: e.target.value as ResolutionAction,
                              }))
                            }
                          >
                            {ACTIONS.map((a) => (
                              <option key={a.value} value={a.value}>
                                {a.label}
                              </option>
                            ))}
                          </select>
                          <input
                            type="text"
                            className="w-full rounded-lg border border-slate-700 bg-slate-950 px-2.5 py-1.5 text-xs text-white outline-none focus:border-indigo-500"
                            placeholder="Comment xử lý..."
                            value={commentById[ex.id] ?? ''}
                            onChange={(e) =>
                              setCommentById((prev) => ({ ...prev, [ex.id]: e.target.value }))
                            }
                          />
                        </>
                      ) : (
                        <span className="text-xs text-slate-400">
                          {ex.resolution_note ?? ex.resolutionNote ?? '—'}
                        </span>
                      )}
                    </td>
                    <td className="whitespace-nowrap px-4 py-3">
                      {isOpen && (
                        <button
                          type="button"
                          disabled={disabled}
                          onClick={() => handleResolve(ex)}
                          className="rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-indigo-500 disabled:opacity-40"
                        >
                          {busyId === ex.id ? 'Đang xử lý...' : 'Áp dụng'}
                        </button>
                      )}
                    </td>
                  </tr>
                );
              })
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}