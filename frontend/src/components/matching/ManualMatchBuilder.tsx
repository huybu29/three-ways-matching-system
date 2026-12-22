'use client';

import { useMemo, useState } from 'react';
import { useMutation, useQueries, useQuery } from '@tanstack/react-query';
import { Layers, Plus, Trash2 } from 'lucide-react';
import { InvoiceDto, InvoiceLineDto } from '@/lib/api/invoices';
import {
  getPurchaseOrder,
  listPurchaseOrders,
  PurchaseOrderDto,
  PurchaseOrderLineDto,
} from '@/lib/api/purchaseOrders';
import { listGoodsReceipts } from '@/lib/api/goodsReceipts';
import { createManualMatch, MatchProposalDto } from '@/lib/api/matches';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { PoLineCapacityBar } from '@/components/po/PoLineCapacityBar';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';

interface ManualMatchBuilderProps {
  invoice: InvoiceDto;
  canCreate: boolean;
  onSuccess: (match: MatchProposalDto) => void;
  onCapacityExceeded: (error: ProblemDetailError) => void;
}

interface AllocationRowDraft {
  key: string;
  invoice_line_id: string;
  po_line_id: string;
  grn_line_id: string;
  qty: string;
}

function getLineUnmatchedQty(line: InvoiceLineDto): number {
  const extended = line as InvoiceLineDto & {
    unmatched_qty?: string;
    unmatchedQty?: string;
    matched_qty?: string;
    matchedQty?: string;
  };
  const rawUnmatched = extended.unmatched_qty ?? extended.unmatchedQty;
  if (rawUnmatched !== undefined && rawUnmatched !== null) {
    return Math.max(0, Number(rawUnmatched) || 0);
  }
  const matched = Number(extended.matched_qty ?? extended.matchedQty ?? 0) || 0;
  return Math.max(0, (Number(line.qty) || 0) - matched);
}

function makeRowKey(): string {
  return `row-${Math.random().toString(36).slice(2, 10)}`;
}

