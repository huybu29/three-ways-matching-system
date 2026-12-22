'use client';

import { FormEvent, Fragment, useCallback, useEffect, useState } from 'react';
import { ChevronDown, ChevronRight, Lock, Plus, Trash2, X } from 'lucide-react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { PoLineCapacityBar } from '@/components/po/PoLineCapacityBar';
import {
  closePurchaseOrder,
  createPurchaseOrder,
  getPurchaseOrder,
  listPurchaseOrders,
  PoStatus,
  PurchaseOrderDto,
} from '@/lib/api/purchaseOrders';
import { listSuppliers, SupplierDto } from '@/lib/api/suppliers';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

interface DraftPoLine {
  item_code: string;
  description: string;
  ordered_qty: string;
  unit_price: string;
  vat_rate: string;
}

export default function PurchaseOrdersPage() {
  const { hasAnyRole } = useAuth();
  const canWritePo = hasAnyRole(['ADMIN', 'MATCHER']);

  const [orders, setOrders] = useState<PurchaseOrderDto[]>([]);
  const [suppliers, setSuppliers] = useState<SupplierDto[]>([]);
  const [statusFilter, setStatusFilter] = useState<PoStatus | ''>('');
  const [poSearch, setPoSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);

  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [poDetails, setPoDetails] = useState<Record<string, PurchaseOrderDto>>({});

  const [modalOpen, setModalOpen] = useState(false);
  const [poNumber, setPoNumber] = useState('');
  const [supplierId, setSupplierId] = useState('');
  const [orderDate, setOrderDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [currency, setCurrency] = useState<'VND' | 'USD'>('VND');
  const [lines, setLines] = useState<DraftPoLine[]>([
    { item_code: 'ITEM-01', description: '', ordered_qty: '10', unit_price: '100000', vat_rate: '0.10' },
  ]);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<ProblemDetailError | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    try {
      const [poRes, supRes] = await Promise.all([
        listPurchaseOrders({
          status: statusFilter || undefined,
          po_number: poSearch.trim() || undefined,
          limit: 30,
        }),
        listSuppliers({ limit: 100 }),
      ]);
      setOrders(poRes.items);
      setSuppliers(supRes.items);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setLoading(false);
    }
  }, [statusFilter, poSearch]);

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      listPurchaseOrders({
        status: statusFilter || undefined,
        po_number: poSearch.trim() || undefined,
        limit: 30,
      }),
      listSuppliers({ limit: 100 }),
    ])
      .then(([poRes, supRes]) => {
        if (cancelled) return;
        setOrders(poRes.items);
        setSuppliers(supRes.items);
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
  }, [statusFilter, poSearch]);

  async function toggleExpand(poId: string) {
    if (expandedId === poId) {
      setExpandedId(null);
      return;
    }
    setExpandedId(poId);
    try {
      const detail = await getPurchaseOrder(poId);
      setPoDetails((prev) => ({ ...prev, [poId]: detail }));
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    }
  }

  async function handleClosePo(poId: string) {
    setPageError(null);
    try {
      const updated = await closePurchaseOrder(poId);
      setPoDetails((prev) => ({ ...prev, [poId]: updated }));
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    }
  }

  function openCreateModal() {
    setPoNumber(`PO-${new Date().getFullYear()}-${String(Date.now()).slice(-4)}`);
    setSupplierId(suppliers[0]?.id || '');
    setOrderDate(new Date().toISOString().slice(0, 10));
    setCurrency('VND');
    setLines([
      { item_code: 'ITEM-01', description: '', ordered_qty: '10', unit_price: '100000', vat_rate: '0.10' },
    ]);
    setFormError(null);
    setModalOpen(true);
  }

  async function handleCreateSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    setSaving(true);
    try {
      await createPurchaseOrder({
        po_number: poNumber.trim().toUpperCase(),
        supplier_id: supplierId,
        order_date: orderDate,
        currency,
        lines: lines.map((line, idx) => ({
          line_no: idx + 1,
          item_code: line.item_code.trim().toUpperCase(),
          description: line.description.trim() || undefined,
          ordered_qty: Number(line.ordered_qty),
          unit_price: Number(line.unit_price),
          vat_rate: Number(line.vat_rate),
        })),
      });
      setModalOpen(false);
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setFormError(err);
    } finally {
      setSaving(false);
    }
  }

  const supplierMap = new Map(suppliers.map((s) => [s.id, `${s.code} - ${s.name}`]));

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Đơn đặt hàng (Purchase Orders)</h1>
          <p className="mt-1 text-sm text-slate-400">
            Theo dõi trạng thái PO và thanh tiến trình hạn mức (Allocated / Reserved / Còn lại) trên từng dòng hàng.
          </p>
        </div>

        {canWritePo && (
          <button
            type="button"
            onClick={openCreateModal}
            className="flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500"
          >
            <Plus className="h-4 w-4" />
            Tạo PO mới
          </button>
        )}
      </div>

      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/60 p-4">
        <input
          type="text"
          value={poSearch}
          onChange={(e) => {
            setLoading(true);
            setPageError(null);
            setPoSearch(e.target.value);
          }}
          placeholder="Tìm theo số PO..."
          className="min-w-[220px] rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
        />
        <select
          value={statusFilter}
          onChange={(e) => {
            setLoading(true);
            setPageError(null);
            setStatusFilter(e.target.value as PoStatus | '');
          }}
          className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-200 outline-none"
        >
          <option value="">Tất cả trạng thái</option>
          <option value="OPEN">OPEN (Đang mở)</option>
          <option value="CLOSED">CLOSED (Đã đóng)</option>
        </select>
        <button
          type="button"
          onClick={loadData}
          className="rounded-lg bg-slate-800 px-4 py-2 text-sm font-medium text-slate-200 hover:bg-slate-700"
        >
          Lọc dữ liệu
        </button>
      </div>

      <ApiErrorAlert error={pageError} onReloadResource={loadData} />

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="w-10 px-3 py-3" />
              <th className="px-4 py-3">Số PO</th>
              <th className="px-4 py-3">Nhà cung cấp</th>
              <th className="px-4 py-3">Ngày đặt</th>
              <th className="px-4 py-3 text-right">Tổng tiền</th>
              <th className="px-4 py-3 text-center">Trạng thái</th>
              {canWritePo && <th className="px-4 py-3 text-right">Thao tác</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td colSpan={7} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách đơn đặt hàng...
                </td>
              </tr>
            ) : orders.length === 0 ? (
              <tr>
                <td colSpan={7} className="px-4 py-8 text-center text-slate-400">
                  Chưa có đơn đặt hàng nào.
                </td>
              </tr>
            ) : (
              orders.map((po) => {
                const isExpanded = expandedId === po.id;
                const detail = poDetails[po.id];
                return (
                  <Fragment key={po.id}>
                    <tr
                      key={po.id}
                      onClick={() => toggleExpand(po.id)}
                      className="cursor-pointer hover:bg-slate-800/40"
                    >
                      <td className="px-3 py-3 text-slate-400">
                        {isExpanded ? (
                          <ChevronDown className="h-4 w-4" />
                        ) : (
                          <ChevronRight className="h-4 w-4" />
                        )}
                      </td>
                      <td className="px-4 py-3 font-mono text-xs font-semibold text-indigo-300">
                        {po.po_number}
                      </td>
                      <td className="px-4 py-3 text-slate-200">
                        {supplierMap.get(po.supplier_id) || po.supplier_id}
                      </td>
                      <td className="px-4 py-3 text-slate-300">{po.order_date}</td>
                      <td className="px-4 py-3 text-right font-mono text-white">
                        {Number(po.total_amount).toLocaleString('vi-VN')} {po.currency}
                      </td>
                      <td className="px-4 py-3 text-center">
                        <span
                          className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${
                            po.status === 'OPEN'
                              ? 'bg-emerald-500/15 text-emerald-300'
                              : 'bg-slate-800 text-slate-400'
                          }`}
                        >
                          {po.status}
                        </span>
                      </td>
                      {canWritePo && (
                        <td
                          className="px-4 py-3 text-right"
                          onClick={(e) => e.stopPropagation()}
                        >
                          {po.status === 'OPEN' && (
                            <button
                              type="button"
                              onClick={() => handleClosePo(po.id)}
                              className="inline-flex items-center gap-1 rounded-lg border border-slate-700 bg-slate-800/80 px-2.5 py-1 text-xs text-slate-300 hover:border-amber-500/50 hover:text-amber-200"
                            >
                              <Lock className="h-3 w-3" />
                              Đóng PO
                            </button>
                          )}
                        </td>
                      )}
                    </tr>

                    {isExpanded && (
                      <tr key={`${po.id}-lines`} className="bg-slate-950/70">
                        <td colSpan={7} className="px-6 py-4">
                          <div className="mb-2 text-xs font-semibold uppercase tracking-wider text-slate-400">
                            Chi tiết dòng hàng & Hạn mức đối chiếu
                          </div>
                          {!detail?.lines ? (
                            <div className="text-xs text-slate-400">Đang tải chi tiết dòng PO...</div>
                          ) : (
                            <div className="overflow-x-auto rounded-lg border border-slate-800">
                              <table className="w-full text-left text-xs">
                                <thead className="border-b border-slate-800 bg-slate-900 text-slate-400">
                                  <tr>
                                    <th className="px-3 py-2">#</th>
                                    <th className="px-3 py-2">Mã hàng</th>
                                    <th className="px-3 py-2 text-right">SL Đặt</th>
                                    <th className="px-3 py-2 text-right">Đơn giá</th>
                                    <th className="px-3 py-2 text-right">VAT</th>
                                    <th className="px-3 py-2">Tiến trình hạn mức PO Line</th>
                                  </tr>
                                </thead>
                                <tbody className="divide-y divide-slate-800/70">
                                  {detail.lines.map((line) => (
                                    <tr key={line.id}>
                                      <td className="px-3 py-2.5 font-mono text-slate-400">
                                        {line.line_no}
                                      </td>
                                      <td className="px-3 py-2.5">
                                        <div className="font-mono font-semibold text-white">
                                          {line.item_code}
                                        </div>
                                        {line.description && (
                                          <div className="text-slate-400">{line.description}</div>
                                        )}
                                      </td>
                                      <td className="px-3 py-2.5 text-right font-mono text-slate-200">
                                        {Number(line.ordered_qty).toLocaleString('vi-VN')}
                                      </td>
                                      <td className="px-3 py-2.5 text-right font-mono text-slate-200">
                                        {Number(line.unit_price).toLocaleString('vi-VN')}
                                      </td>
                                      <td className="px-3 py-2.5 text-right font-mono text-slate-300">
                                        {(Number(line.vat_rate) * 100).toFixed(0)}%
                                      </td>
                                      <td className="px-3 py-2.5">
                                        <PoLineCapacityBar
                                          orderedQty={line.ordered_qty}
                                          allocatedQty={line.capacity?.allocated_qty ?? 0}
                                          reservedQty={line.capacity?.reserved_qty ?? 0}
                                          availableQty={line.capacity?.available_qty}
                                          receivedQty={line.capacity?.received_qty}
                                        />
                                      </td>
                                    </tr>
                                  ))}
                                </tbody>
                              </table>
                            </div>
                          )}
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })
            )}
          </tbody>
        </table>
      </div>

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="max-h-[92vh] w-full max-w-3xl overflow-y-auto rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">Tạo Đơn đặt hàng (PO) mới</h2>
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

            <form onSubmit={handleCreateSubmit} className="mt-4 space-y-4">
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Số PO *</label>
                  <input
                    type="text"
                    required
                    value={poNumber}
                    onChange={(e) => setPoNumber(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white uppercase"
                  />
                </div>
                <div className="sm:col-span-2">
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Nhà cung cấp *
                  </label>
                  <select
                    required
                    value={supplierId}
                    onChange={(e) => setSupplierId(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                  >
                    <option value="">-- Chọn nhà cung cấp --</option>
                    {suppliers.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.code} - {s.name}
                      </option>
                    ))}
                  </select>
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Tiền tệ</label>
                  <select
                    value={currency}
                    onChange={(e) => setCurrency(e.target.value as 'VND' | 'USD')}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                  >
                    <option value="VND">VND</option>
                    <option value="USD">USD</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">Ngày đặt hàng *</label>
                <input
                  type="date"
                  required
                  value={orderDate}
                  onChange={(e) => setOrderDate(e.target.value)}
                  className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                />
              </div>

              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase text-slate-400">
                    Danh sách dòng hàng
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      setLines((prev) => [
                        ...prev,
                        {
                          item_code: `ITEM-0${prev.length + 1}`,
                          description: '',
                          ordered_qty: '1',
                          unit_price: '100000',
                          vat_rate: '0.10',
                        },
                      ])
                    }
                    className="inline-flex items-center gap-1 rounded bg-slate-800 px-2.5 py-1 text-xs text-indigo-300 hover:bg-slate-700"
                  >
                    <Plus className="h-3.5 w-3.5" /> Thêm dòng
                  </button>
                </div>

                {lines.map((line, index) => (
                  <div
                    key={index}
                    className="grid grid-cols-12 items-end gap-2 rounded-lg border border-slate-800 bg-slate-950/60 p-3"
                  >
                    <div className="col-span-3">
                      <label className="mb-1 block text-[11px] text-slate-400">Mã hàng *</label>
                      <input
                        type="text"
                        required
                        value={line.item_code}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].item_code = e.target.value;
                          setLines(next);
                        }}
                        className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 font-mono text-xs text-white"
                      />
                    </div>
                    <div className="col-span-3">
                      <label className="mb-1 block text-[11px] text-slate-400">Mô tả</label>
                      <input
                        type="text"
                        value={line.description}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].description = e.target.value;
                          setLines(next);
                        }}
                        className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 text-xs text-white"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="mb-1 block text-[11px] text-slate-400">Số lượng *</label>
                      <input
                        type="number"
                        step="0.0001"
                        min="0.0001"
                        required
                        value={line.ordered_qty}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].ordered_qty = e.target.value;
                          setLines(next);
                        }}
                        className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 font-mono text-xs text-white"
                      />
                    </div>
                    <div className="col-span-2">
                      <label className="mb-1 block text-[11px] text-slate-400">Đơn giá *</label>
                      <input
                        type="number"
                        step="0.01"
                        min="0"
                        required
                        value={line.unit_price}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].unit_price = e.target.value;
                          setLines(next);
                        }}
                        className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 font-mono text-xs text-white"
                      />
                    </div>
                    <div className="col-span-1">
                      <label className="mb-1 block text-[11px] text-slate-400">VAT</label>
                      <input
                        type="number"
                        step="0.01"
                        min="0"
                        max="1"
                        required
                        value={line.vat_rate}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].vat_rate = e.target.value;
                          setLines(next);
                        }}
                        className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 font-mono text-xs text-white"
                      />
                    </div>
                    <div className="col-span-1 flex justify-end">
                      {lines.length > 1 && (
                        <button
                          type="button"
                          onClick={() => setLines((prev) => prev.filter((_, i) => i !== index))}
                          className="rounded p-1.5 text-slate-400 hover:bg-rose-950/50 hover:text-rose-400"
                        >
                          <Trash2 className="h-4 w-4" />
                        </button>
                      )}
                    </div>
                  </div>
                ))}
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
                  {saving ? 'Đang tạo PO...' : 'Lưu đơn đặt hàng'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}