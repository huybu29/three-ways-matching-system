'use client';

import { FormEvent, useCallback, useEffect, useState } from 'react';
import { Plus, X } from 'lucide-react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import {
  createGoodsReceipt,
  GoodsReceiptDto,
  listGoodsReceipts,
} from '@/lib/api/goodsReceipts';
import {
  getPurchaseOrder,
  listPurchaseOrders,
  PurchaseOrderDto,
} from '@/lib/api/purchaseOrders';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

const MAX_PAGES = 50;

async function fetchAllGrns(purchaseOrderId?: string): Promise<GoodsReceiptDto[]> {
  const all: GoodsReceiptDto[] = [];
  let cursor: string | undefined;
  let pages = 0;

  while (pages < MAX_PAGES) {
    const res = await listGoodsReceipts({
      purchase_order_id: purchaseOrderId || undefined,
      limit: 100,
      cursor,
    });
    all.push(...res.items);
    if (!res.next_cursor) break;
    cursor = res.next_cursor;
    pages += 1;
  }
  return all;
}

async function fetchAllPurchaseOrders(status?: string): Promise<PurchaseOrderDto[]> {
  const all: PurchaseOrderDto[] = [];
  let cursor: string | undefined;
  let pages = 0;

  while (pages < MAX_PAGES) {
    const res = await listPurchaseOrders({
      status,
      limit: 100,
      cursor,
    });
    all.push(...res.items);
    if (!res.next_cursor) break;
    cursor = res.next_cursor;
    pages += 1;
  }
  return all;
}

