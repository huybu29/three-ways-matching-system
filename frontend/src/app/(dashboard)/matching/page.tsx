'use client';

import React, { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Ban,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  GitCompareArrows,
  Play,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  XCircle,
} from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { getInvoice, listInvoices } from '@/lib/api/invoices';
import {
  cancelMatch,
  getMatch,
  listMatches,
  MatchProposalDto,
  MatchRunResponseDto,
  runAutoMatch,
} from '@/lib/api/matches';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { CapacityExceededModal } from '@/components/matching/CapacityExceededModal';
import { ManualMatchBuilder } from '@/components/matching/ManualMatchBuilder';

type WorkspaceTab = 'proposals' | 'manual';

function formatConfidence(score: string | null): { pct: number; label: string; colorClass: string } {
  const raw = Number(score ?? 0);
  if (!Number.isFinite(raw)) {
    return { pct: 0, label: '—', colorClass: 'bg-slate-600' };
  }
  const pct = Math.min(100, Math.max(0, raw <= 1 ? raw * 100 : raw));
  const colorClass =
    pct >= 90 ? 'bg-emerald-500' : pct >= 70 ? 'bg-amber-400' : 'bg-rose-500';
  return { pct, label: `${pct.toFixed(1)}%`, colorClass };
}

function formatNumber(val: string | number | null | undefined): string {
  if (val === null || val === undefined || val === '') return '—';
  const n = Number(val);
  return Number.isFinite(n) ? n.toLocaleString('vi-VN', { maximumFractionDigits: 4 }) : String(val);
}