export function ManualMatchBuilder({
  invoice,
  canCreate,
  onSuccess,
  onCapacityExceeded,
}: ManualMatchBuilderProps) {
  const invoiceLines = invoice.lines ?? [];
  const [requireGrn, setRequireGrn] = useState(false);
  const [supplierTaxCode, setSupplierTaxCode] = useState('');
  const [localError, setLocalError] = useState<string | null>(null);
  const [apiError, setApiError] = useState<ProblemDetailError | null>(null);
  const [rows, setRows] = useState<AllocationRowDraft[]>(() => [
    {
      key: makeRowKey(),
      invoice_line_id: invoiceLines[0]?.id ?? '',
      po_line_id: invoiceLines[0]?.po_line_id ?? '',
      grn_line_id: '',
      qty: invoiceLines[0] ? String(getLineUnmatchedQty(invoiceLines[0]) || invoiceLines[0].qty) : '',
    },
  ]);

  const poListQuery = useQuery({
    queryKey: ['purchase-orders', 'matching-supplier', invoice.supplier_id],
    queryFn: () => listPurchaseOrders({ supplier_id: invoice.supplier_id, status: 'OPEN', limit: 50 }),
    enabled: Boolean(invoice.supplier_id),
  });

  const poDetailsQueries = useQueries({
    queries: (poListQuery.data?.items ?? []).map((po: PurchaseOrderDto) => ({
      queryKey: ['po-detail', po.id],
      queryFn: () => getPurchaseOrder(po.id),
      staleTime: 10_000,
    })),
  });

  const grnQueries = useQueries({
    queries: (poListQuery.data?.items ?? []).map((po: PurchaseOrderDto) => ({
      queryKey: ['grn-by-po', po.id],
      queryFn: () => listGoodsReceipts({ purchase_order_id: po.id, limit: 50 }),
      staleTime: 15_000,
    })),
  });

  const poLineOptions = useMemo(() => {
    const map = new Map<
      string,
      { poNumber: string; poId: string; line: PurchaseOrderLineDto }
    >();
    for (const q of poDetailsQueries) {
      const po = q.data;
      if (!po?.lines) continue;
      for (const line of po.lines) {
        map.set(line.id, { poNumber: po.po_number, poId: po.id, line });
      }
    }
    return map;
  }, [poDetailsQueries]);

  const grnLinesByPoLineId = useMemo(() => {
    const map = new Map<string, Array<{ id: string; grnNumber: string; receivedQty: string }>>();
    for (const q of grnQueries) {
      for (const grn of q.data?.items ?? []) {
        for (const line of grn.lines ?? []) {
          const list = map.get(line.po_line_id) ?? [];
          list.push({
            id: line.id,
            grnNumber: grn.grn_number,
            receivedQty: line.received_qty,
          });
          map.set(line.po_line_id, list);
        }
      }
    }
    return map;
  }, [grnQueries]);

  const relationMode = useMemo(() => {
    const invSet = new Set(rows.map((r) => r.invoice_line_id).filter(Boolean));
    const poSet = new Set(rows.map((r) => r.po_line_id).filter(Boolean));
    if (invSet.size <= 1 && poSet.size > 1) return 'Một–nhiều (1–n): tách 1 dòng HĐ sang nhiều PO line';
    if (invSet.size > 1 && poSet.size <= 1) return 'Nhiều–một (n–1): gom nhiều dòng HĐ vào 1 PO line';
    if (invSet.size > 1 && poSet.size > 1) return 'Nhiều–nhiều (n–m)';
    return 'Một–một (1–1)';
  }, [rows]);

  const allocatedByInvoiceLine = useMemo(() => {
    const totals = new Map<string, number>();
    for (const row of rows) {
      if (!row.invoice_line_id) continue;
      const qty = Number(row.qty) || 0;
      totals.set(row.invoice_line_id, (totals.get(row.invoice_line_id) ?? 0) + qty);
    }
    return totals;
  }, [rows]);

  const allocatedByPoLine = useMemo(() => {
    const totals = new Map<string, number>();
    for (const row of rows) {
      if (!row.po_line_id) continue;
      const qty = Number(row.qty) || 0;
      totals.set(row.po_line_id, (totals.get(row.po_line_id) ?? 0) + qty);
    }
    return totals;
  }, [rows]);

  const mutation = useMutation({
    mutationFn: createManualMatch,
    onSuccess: (created) => {
      setLocalError(null);
      setApiError(null);
      onSuccess(created);
    },
    onError: (err) => {
      if (isProblemDetailError(err)) {
        if (err.code === 'ALLOCATION_CAPACITY_EXCEEDED') {
          onCapacityExceeded(err);
        }
        setApiError(err);
      } else {
        setLocalError('Không thể tạo đề xuất ghép thủ công. Vui lòng thử lại.');
      }
    },
  });

  const updateRow = (key: string, patch: Partial<AllocationRowDraft>) => {
    setRows((prev) => prev.map((r) => (r.key === key ? { ...r, ...patch } : r)));
  };

  const addSplitOneToMany = () => {
    const last = rows[rows.length - 1];
    setRows((prev) => [
      ...prev,
      {
        key: makeRowKey(),
        invoice_line_id: last?.invoice_line_id || invoiceLines[0]?.id || '',
        po_line_id: '',
        grn_line_id: '',
        qty: '',
      },
    ]);
  };

  const addMergeManyToOne = () => {
    const last = rows[rows.length - 1];
    const usedInvIds = new Set(rows.map((r) => r.invoice_line_id));
    const nextInvLine = invoiceLines.find((l) => !usedInvIds.has(l.id));
    setRows((prev) => [
      ...prev,
      {
        key: makeRowKey(),
        invoice_line_id: nextInvLine?.id ?? '',
        po_line_id: last?.po_line_id || '',
        grn_line_id: '',
        qty: nextInvLine ? String(getLineUnmatchedQty(nextInvLine) || nextInvLine.qty) : '',
      },
    ]);
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setLocalError(null);
    setApiError(null);

    if (!canCreate) {
      setLocalError('Tài khoản hiện tại không có quyền tạo ghép thủ công (yêu cầu ADMIN hoặc MATCHER).');
      return;
    }
    if (rows.length === 0) {
      setLocalError('Cần ít nhất 1 dòng phân bổ.');
      return;
    }

    const seenPairs = new Set<string>();
    for (const row of rows) {
      if (!row.invoice_line_id || !row.po_line_id) {
        setLocalError('Mỗi dòng phân bổ phải chọn đầy đủ dòng hóa đơn và dòng PO.');
        return;
      }
      const pairKey = `${row.invoice_line_id}:${row.po_line_id}`;
      if (seenPairs.has(pairKey)) {
        setLocalError('Không được trùng cặp (dòng hóa đơn, dòng PO) trong cùng một yêu cầu ghép.');
        return;
      }
      seenPairs.add(pairKey);

      const qty = Number(row.qty);
      if (!Number.isFinite(qty) || qty <= 0) {
        setLocalError('Số lượng phân bổ (qty) phải lớn hơn 0.');
        return;
      }
    }

    for (const line of invoiceLines) {
      const requested = allocatedByInvoiceLine.get(line.id) ?? 0;
      const maxRemaining = getLineUnmatchedQty(line);
      if (requested > maxRemaining + 1e-6) {
        setLocalError(
          `Dòng HĐ #${line.line_no} (${line.item_code}): tổng số lượng ghép (${requested}) vượt số lượng chưa đối chiếu (${maxRemaining}).`
        );
        return;
      }
    }

    mutation.mutate({
      invoice_id: invoice.id,
      require_grn: requireGrn,
      supplier_tax_code: supplierTaxCode.trim() || undefined,
      allocations: rows.map((r) => ({
        invoice_line_id: r.invoice_line_id,
        po_line_id: r.po_line_id,
        grn_line_id: r.grn_line_id || null,
        qty: Number(r.qty).toFixed(4),
      })),
    });
  };

  return (
    <form onSubmit={handleSubmit} className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-900/60 p-4">
        <div className="flex items-center gap-2 text-xs">
          <Layers className="h-4 w-4 text-indigo-400" />
          <span className="font-semibold text-white">Chế độ ghép hiện tại:</span>
          <span className="rounded-full bg-indigo-500/15 px-2.5 py-0.5 font-medium text-indigo-300">
            {relationMode}
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={addSplitOneToMany}
            className="inline-flex items-center gap-1.5 rounded-lg border border-indigo-500/40 bg-indigo-500/10 px-2.5 py-1.5 text-xs font-medium text-indigo-300 hover:bg-indigo-500/20"
          >
            <Plus className="h-3.5 w-3.5" />
            Thêm dòng (1–n)
          </button>
          <button
            type="button"
            onClick={addMergeManyToOne}
            className="inline-flex items-center gap-1.5 rounded-lg border border-emerald-500/40 bg-emerald-500/10 px-2.5 py-1.5 text-xs font-medium text-emerald-300 hover:bg-emerald-500/20"
          >
            <Plus className="h-3.5 w-3.5" />
            Thêm dòng (n–1)
          </button>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-6 px-1 text-xs text-slate-300">
        <label className="inline-flex cursor-pointer items-center gap-2">
          <input
            type="checkbox"
            checked={requireGrn}
            onChange={(e) => setRequireGrn(e.target.checked)}
            className="h-4 w-4 rounded border-slate-600 bg-slate-800 text-indigo-500"
          />
          <span>
            Bắt buộc kiểm tra hạn mức nhập kho GRN (<code>require_grn</code>)
          </span>
        </label>

        <label className="inline-flex items-center gap-2">
          <span className="text-slate-400">MST NCC kiểm tra (tùy chọn):</span>
          <input
            type="text"
            value={supplierTaxCode}
            onChange={(e) => setSupplierTaxCode(e.target.value)}
            placeholder="Để trống lấy theo HĐ"
            className="w-44 rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs text-white placeholder:text-slate-500"
          />
        </label>
      </div>

      {localError && (
        <div className="rounded-xl border border-amber-500/40 bg-amber-950/30 p-3 text-xs text-amber-200">
          {localError}
        </div>
      )}
      <ApiErrorAlert error={apiError} />

      <div className="overflow-x-auto rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full min-w-[880px] text-left text-xs">
          <thead className="border-b border-slate-800 bg-slate-800/60 text-[11px] uppercase tracking-wide text-slate-400">
            <tr>
              <th className="px-3 py-2.5 font-medium">Dòng hóa đơn</th>
              <th className="px-3 py-2.5 font-medium">Dòng đơn đặt hàng (PO Line)</th>
              <th className="px-3 py-2.5 font-medium">Dòng nhập kho (GRN - 3 chiều)</th>
              <th className="w-32 px-3 py-2.5 text-right font-medium">Số lượng ghép</th>
              <th className="px-3 py-2.5 font-medium">Hạn mức PO Line</th>
              <th className="w-12 px-2 py-2.5 text-center font-medium">Xóa</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800">
            {rows.map((row) => {
              const selectedPoEntry = row.po_line_id ? poLineOptions.get(row.po_line_id) : undefined;
              const grnChoices = row.po_line_id ? grnLinesByPoLineId.get(row.po_line_id) ?? [] : [];
              const draftTotalForPoLine = row.po_line_id ? allocatedByPoLine.get(row.po_line_id) ?? 0 : 0;
              const poAvailable = selectedPoEntry?.line.capacity
                ? Number(selectedPoEntry.line.capacity.available_qty)
                : undefined;
              const willExceedLocally =
                poAvailable !== undefined && draftTotalForPoLine > poAvailable + 1e-6;

              return (
                <tr key={row.key} className="align-top hover:bg-slate-800/20">
                  <td className="px-3 py-2.5">
                    <select
                      value={row.invoice_line_id}
                      onChange={(e) => updateRow(row.key, { invoice_line_id: e.target.value })}
                      className="w-full rounded-lg border border-slate-700 bg-slate-950 px-2 py-1.5 text-xs text-white"
                    >
                      <option value="">-- Chọn dòng HĐ --</option>
                      {invoiceLines.map((line) => (
                        <option key={line.id} value={line.id}>
                          #{line.line_no} · {line.item_code} (SL còn: {getLineUnmatchedQty(line)})
                        </option>
                      ))}
                    </select>
                  </td>

                  <td className="px-3 py-2.5">
                    <select
                      value={row.po_line_id}
                      onChange={(e) =>
                        updateRow(row.key, { po_line_id: e.target.value, grn_line_id: '' })
                      }
                      className="w-full rounded-lg border border-slate-700 bg-slate-950 px-2 py-1.5 text-xs text-white"
                    >
                      <option value="">-- Chọn dòng PO --</option>
                      {Array.from(poLineOptions.values()).map(({ poNumber, line }) => (
                        <option key={line.id} value={line.id}>
                          {poNumber} · #{line.line_no} {line.item_code}
                          {line.capacity ? ` (còn ${line.capacity.available_qty})` : ''}
                        </option>
                      ))}
                    </select>
                  </td>

                  <td className="px-3 py-2.5">
                    <select
                      value={row.grn_line_id}
                      onChange={(e) => updateRow(row.key, { grn_line_id: e.target.value })}
                      disabled={!row.po_line_id || grnChoices.length === 0}
                      className="w-full rounded-lg border border-slate-700 bg-slate-950 px-2 py-1.5 text-xs text-white disabled:opacity-50"
                    >
                      <option value="">
                        {grnChoices.length === 0 ? 'Không có GRN (2 chiều)' : '-- Chọn GRN (3 chiều) --'}
                      </option>
                      {grnChoices.map((g) => (
                        <option key={g.id} value={g.id}>
                          {g.grnNumber} (nhận: {g.receivedQty})
                        </option>
                      ))}
                    </select>
                  </td>

                  <td className="px-3 py-2.5">
                    <input
                      type="number"
                      step="0.0001"
                      min="0.0001"
                      value={row.qty}
                      onChange={(e) => updateRow(row.key, { qty: e.target.value })}
                      placeholder="0.0000"
                      className={`w-full rounded-lg border bg-slate-950 px-2 py-1.5 text-right font-mono text-xs text-white ${
                        willExceedLocally ? 'border-rose-500' : 'border-slate-700'
                      }`}
                    />
                    {willExceedLocally && (
                      <div className="mt-1 text-[10px] text-rose-400">
                        Vượt capacity ({poAvailable})
                      </div>
                    )}
                  </td>

                  <td className="px-3 py-2.5">
                    {selectedPoEntry?.line.capacity ? (
                      <PoLineCapacityBar
                        orderedQty={selectedPoEntry.line.capacity.ordered_qty}
                        allocatedQty={selectedPoEntry.line.capacity.allocated_qty}
                        reservedQty={selectedPoEntry.line.capacity.reserved_qty}
                        availableQty={selectedPoEntry.line.capacity.available_qty}
                        receivedQty={selectedPoEntry.line.capacity.received_qty}
                      />
                    ) : (
                      <span className="text-[11px] text-slate-500">
                        {poListQuery.isLoading ? 'Đang tải PO...' : 'Chọn dòng PO để xem'}
                      </span>
                    )}
                  </td>

                  <td className="px-2 py-2.5 text-center">
                    <button
                      type="button"
                      disabled={rows.length === 1}
                      onClick={() => setRows((prev) => prev.filter((r) => r.key !== row.key))}
                      className="rounded-lg p-1.5 text-slate-400 hover:bg-rose-500/15 hover:text-rose-400 disabled:opacity-30"
                      title="Xóa dòng"
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="text-xs text-slate-400">
          {invoiceLines.map((l) => {
            const used = allocatedByInvoiceLine.get(l.id) ?? 0;
            const max = getLineUnmatchedQty(l);
            return (
              <span key={l.id} className="mr-4 inline-block font-mono">
                HĐ#{l.line_no}:{' '}
                <span className={used > max + 1e-6 ? 'font-semibold text-rose-400' : 'text-slate-200'}>
                  {used} / {max}
                </span>
              </span>
            );
          })}
        </div>

        <button
          type="submit"
          disabled={!canCreate || mutation.isPending}
          className="inline-flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-xs font-semibold text-white transition hover:bg-indigo-500 disabled:cursor-not-allowed disabled:opacity-50"
        >
          {mutation.isPending ? 'Đang giữ chỗ & tạo đề xuất...' : 'Tạo ghép thủ công (POST /api/matches)'}
        </button>
      </div>
    </form>
  );
}