export default function GoodsReceiptsPage() {
  const { hasAnyRole } = useAuth();
  const canCreateGrn = hasAnyRole(['ADMIN', 'BUYER', 'MATCHER']);

  const [grns, setGrns] = useState<GoodsReceiptDto[]>([]);
  const [openOrders, setOpenOrders] = useState<PurchaseOrderDto[]>([]);
  const [allOrders, setAllOrders] = useState<PurchaseOrderDto[]>([]);
  const [poFilter, setPoFilter] = useState('');
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);

  const [modalOpen, setModalOpen] = useState(false);
  const [grnNumber, setGrnNumber] = useState('');
  const [selectedPoId, setSelectedPoId] = useState('');
  const [selectedPoDetail, setSelectedPoDetail] = useState<PurchaseOrderDto | null>(null);
  const [receivedDate, setReceivedDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [notes, setNotes] = useState('');
  const [qtyByLineId, setQtyByLineId] = useState<Record<string, string>>({});
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<ProblemDetailError | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    try {
      const [allGrns, poOpen, poAll] = await Promise.all([
        fetchAllGrns(poFilter || undefined),
        fetchAllPurchaseOrders('OPEN'),
        fetchAllPurchaseOrders(),
      ]);
      setGrns(allGrns);
      setOpenOrders(poOpen);
      setAllOrders(poAll);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setLoading(false);
    }
  }, [poFilter]);

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      fetchAllGrns(poFilter || undefined),
      fetchAllPurchaseOrders('OPEN'),
      fetchAllPurchaseOrders(),
    ])
      .then(([allGrns, poOpen, poAll]) => {
        if (cancelled) return;
        setGrns(allGrns);
        setOpenOrders(poOpen);
        setAllOrders(poAll);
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
  }, [poFilter]);

  async function handleSelectPo(poId: string) {
    setSelectedPoId(poId);
    setSelectedPoDetail(null);
    setQtyByLineId({});
    if (!poId) return;

    try {
      const detail = await getPurchaseOrder(poId);
      setSelectedPoDetail(detail);
      const initialQtys: Record<string, string> = {};
      detail.lines?.forEach((l) => {
        const remaining = Math.max(
          0,
          Number(l.ordered_qty) - Number(l.capacity?.received_qty ?? 0)
        );
        initialQtys[l.id] = remaining > 0 ? String(remaining) : '0';
      });
      setQtyByLineId(initialQtys);
    } catch (err) {
      if (isProblemDetailError(err)) setFormError(err);
    }
  }

  function openCreateModal() {
    setGrnNumber(`GRN-${new Date().getFullYear()}-${String(Date.now()).slice(-4)}`);
    setReceivedDate(new Date().toISOString().slice(0, 10));
    setNotes('');
    setFormError(null);
    setModalOpen(true);
    if (openOrders.length > 0) {
      handleSelectPo(openOrders[0].id);
    }
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!selectedPoDetail?.lines) return;
    setFormError(null);
    setSaving(true);

    const payloadLines = selectedPoDetail.lines
      .map((l) => ({
        po_line_id: l.id,
        received_qty: Number(qtyByLineId[l.id] || 0),
      }))
      .filter((item) => item.received_qty > 0);

    try {
      await createGoodsReceipt({
        grn_number: grnNumber.trim().toUpperCase(),
        purchase_order_id: selectedPoId,
        received_date: receivedDate,
        notes: notes.trim() || undefined,
        lines: payloadLines,
      });
      setModalOpen(false);
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setFormError(err);
    } finally {
      setSaving(false);
    }
  }

  const poNumberMap = new Map(allOrders.map((p) => [p.id, p.po_number]));

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Phiếu nhập kho (Goods Receipts)</h1>
          <p className="mt-1 text-sm text-slate-400">
            Ghi nhận số lượng hàng thực nhận theo từng dòng PO để phục vụ đối chiếu 3 chiều.
          </p>
        </div>

        {canCreateGrn && (
          <button
            type="button"
            onClick={openCreateModal}
            className="flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500"
          >
            <Plus className="h-4 w-4" />
            Tạo phiếu nhập kho
          </button>
        )}
      </div>

      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/60 p-4">
        <select
          value={poFilter}
          onChange={(e) => {
            setLoading(true);
            setPageError(null);
            setPoFilter(e.target.value);
          }}
          className="min-w-[240px] rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-200 outline-none"
        >
          <option value="">Tất cả đơn đặt hàng (PO)</option>
          {allOrders.map((po) => (
            <option key={po.id} value={po.id}>
              {po.po_number}
            </option>
          ))}
        </select>

        {!loading && (
          <span className="text-xs text-slate-400">
            Tổng cộng: <span className="font-semibold text-slate-200">{grns.length}</span> phiếu nhập kho
          </span>
        )}
      </div>

      <ApiErrorAlert error={pageError} onReloadResource={loadData} />

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="px-4 py-3">Số GRN</th>
              <th className="px-4 py-3">Thuộc PO</th>
              <th className="px-4 py-3">Ngày nhập kho</th>
              <th className="px-4 py-3">Ghi chú</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td colSpan={4} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách phiếu nhập kho...
                </td>
              </tr>
            ) : grns.length === 0 ? (
              <tr>
                <td colSpan={4} className="px-4 py-8 text-center text-slate-400">
                  Chưa có phiếu nhập kho nào.
                </td>
              </tr>
            ) : (
              grns.map((grn) => (
                <tr key={grn.id} className="hover:bg-slate-800/40">
                  <td className="px-4 py-3 font-mono text-xs font-semibold text-indigo-300">
                    {grn.grn_number}
                  </td>
                  <td className="px-4 py-3 font-mono text-xs text-slate-200">
                    {poNumberMap.get(grn.purchase_order_id) || grn.purchase_order_id}
                  </td>
                  <td className="px-4 py-3 text-slate-300">{grn.received_date}</td>
                  <td className="px-4 py-3 text-slate-400">{grn.notes || '—'}</td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="max-h-[90vh] w-full max-w-2xl overflow-y-auto rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">Tạo Phiếu nhập kho (GRN)</h2>
              <button
                type="button"
                onClick={() => setModalOpen(false)}
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="mt-4">
              <ApiErrorAlert error={formError} />
            </div>

            <form onSubmit={handleSubmit} className="mt-4 space-y-4">
              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Số GRN *</label>
                  <input
                    type="text"
                    required
                    value={grnNumber}
                    onChange={(e) => setGrnNumber(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white uppercase"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Ngày nhập kho *
                  </label>
                  <input
                    type="date"
                    required
                    value={receivedDate}
                    onChange={(e) => setReceivedDate(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                  />
                </div>
              </div>

              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">
                  Đơn đặt hàng (PO đang mở) *
                </label>
                <select
                  required
                  value={selectedPoId}
                  onChange={(e) => handleSelectPo(e.target.value)}
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                >
                  <option value="">-- Chọn PO --</option>
                  {openOrders.map((po) => (
                    <option key={po.id} value={po.id}>
                      {po.po_number} ({Number(po.total_amount).toLocaleString('vi-VN')} {po.currency})
                    </option>
                  ))}
                </select>
              </div>

              {selectedPoDetail?.lines && (
                <div className="overflow-hidden rounded-lg border border-slate-800">
                  <table className="w-full text-left text-xs">
                    <thead className="border-b border-slate-800 bg-slate-950 text-slate-400">
                      <tr>
                        <th className="px-3 py-2">Mã hàng</th>
                        <th className="px-3 py-2 text-right">SL Đặt</th>
                        <th className="px-3 py-2 text-right">Đã nhận</th>
                        <th className="px-3 py-2 text-right">SL Nhập đợt này *</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-800">
                      {selectedPoDetail.lines.map((line) => (
                        <tr key={line.id}>
                          <td className="px-3 py-2 font-mono font-semibold text-white">
                            {line.item_code}
                          </td>
                          <td className="px-3 py-2 text-right font-mono text-slate-300">
                            {Number(line.ordered_qty).toLocaleString('vi-VN')}
                          </td>
                          <td className="px-3 py-2 text-right font-mono text-slate-300">
                            {Number(line.capacity?.received_qty ?? 0).toLocaleString('vi-VN')}
                          </td>
                          <td className="px-3 py-2 text-right">
                            <input
                              type="number"
                              step="0.0001"
                              min="0"
                              value={qtyByLineId[line.id] ?? '0'}
                              onChange={(e) =>
                                setQtyByLineId((prev) => ({
                                  ...prev,
                                  [line.id]: e.target.value,
                                }))
                              }
                              className="w-28 rounded border border-slate-700 bg-slate-950 px-2 py-1 text-right font-mono text-white"
                            />
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">Ghi chú</label>
                <input
                  type="text"
                  value={notes}
                  onChange={(e) => setNotes(e.target.value)}
                  placeholder="Biên bản giao nhận, tình trạng hàng..."
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                />
              </div>

              <div className="flex justify-end gap-3 border-t border-slate-800 pt-4">
                <button
                  type="button"
                  onClick={() => setModalOpen(false)}
                  className="rounded-lg border border-slate-700 px-4 py-2 text-sm text-slate-300 hover:bg-slate-800"
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500 disabled:opacity-50"
                >
                  {saving ? 'Đang lưu GRN...' : 'Xác nhận nhập kho'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}