export default function MatchingWorkspacePage() {
  const queryClient = useQueryClient();
  const { hasAnyRole } = useAuth();
  const canMatch = hasAnyRole(['ADMIN', 'MATCHER']);
  const canCancel = hasAnyRole(['ADMIN', 'MATCHER', 'APPROVER']);

  const [selectedInvoiceId, setSelectedInvoiceId] = useState<string>('');
  const [activeTab, setActiveTab] = useState<WorkspaceTab>('proposals');
  const [expandedMatchIds, setExpandedMatchIds] = useState<Set<string>>(new Set());
  const [lastRun, setLastRun] = useState<MatchRunResponseDto | null>(null);
  const [workspaceError, setWorkspaceError] = useState<ProblemDetailError | null>(null);
  const [capacityError, setCapacityError] = useState<ProblemDetailError | null>(null);
  const [cancelTarget, setCancelTarget] = useState<MatchProposalDto | null>(null);
  const [cancelReason, setCancelReason] = useState('');

  const invoicesQuery = useQuery({
    queryKey: ['invoices', 'matching-list'],
    queryFn: () => listInvoices({ limit: 50 }),
  });

  const activeInvoiceId = selectedInvoiceId || invoicesQuery.data?.items[0]?.id || '';

  const invoiceDetailQuery = useQuery({
    queryKey: ['invoice-detail', activeInvoiceId],
    queryFn: () => getInvoice(activeInvoiceId),
    enabled: Boolean(activeInvoiceId),
  });

  const matchesQuery = useQuery({
    queryKey: ['matches', activeInvoiceId],
    queryFn: () => listMatches({ invoice_id: activeInvoiceId, limit: 50 }),
    enabled: Boolean(activeInvoiceId),
  });

  const invalidateMatchingQueries = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['matches', activeInvoiceId] }),
      queryClient.invalidateQueries({ queryKey: ['invoice-detail', activeInvoiceId] }),
      queryClient.invalidateQueries({ queryKey: ['invoices', 'matching-list'] }),
      queryClient.invalidateQueries({ queryKey: ['po-detail'] }),
    ]);
  };

  const autoMatchMutation = useMutation({
    mutationFn: () => runAutoMatch(activeInvoiceId),
    onSuccess: async (res) => {
      setWorkspaceError(null);
      setLastRun(res);
      setActiveTab('proposals');
      if (res.match?.id) {
        setExpandedMatchIds((prev) => new Set(prev).add(res.match!.id));
      }
      await invalidateMatchingQueries();
    },
    onError: (err) => {
      if (isProblemDetailError(err)) {
        if (err.code === 'ALLOCATION_CAPACITY_EXCEEDED') {
          setCapacityError(err);
        }
        setWorkspaceError(err);
      }
    },
  });

  const cancelMutation = useMutation({
    mutationFn: ({ matchId, reason, version }: { matchId: string; reason: string; version: number | null }) =>
      cancelMatch(matchId, reason, version),
    onSuccess: async () => {
      setCancelTarget(null);
      setCancelReason('');
      setWorkspaceError(null);
      await invalidateMatchingQueries();
    },
    onError: (err) => {
      if (isProblemDetailError(err)) {
        setWorkspaceError(err);
      }
    },
  });

  const hasActiveProposal = useMemo(
    () =>
      (matchesQuery.data?.items ?? []).some(
        (m) => m.status === 'PROPOSED' || m.status === 'APPROVED'
      ),
    [matchesQuery.data?.items]
  );

  const toggleExpand = (id: string) => {
    setExpandedMatchIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const handleReloadAfterVersionConflict = async () => {
    if (cancelTarget?.id) {
      try {
        const fresh = await getMatch(cancelTarget.id);
        setCancelTarget(fresh);
      } catch {
      }
    }
    setWorkspaceError(null);
    await invalidateMatchingQueries();
  };

  const selectedInvoice = invoiceDetailQuery.data;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-indigo-400">
            <GitCompareArrows className="h-4 w-4" />
            Đối chiếu 3 chiều
          </div>
          <h1 className="mt-1 text-2xl font-bold text-white">Matching Workspace</h1>
          <p className="mt-1 text-sm text-slate-400">
            Chạy Auto-Match, rà soát độ tin cậy và nhãn <code>within_tolerance</code>, hoặc ghép thủ công 1–n / n–1 kèm kiểm soát hạn mức PO line.
          </p>
        </div>

        <button
          type="button"
          onClick={() => invalidateMatchingQueries()}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-700 bg-slate-800 px-3 py-2 text-xs font-medium text-slate-200 hover:bg-slate-700"
        >
          <RefreshCw className="h-3.5 w-3.5" />
          Làm mới dữ liệu
        </button>
      </div>

      <div className="flex flex-wrap items-end justify-between gap-4 rounded-2xl border border-slate-800 bg-slate-900/60 p-5">
        <div className="min-w-[280px] flex-1 space-y-1.5">
          <label className="text-xs font-medium text-slate-400">
            Chọn hóa đơn cần đối chiếu
          </label>
          <select
            value={activeInvoiceId}
            onChange={(e) => {
              setSelectedInvoiceId(e.target.value);
              setLastRun(null);
              setWorkspaceError(null);
            }}
            className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
          >
            {(invoicesQuery.data?.items ?? []).map((inv) => (
              <option key={inv.id} value={inv.id}>
                {inv.invoice_series}-{inv.invoice_number} · [{inv.status}] ·{' '}
                {formatNumber(inv.total)} {inv.currency}
              </option>
            ))}
          </select>
          {selectedInvoice && (
            <div className="flex flex-wrap gap-x-4 gap-y-1 pt-1 text-xs text-slate-400">
              <span>
                Trạng thái:{' '}
                <strong className="text-slate-100">{selectedInvoice.status}</strong>
              </span>
              <span>
                Số dòng HĐ:{' '}
                <strong className="text-slate-100">{selectedInvoice.lines?.length ?? 0}</strong>
              </span>
              <span>
                Phiên bản: <code className="font-mono text-indigo-300">v{selectedInvoice.version}</code>
              </span>
            </div>
          )}
        </div>

        <button
          type="button"
          disabled={!canMatch || !activeInvoiceId || autoMatchMutation.isPending}
          onClick={() => autoMatchMutation.mutate()}
          className="inline-flex items-center gap-2 rounded-xl bg-indigo-600 px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-indigo-500 disabled:cursor-not-allowed disabled:opacity-50"
          title={canMatch ? 'Chạy đối chiếu tự động cho hóa đơn đang chọn' : 'Cần quyền ADMIN hoặc MATCHER'}
        >
          <Play className="h-4 w-4" />
          {autoMatchMutation.isPending ? 'Đang chạy Auto-Match...' : 'Chạy Auto-Match'}
        </button>
      </div>

      {!cancelTarget && (
        <ApiErrorAlert
          error={workspaceError}
          onReloadResource={handleReloadAfterVersionConflict}
          onRetryRequest={() => autoMatchMutation.mutate()}
        />
      )}

      {lastRun && lastRun.invoice_id === activeInvoiceId && (
        <div className="space-y-3 rounded-2xl border border-indigo-500/30 bg-indigo-950/20 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-sm font-semibold text-indigo-200">
              <Sparkles className="h-4 w-4 text-indigo-400" />
              Kết quả chạy Auto-Match vừa hoàn tất ({lastRun.invoice_status})
            </div>
            {lastRun.overall_confidence && (
              <span className="rounded-full bg-indigo-500/20 px-2.5 py-0.5 font-mono text-xs text-indigo-200">
                Tin cậy tổng: {formatConfidence(lastRun.overall_confidence).label}
              </span>
            )}
          </div>

          <div className="grid grid-cols-2 gap-3 text-xs sm:grid-cols-6">
            {[
              { label: 'Dòng đã xử lý', val: lastRun.total_lines_processed, cls: 'text-white' },
              { label: 'Cặp đã giữ chỗ', val: lastRun.reserved_pair_count, cls: 'text-emerald-400' },
              { label: 'Vượt hạn mức', val: lastRun.capacity_exceeded_count, cls: 'text-rose-400' },
              { label: 'Thiếu PO', val: lastRun.missing_po_count, cls: 'text-amber-300' },
              { label: 'Thiếu GRN', val: lastRun.missing_grn_count, cls: 'text-amber-300' },
              { label: 'Ngoại lệ lệch', val: lastRun.variance_exception_count, cls: 'text-rose-300' },
            ].map((stat) => (
              <div key={stat.label} className="rounded-lg border border-slate-800 bg-slate-950/60 p-2.5">
                <div className="text-[11px] text-slate-400">{stat.label}</div>
                <div className={`mt-1 font-mono text-lg font-semibold ${stat.cls}`}>{stat.val}</div>
              </div>
            ))}
          </div>

          {lastRun.exceptions.length > 0 && (
            <div className="space-y-1.5 rounded-lg border border-amber-500/30 bg-amber-950/20 p-3 text-xs">
              <div className="flex items-center gap-1.5 font-semibold text-amber-300">
                <ShieldAlert className="h-4 w-4" />
                Ngoại lệ phát sinh ({lastRun.exceptions.length})
              </div>
              <ul className="space-y-1 text-amber-100">
                {lastRun.exceptions.map((ex, idx) => (
                  <li key={ex.id ?? idx} className="flex flex-wrap gap-2">
                    <code className="rounded bg-amber-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-amber-200">
                      {ex.type}
                    </code>
                    <span>{ex.message}</span>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}

      <div className="flex gap-2 border-b border-slate-800">
        <button
          type="button"
          onClick={() => setActiveTab('proposals')}
          className={`border-b-2 px-4 py-2.5 text-sm font-medium transition ${
            activeTab === 'proposals'
              ? 'border-indigo-500 text-indigo-300'
              : 'border-transparent text-slate-400 hover:text-white'
          }`}
        >
          Bảng đề xuất đối chiếu ({matchesQuery.data?.items.length ?? 0})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('manual')}
          className={`border-b-2 px-4 py-2.5 text-sm font-medium transition ${
            activeTab === 'manual'
              ? 'border-indigo-500 text-indigo-300'
              : 'border-transparent text-slate-400 hover:text-white'
          }`}
        >
          Ghép thủ công (1–n / n–1)
        </button>
      </div>

      {activeTab === 'proposals' ? (
        <div className="overflow-x-auto rounded-2xl border border-slate-800 bg-slate-900/50">
          <table className="w-full min-w-[920px] text-left text-xs">
            <thead className="border-b border-slate-800 bg-slate-800/60 text-[11px] uppercase tracking-wide text-slate-400">
              <tr>
                <th className="w-10 px-3 py-3" />
                <th className="px-3 py-3 font-medium">Nguồn / Trạng thái</th>
                <th className="px-3 py-3 font-medium">Giữ chỗ (Allocation)</th>
                <th className="w-44 px-3 py-3 font-medium">Điểm tin cậy</th>
                <th className="px-3 py-3 font-medium">Nhãn within_tolerance</th>
                <th className="px-3 py-3 text-right font-medium">Tổng tiền ghép</th>
                <th className="px-3 py-3 text-center font-medium">ETag / Ver</th>
                <th className="px-3 py-3 text-right font-medium">Thao tác</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-800">
              {(matchesQuery.data?.items ?? []).length === 0 ? (
                <tr>
                  <td colSpan={8} className="px-4 py-10 text-center text-slate-400">
                    {matchesQuery.isLoading
                      ? 'Đang tải danh sách đề xuất đối chiếu...'
                      : 'Chưa có đề xuất đối chiếu cho hóa đơn này. Hãy bấm "Chạy Auto-Match" hoặc chuyển sang tab "Ghép thủ công".'}
                  </td>
                </tr>
              ) : (
                (matchesQuery.data?.items ?? []).map((match) => {
                  const isExpanded = expandedMatchIds.has(match.id);
                  const conf = formatConfidence(match.overall_confidence);
                  const allWithinTolerance = match.exception_line_count === 0 && !match.has_variance_exception;
                  const canCancelRow =
                    canCancel && (match.status === 'PROPOSED' || match.status === 'APPROVED');

                  return (
                    <React.Fragment key={match.id}>
                      <tr className="hover:bg-slate-800/25">
                        <td className="px-3 py-3 text-center">
                          <button
                            type="button"
                            onClick={() => toggleExpand(match.id)}
                            className="rounded p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
                            aria-label="Mở rộng chi tiết dòng"
                          >
                            {isExpanded ? (
                              <ChevronDown className="h-4 w-4" />
                            ) : (
                              <ChevronRight className="h-4 w-4" />
                            )}
                          </button>
                        </td>

                        <td className="px-3 py-3">
                          <div className="flex items-center gap-2">
                            <span className="rounded bg-slate-800 px-1.5 py-0.5 font-mono text-[10px] text-slate-300">
                              {match.source}
                            </span>
                            <span
                              className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                                match.status === 'CANCELLED'
                                  ? 'bg-slate-800 text-slate-400'
                                  : match.status === 'APPROVED'
                                    ? 'bg-emerald-500/15 text-emerald-300'
                                    : 'bg-indigo-500/15 text-indigo-300'
                              }`}
                            >
                              {match.status}
                            </span>
                          </div>
                          <div className="mt-1 font-mono text-[10px] text-slate-500">
                            {match.id.slice(0, 8)}… · {match.line_count} dòng
                          </div>
                        </td>

                        <td className="px-3 py-3">
                          <span
                            className={`rounded px-2 py-0.5 font-mono text-[10px] font-semibold ${
                              match.allocation_state === 'RESERVED'
                                ? 'bg-amber-500/15 text-amber-300'
                                : match.allocation_state === 'ALLOCATED'
                                  ? 'bg-emerald-500/15 text-emerald-300'
                                  : 'bg-slate-800 text-slate-400'
                            }`}
                          >
                            {match.allocation_state}
                          </span>
                        </td>

                        <td className="px-3 py-3">
                          <div className="flex items-center gap-2">
                            <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-800">
                              <div
                                className={`h-full ${conf.colorClass} transition-all`}
                                style={{ width: `${conf.pct}%` }}
                              />
                            </div>
                            <span className="w-12 text-right font-mono text-[11px] text-slate-200">
                              {conf.label}
                            </span>
                          </div>
                        </td>

                        <td className="px-3 py-3">
                          {allWithinTolerance ? (
                            <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-[11px] font-medium text-emerald-300">
                              <CheckCircle2 className="h-3.5 w-3.5" />
                              within_tolerance: true
                            </span>
                          ) : (
                            <span className="inline-flex items-center gap-1 rounded-full bg-rose-500/15 px-2.5 py-0.5 text-[11px] font-medium text-rose-300">
                              <XCircle className="h-3.5 w-3.5" />
                              within_tolerance: false ({match.exception_line_count} dòng)
                            </span>
                          )}
                        </td>

                        <td className="px-3 py-3 text-right font-mono text-slate-100">
                          {formatNumber(match.total_matched_amount)}
                        </td>

                        <td className="px-3 py-3 text-center font-mono text-[11px] text-indigo-300">
                          {match.version !== null ? `"${match.version}"` : '—'}
                        </td>

                        <td className="px-3 py-3 text-right">
                          {canCancelRow && (
                            <button
                              type="button"
                              onClick={() => {
                                setWorkspaceError(null);
                                setCancelTarget(match);
                                setCancelReason('');
                              }}
                              className="inline-flex items-center gap-1 rounded-lg border border-rose-500/40 bg-rose-500/10 px-2.5 py-1 text-[11px] font-medium text-rose-300 hover:bg-rose-500/20"
                            >
                              <Ban className="h-3 w-3" />
                              Hủy
                            </button>
                          )}
                        </td>
                      </tr>

                      {isExpanded && (
                        <tr className="bg-slate-950/70">
                          <td colSpan={8} className="px-6 py-4">
                            <div className="mb-2 text-[11px] font-semibold uppercase tracking-wide text-slate-400">
                              Chi tiết các dòng đối chiếu (Match Lines)
                            </div>
                            <div className="overflow-x-auto rounded-lg border border-slate-800">
                              <table className="w-full min-w-[780px] text-left text-[11px]">
                                <thead className="bg-slate-800/60 text-slate-400">
                                  <tr>
                                    <th className="px-3 py-2 font-medium">Loại</th>
                                    <th className="px-3 py-2 font-medium">Invoice Line / PO Line / GRN Line</th>
                                    <th className="px-3 py-2 text-right font-medium">SL ghép</th>
                                    <th className="px-3 py-2 text-right font-medium">Giá HĐ / Giá PO</th>
                                    <th className="px-3 py-2 text-right font-medium">Chênh SL (%)</th>
                                    <th className="px-3 py-2 text-right font-medium">Chênh giá (%)</th>
                                    <th className="px-3 py-2 text-right font-medium">Tin cậy</th>
                                    <th className="px-3 py-2 text-center font-medium">within_tolerance</th>
                                  </tr>
                                </thead>
                                <tbody className="divide-y divide-slate-800 font-mono">
                                  {match.lines.map((line) => {
                                    const lineConf = formatConfidence(line.confidence_score);
                                    return (
                                      <tr key={line.id}>
                                        <td className="px-3 py-2 font-sans">
                                          <span
                                            className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${
                                              line.grn_line_id
                                                ? 'bg-emerald-500/15 text-emerald-300'
                                                : 'bg-slate-800 text-slate-300'
                                            }`}
                                          >
                                            {line.grn_line_id ? '3 chiều' : '2 chiều'}
                                          </span>
                                        </td>
                                        <td className="px-3 py-2 text-[10px] text-slate-300">
                                          <div>INV: {line.invoice_line_id.slice(0, 8)}…</div>
                                          <div>PO: {line.po_line_id.slice(0, 8)}…</div>
                                          {line.grn_line_id && (
                                            <div>GRN: {line.grn_line_id.slice(0, 8)}…</div>
                                          )}
                                        </td>
                                        <td className="px-3 py-2 text-right text-slate-100">
                                          {formatNumber(line.matched_qty)}
                                        </td>
                                        <td className="px-3 py-2 text-right">
                                          <div className="text-slate-100">{formatNumber(line.invoice_unit_price)}</div>
                                          <div className="text-slate-400">{formatNumber(line.po_unit_price)}</div>
                                        </td>
                                        <td className="px-3 py-2 text-right text-slate-200">
                                          {formatNumber(line.qty_variance_pct)}
                                        </td>
                                        <td className="px-3 py-2 text-right text-slate-200">
                                          {formatNumber(line.price_variance_pct)}
                                        </td>
                                        <td className="px-3 py-2 text-right text-slate-200">
                                          {lineConf.label}
                                        </td>
                                        <td className="px-3 py-2 text-center font-sans">
                                          {line.within_tolerance ? (
                                            <span className="inline-flex items-center gap-1 rounded bg-emerald-500/15 px-2 py-0.5 text-[10px] font-medium text-emerald-300">
                                              <CheckCircle2 className="h-3 w-3" />
                                              true
                                            </span>
                                          ) : (
                                            <span className="inline-flex items-center gap-1 rounded bg-rose-500/15 px-2 py-0.5 text-[10px] font-medium text-rose-300">
                                              <XCircle className="h-3 w-3" />
                                              false
                                            </span>
                                          )}
                                        </td>
                                      </tr>
                                    );
                                  })}
                                </tbody>
                              </table>
                            </div>
                          </td>
                        </tr>
                      )}
                    </React.Fragment>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="space-y-4">
          {hasActiveProposal && (
            <div className="rounded-xl border border-amber-500/40 bg-amber-950/30 p-3 text-xs text-amber-200">
              Hóa đơn này đang có một đề xuất đối chiếu hoạt động (<code>PROPOSED</code> hoặc <code>APPROVED</code>). Backend sẽ chặn tạo ghép thủ công mới cho đến khi hủy đề xuất cũ ở tab bên cạnh.
            </div>
          )}
          {selectedInvoice ? (
            <ManualMatchBuilder
              key={selectedInvoice.id}
              invoice={selectedInvoice}
              canCreate={canMatch}
              onSuccess={async (created) => {
                setActiveTab('proposals');
                setExpandedMatchIds((prev) => new Set(prev).add(created.id));
                await invalidateMatchingQueries();
              }}
              onCapacityExceeded={(err) => setCapacityError(err)}
            />
          ) : (
            <div className="rounded-xl border border-slate-800 bg-slate-900/50 p-6 text-center text-xs text-slate-400">
              {invoiceDetailQuery.isLoading
                ? 'Đang tải chi tiết hóa đơn...'
                : 'Chọn một hóa đơn ở phía trên để bắt đầu ghép thủ công.'}
            </div>
          )}
        </div>
      )}

      {cancelTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/80 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md space-y-3 rounded-2xl border border-slate-700 bg-slate-900 p-5 shadow-2xl">
            <div>
              <h3 className="text-sm font-semibold text-white">
                Hủy đề xuất đối chiếu ({cancelTarget.id.slice(0, 8)}…)
              </h3>
              <p className="mt-1 text-xs text-slate-400">
                Thao tác sẽ giải phóng hạn mức <code>po_line_capacity</code> đã giữ chỗ và gửi header{' '}
                <code>If-Match: {cancelTarget.version !== null ? `"${cancelTarget.version}"` : '—'}</code>.
              </p>
            </div>
            <ApiErrorAlert
              error={workspaceError}
              onReloadResource={handleReloadAfterVersionConflict}
            />
            <textarea
              rows={3}
              value={cancelReason}
              onChange={(e) => setCancelReason(e.target.value)}
              placeholder="Nhập lý do hủy đề xuất..."
              className="w-full rounded-lg border border-slate-700 bg-slate-950 p-2.5 text-xs text-white placeholder:text-slate-500"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => {
                  setCancelTarget(null);
                  setWorkspaceError(null);
                }}
                className="rounded-lg border border-slate-700 bg-slate-800 px-3 py-1.5 text-xs font-medium text-slate-200 hover:bg-slate-700"
              >
                Đóng
              </button>
              <button
                type="button"
                disabled={cancelMutation.isPending}
                onClick={() =>
                  cancelMutation.mutate({
                    matchId: cancelTarget.id,
                    reason: cancelReason,
                    version: cancelTarget.version,
                  })
                }
                className="rounded-lg bg-rose-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-rose-500 disabled:opacity-50"
              >
                {cancelMutation.isPending ? 'Đang hủy...' : 'Xác nhận hủy'}
              </button>
            </div>
          </div>
        </div>
      )}

      <CapacityExceededModal
        error={capacityError}
        onClose={() => setCapacityError(null)}
        onReloadCapacity={() => invalidateMatchingQueries()}
      />
    </div>
  );
}