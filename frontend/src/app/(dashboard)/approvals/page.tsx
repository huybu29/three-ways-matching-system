'use client';

import { useCallback, useEffect, useState } from 'react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { apiClient } from '@/lib/api/axiosClient';
import {
  CursorResponse,
  isProblemDetailError,
  ProblemDetailError,
} from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

interface MatchItem {
  id: string;
  invoiceId: string;
  status: 'PROPOSED' | 'APPROVED' | 'POSTED' | 'REJECTED' | 'CANCELLED';
  hasVarianceException: boolean;
  proposedBy: string;
  approvedBy?: string | null;
  summaryReason?: string | null;
  version: number;
}

export default function ApprovalsPage() {
  const { user, hasAnyRole } = useAuth();
  const isApprover = hasAnyRole(['APPROVER']);
  const isPoster = hasAnyRole(['POSTER', 'ACCOUNTANT']);

  const [matches, setMatches] = useState<MatchItem[]>([]);
  const [reasonById, setReasonById] = useState<Record<string, string>>({});
  const [loading, setLoading] = useState(true);
  const [busyId, setBusyId] = useState<string | null>(null);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);
  const [validationMessage, setValidationMessage] = useState<string | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    setValidationMessage(null);
    try {
      const [propRes, appRes] = await Promise.all([
        apiClient.get('/api/matches?status=PROPOSED&limit=50'),
        apiClient.get('/api/matches?status=APPROVED&limit=50'),
      ]);
      setMatches([...extractList(propRes), ...extractList(appRes)]);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setLoading(false);
    }
  }, []);
  const extractList = (res: any): MatchItem[] => {
    const body = res?.data;
    if (Array.isArray(body)) return body;
    if (Array.isArray(body?.data)) return body.data;
    if (Array.isArray(body?.items)) return body.items;
    return [];
  };
  useEffect(() => {
    let cancelled = false;
    Promise.all([
      apiClient.get('/api/matches?status=PROPOSED&limit=50'),
      apiClient.get('/api/matches?status=APPROVED&limit=50'),
    ])
      .then(([propRes, appRes]) => {
        if (cancelled) return;
        setMatches([...extractList(propRes), ...extractList(appRes)]);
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
  }, []);

  async function act(m: MatchItem, action: 'approve' | 'reject' | 'post') {
    const text = (reasonById[m.id] ?? '').trim();
    setValidationMessage(null);
    setPageError(null);

    if (action === 'reject' && !text) {
      setValidationMessage('Bắt buộc nhập lý do trước khi từ chối.');
      return;
    }
    if (action === 'approve' && m.hasVarianceException && !text) {
    setValidationMessage('Match có sai lệch dung sai, bắt buộc nhập comment khi duyệt.');
    return;
    }

    setBusyId(m.id);
    try {
      const body =
        action === 'approve'
          ? { comment: text || undefined }
          : action === 'reject'
            ? { reason: text }
            : {};

      await apiClient.post(`/api/matches/${m.id}/${action}`, body, {
        headers: {
          'If-Match': `"${m.version}"`,
          'Idempotency-Key': crypto.randomUUID(),
        },
      });
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setBusyId(null);
    }
  }

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-bold text-white">Phê duyệt &amp; Hạch toán</h1>
        <p className="mt-1 text-sm text-slate-400">
          Duyệt đề xuất đối chiếu 3 chiều và hạch toán ghi sổ tuân thủ phân tách nhiệm vụ (SoD).
        </p>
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
              <th className="px-4 py-3">Match</th>
              <th className="px-4 py-3">Trạng thái</th>
              <th className="px-4 py-3">Ghi chú / Lý do</th>
              <th className="px-4 py-3">Thao tác</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td colSpan={4} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách chờ duyệt / hạch toán...
                </td>
              </tr>
            ) : matches.length === 0 ? (
              <tr>
                <td colSpan={4} className="px-4 py-8 text-center text-slate-400">
                  Không có đề xuất đối chiếu nào đang chờ duyệt hoặc hạch toán.
                </td>
              </tr>
            ) : (
              matches.map((m) => {
                const sodApproveBlocked = !!user && m.proposedBy === user.id;
                const sodPostBlocked =
                !!user && (m.proposedBy === user.id || m.approvedBy === user.id);
                const disabled = busyId === m.id;

                return (
                  <tr key={m.id} className="hover:bg-slate-800/40">
                    <td className="px-4 py-3 font-mono text-xs text-indigo-300">
                      {m.id}
                      {m.hasVarianceException && (
                        <div className="mt-1 font-sans text-xs text-amber-400">
                          Có sai lệch dung sai
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-3 text-slate-200">{m.status}</td>
                    <td className="px-4 py-3">
                      <input
                        type="text"
                        placeholder="Comment duyệt / lý do từ chối"
                        value={reasonById[m.id] ?? ''}
                        onChange={(e) =>
                          setReasonById((prev) => ({ ...prev, [m.id]: e.target.value }))
                        }
                        className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-1.5 text-sm text-white outline-none focus:border-indigo-500"
                      />
                    </td>
                    <td className="space-x-2 whitespace-nowrap px-4 py-3">
                      {m.status === 'PROPOSED' && (
                        <>
                          <button
                            type="button"
                            disabled={disabled || !isApprover || sodApproveBlocked}
                            title={
                              sodApproveBlocked
                                ? 'Vi phạm SoD: bạn là người tạo đề xuất'
                                : !isApprover
                                  ? 'Cần vai trò APPROVER'
                                  : ''
                            }
                            onClick={() => act(m, 'approve')}
                            className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-emerald-500 disabled:opacity-40"
                          >
                            Duyệt
                          </button>
                          <button
                            type="button"
                            disabled={disabled || !isApprover || sodApproveBlocked}
                            title={
                              sodApproveBlocked
                                ? 'Vi phạm SoD: bạn là người tạo đề xuất'
                                : !isApprover
                                  ? 'Cần vai trò APPROVER'
                                  : ''
                            }
                            onClick={() => act(m, 'reject')}
                            className="rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-rose-500 disabled:opacity-40"
                          >
                            Từ chối
                          </button>
                        </>
                      )}
                      {m.status === 'APPROVED' && (
                        <button
                          type="button"
                          disabled={disabled || !isPoster || sodPostBlocked}
                          title={
                            sodPostBlocked
                              ? 'Vi phạm SoD: người post không được trùng người tạo/duyệt'
                              : !isPoster
                                ? 'Cần vai trò POSTER/ACCOUNTANT'
                                : ''
                          }
                          onClick={() => act(m, 'post')}
                          className="rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-indigo-500 disabled:opacity-40"
                        >
                          Hạch toán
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