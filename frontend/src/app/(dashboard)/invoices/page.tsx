'use client';

import { FormEvent, useCallback, useEffect, useState } from 'react';
import { Ban, Plus, Trash2, X } from 'lucide-react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import {
  createInvoice,
  getInvoice,
  InvoiceDto,
  InvoiceStatus,
  listInvoices,
  voidInvoice,
} from '@/lib/api/invoices';
import {
  getPurchaseOrder,
  listPurchaseOrders,
  PurchaseOrderDto,
} from '@/lib/api/purchaseOrders';
import { listSuppliers, SupplierDto } from '@/lib/api/suppliers';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

interface DraftInvoiceLine {
  po_line_id: string;
  item_code: string;
  description: string;
  qty: string;
  unit_price: string;
  vat_rate: string;
}

const STATUS_BADGE: Record<InvoiceStatus, string> = {
  RECEIVED: 'bg-sky-500/15 text-sky-300',
  MATCHED: 'bg-indigo-500/20 text-indigo-300',
  EXCEPTION: 'bg-amber-500/20 text-amber-300',
  APPROVED: 'bg-emerald-500/15 text-emerald-300',
  POSTED: 'bg-purple-500/20 text-purple-300',
  VOID: 'bg-slate-800 text-slate-400',
};

export default function InvoicesPage() {
  const { hasAnyRole } = useAuth();
  const canManageInvoice = hasAnyRole(['ADMIN', 'ACCOUNTANT']);

  const [invoices, setInvoices] = useState<InvoiceDto[]>([]);
  const [suppliers, setSuppliers] = useState<SupplierDto[]>([]);
  const [orders, setOrders] = useState<PurchaseOrderDto[]>([]);
  const [statusFilter, setStatusFilter] = useState<InvoiceStatus | ''>('');
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);

  const [createOpen, setCreateOpen] = useState(false);
  const [supplierId, setSupplierId] = useState('');
  const [purchaseOrderId, setPurchaseOrderId] = useState('');
  const [poLinesForSelect, setPoLinesForSelect] = useState<PurchaseOrderDto['lines']>([]);
  const [invoiceSeries, setInvoiceSeries] = useState('1C26TAA');
  const [invoiceNumber, setInvoiceNumber] = useState('');
  const [issueDate, setIssueDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [currency, setCurrency] = useState<'VND' | 'USD'>('VND');
  const [lines, setLines] = useState<DraftInvoiceLine[]>([
    { po_line_id: '', item_code: 'ITEM-01', description: '', qty: '10', unit_price: '100000', vat_rate: '0.10' },
  ]);
  const [saving, setSaving] = useState(false);
  const [createError, setCreateError] = useState<ProblemDetailError | null>(null);

  const [voidTarget, setVoidTarget] = useState<InvoiceDto | null>(null);
  const [voidReason, setVoidReason] = useState('');
  const [voiding, setVoiding] = useState(false);
  const [voidError, setVoidError] = useState<ProblemDetailError | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    try {
      const [invRes, supRes, poRes] = await Promise.all([
        listInvoices({ status: statusFilter || undefined, limit: 30 }),
        listSuppliers({ limit: 100 }),
        listPurchaseOrders({ limit: 100 }),
      ]);
      setInvoices(invRes.items);
      setSuppliers(supRes.items);
      setOrders(poRes.items);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    } finally {
      setLoading(false);
    }
  }, [statusFilter]);

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      listInvoices({ status: statusFilter || undefined, limit: 30 }),
      listSuppliers({ limit: 100 }),
      listPurchaseOrders({ limit: 100 }),
    ])
      .then(([invRes, supRes, poRes]) => {
        if (cancelled) return;
        setInvoices(invRes.items);
        setSuppliers(supRes.items);
        setOrders(poRes.items);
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

  async function handleSelectPoForInvoice(poId: string) {
    setPurchaseOrderId(poId);
    setPoLinesForSelect([]);
    if (!poId) return;

    try {
      const poDetail = await getPurchaseOrder(poId);
      setSupplierId(poDetail.supplier_id);
      setCurrency(poDetail.currency);
      setPoLinesForSelect(poDetail.lines || []);
      if (poDetail.lines && poDetail.lines.length > 0) {
        setLines(
          poDetail.lines.map((l) => ({
            po_line_id: l.id,
            item_code: l.item_code,
            description: l.description || '',
            qty: String(l.ordered_qty),
            unit_price: String(l.unit_price),
            vat_rate: String(l.vat_rate),
          }))
        );
      }
    } catch (err) {
      if (isProblemDetailError(err)) setCreateError(err);
    }
  }

  function openCreateModal() {
    setSupplierId(suppliers[0]?.id || '');
    setPurchaseOrderId('');
    setPoLinesForSelect([]);
    setInvoiceSeries('1C26TAA');
    setInvoiceNumber(String(Date.now()).slice(-7));
    setIssueDate(new Date().toISOString().slice(0, 10));
    setCurrency('VND');
    setLines([
      { po_line_id: '', item_code: 'ITEM-01', description: '', qty: '10', unit_price: '100000', vat_rate: '0.10' },
    ]);
    setCreateError(null);
    setCreateOpen(true);
  }

  const calculatedTotals = lines.reduce(
    (acc, l) => {
      const sub = (Number(l.qty) || 0) * (Number(l.unit_price) || 0);
      const vat = sub * (Number(l.vat_rate) || 0);
      return {
        subtotal: acc.subtotal + sub,
        vat: acc.vat + vat,
        total: acc.total + sub + vat,
      };
    },
    { subtotal: 0, vat: 0, total: 0 }
  );

  async function handleCreateSubmit(e: FormEvent) {
    e.preventDefault();
    setCreateError(null);
    setSaving(true);

    try {
      await createInvoice({
        supplier_id: supplierId,
        purchase_order_id: purchaseOrderId || null,
        invoice_series: invoiceSeries.trim().toUpperCase(),
        invoice_number: invoiceNumber.trim(),
        issue_date: issueDate,
        currency,
        subtotal: Number(calculatedTotals.subtotal.toFixed(4)),
        vat_amount: Number(calculatedTotals.vat.toFixed(4)),
        total: Number(calculatedTotals.total.toFixed(4)),
        lines: lines.map((l, idx) => ({
          line_no: idx + 1,
          po_line_id: l.po_line_id || null,
          item_code: l.item_code.trim().toUpperCase(),
          description: l.description.trim() || undefined,
          qty: Number(l.qty),
          unit_price: Number(l.unit_price),
          vat_rate: Number(l.vat_rate),
        })),
      });
      setCreateOpen(false);
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setCreateError(err);
    } finally {
      setSaving(false);
    }
  }

  async function openVoidModal(invoiceId: string) {
    setVoidError(null);
    setVoidReason('');
    try {
      const fresh = await getInvoice(invoiceId);
      setVoidTarget(fresh);
    } catch (err) {
      if (isProblemDetailError(err)) setPageError(err);
    }
  }

  async function handleVoidSubmit(e: FormEvent) {
    e.preventDefault();
    if (!voidTarget) return;
    setVoidError(null);
    setVoiding(true);
    try {
      await voidInvoice(voidTarget.id, voidReason.trim());
      setVoidTarget(null);
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) setVoidError(err);
    } finally {
      setVoiding(false);
    }
  }

  const supplierMap = new Map(suppliers.map((s) => [s.id, `${s.code} - ${s.name}`]));

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Hóa đơn GTGT (Invoices)</h1>
          <p className="mt-1 text-sm text-slate-400">
            Tiếp nhận hóa đơn nhà cung cấp, chống trùng (MST + Ký hiệu + Số hóa đơn) và hủy hóa đơn với khóa lạc quan If-Match.
          </p>
        </div>

        {canManageInvoice && (
          <button
            type="button"
            onClick={openCreateModal}
            className="flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500"
          >
            <Plus className="h-4 w-4" />
            Nhập hóa đơn mới
          </button>
        )}
      </div>

      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/60 p-4">
        <select
          value={statusFilter}
          onChange={(e) => {
            setLoading(true);
            setPageError(null);
            setStatusFilter(e.target.value as InvoiceStatus | '');
          }}
          className="rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-slate-200 outline-none"
        >
          <option value="">Tất cả trạng thái</option>
          <option value="RECEIVED">RECEIVED (Mới nhận)</option>
          <option value="MATCHED">MATCHED (Đã khớp)</option>
          <option value="EXCEPTION">EXCEPTION (Ngoại lệ)</option>
          <option value="APPROVED">APPROVED (Đã duyệt)</option>
          <option value="POSTED">POSTED (Đã hạch toán)</option>
          <option value="VOID">VOID (Đã hủy)</option>
        </select>
      </div>

      <ApiErrorAlert error={pageError} onReloadResource={loadData} />

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="px-4 py-3">Ký hiệu - Số HĐ</th>
              <th className="px-4 py-3">Nhà cung cấp</th>
              <th className="px-4 py-3">Ngày lập</th>
              <th className="px-4 py-3 text-right">Tổng thanh toán</th>
              <th className="px-4 py-3 text-center">Trạng thái</th>
              {canManageInvoice && <th className="px-4 py-3 text-right">Thao tác</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td colSpan={6} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách hóa đơn...
                </td>
              </tr>
            ) : invoices.length === 0 ? (
              <tr>
                <td colSpan={6} className="px-4 py-8 text-center text-slate-400">
                  Chưa có hóa đơn nào.
                </td>
              </tr>
            ) : (
              invoices.map((inv) => (
                <tr key={inv.id} className="hover:bg-slate-800/40">
                  <td className="px-4 py-3 font-mono text-xs font-semibold text-indigo-300">
                    {inv.invoice_series}-{inv.invoice_number}
                  </td>
                  <td className="px-4 py-3 text-slate-200">
                    {supplierMap.get(inv.supplier_id) || inv.supplier_id}
                  </td>
                  <td className="px-4 py-3 text-slate-300">{inv.issue_date}</td>
                  <td className="px-4 py-3 text-right font-mono text-white">
                    {Number(inv.total).toLocaleString('vi-VN')} {inv.currency}
                  </td>
                  <td className="px-4 py-3 text-center">
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${STATUS_BADGE[inv.status]}`}
                    >
                      {inv.status}
                    </span>
                  </td>
                  {canManageInvoice && (
                    <td className="px-4 py-3 text-right">
                      {inv.status !== 'VOID' && inv.status !== 'POSTED' && (
                        <button
                          type="button"
                          onClick={() => openVoidModal(inv.id)}
                          className="inline-flex items-center gap-1 rounded-lg border border-slate-700 bg-slate-800/80 px-2.5 py-1 text-xs text-rose-300 hover:border-rose-500/50 hover:bg-rose-950/30"
                        >
                          <Ban className="h-3.5 w-3.5" />
                          Hủy (Void)
                        </button>
                      )}
                    </td>
                  )}
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {/* Modal tạo hóa đơn */}
      {createOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="max-h-[92vh] w-full max-w-4xl overflow-y-auto rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">Nhập Hóa đơn GTGT mới</h2>
              <button
                type="button"
                onClick={() => setCreateOpen(false)}
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="mt-4">
              <ApiErrorAlert error={createError} />
            </div>

            <form onSubmit={handleCreateSubmit} className="mt-4 space-y-4">
              <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Liên kết Đơn đặt hàng (PO - tùy chọn)
                  </label>
                  <select
                    value={purchaseOrderId}
                    onChange={(e) => handleSelectPoForInvoice(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                  >
                    <option value="">-- Hóa đơn không kèm PO (sẽ sinh ngoại lệ MISSING_PO) --</option>
                    {orders.map((po) => (
                      <option key={po.id} value={po.id}>
                        {po.po_number} ({Number(po.total_amount).toLocaleString('vi-VN')} {po.currency})
                      </option>
                    ))}
                  </select>
                </div>

                <div>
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
                        {s.code} - {s.name} (MST: {s.tax_code})
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Ký hiệu HĐ *</label>
                  <input
                    type="text"
                    required
                    value={invoiceSeries}
                    onChange={(e) => setInvoiceSeries(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white uppercase"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Số hóa đơn *</label>
                  <input
                    type="text"
                    required
                    value={invoiceNumber}
                    onChange={(e) => setInvoiceNumber(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">Ngày hóa đơn *</label>
                  <input
                    type="date"
                    required
                    value={issueDate}
                    onChange={(e) => setIssueDate(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white"
                  />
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

              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-semibold uppercase text-slate-400">
                    Chi tiết dòng hóa đơn
                  </span>
                  <button
                    type="button"
                    onClick={() =>
                      setLines((prev) => [
                        ...prev,
                        {
                          po_line_id: '',
                          item_code: `ITEM-0${prev.length + 1}`,
                          description: '',
                          qty: '1',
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
                    {poLinesForSelect && poLinesForSelect.length > 0 && (
                      <div className="col-span-3">
                        <label className="mb-1 block text-[11px] text-slate-400">Dòng PO</label>
                        <select
                          value={line.po_line_id}
                          onChange={(e) => {
                            const next = [...lines];
                            next[index].po_line_id = e.target.value;
                            const found = poLinesForSelect.find((pl) => pl.id === e.target.value);
                            if (found) {
                              next[index].item_code = found.item_code;
                              next[index].unit_price = String(found.unit_price);
                              next[index].vat_rate = String(found.vat_rate);
                            }
                            setLines(next);
                          }}
                          className="w-full rounded border border-slate-700 bg-slate-900 px-2 py-1.5 text-xs text-white"
                        >
                          <option value="">-- Không gắn --</option>
                          {poLinesForSelect.map((pl) => (
                            <option key={pl.id} value={pl.id}>
                              #{pl.line_no} {pl.item_code}
                            </option>
                          ))}
                        </select>
                      </div>
                    )}

                    <div className={poLinesForSelect && poLinesForSelect.length > 0 ? 'col-span-2' : 'col-span-3'}>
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

                    <div className={poLinesForSelect && poLinesForSelect.length > 0 ? 'col-span-2' : 'col-span-4'}>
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
                        value={line.qty}
                        onChange={(e) => {
                          const next = [...lines];
                          next[index].qty = e.target.value;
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

              <div className="flex flex-wrap justify-end gap-6 rounded-lg border border-slate-800 bg-slate-950/80 px-4 py-3 text-xs font-mono">
                <div>
                  Tiền hàng: <span className="text-white">{calculatedTotals.subtotal.toLocaleString('vi-VN')}</span>
                </div>
                <div>
                  Thuế VAT: <span className="text-white">{calculatedTotals.vat.toLocaleString('vi-VN')}</span>
                </div>
                <div className="font-semibold text-indigo-300">
                  Tổng cộng: {calculatedTotals.total.toLocaleString('vi-VN')} {currency}
                </div>
              </div>

              <div className="flex justify-end gap-3 border-t border-slate-800 pt-4">
                <button
                  type="button"
                  onClick={() => setCreateOpen(false)}
                  className="rounded-lg border border-slate-700 px-4 py-2 text-sm text-slate-300 hover:bg-slate-800"
                >
                  Hủy
                </button>
                <button
                  type="submit"
                  disabled={saving}
                  className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white hover:bg-indigo-500 disabled:opacity-50"
                >
                  {saving ? 'Đang gửi hóa đơn...' : 'Lưu hóa đơn'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal Hủy (Void) Hóa đơn với If-Match */}
      {voidTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="w-full max-w-md rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">
                Hủy hóa đơn {voidTarget.invoice_series}-{voidTarget.invoice_number}
              </h2>
              <button
                type="button"
                onClick={() => setVoidTarget(null)}
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="mt-4">
              <ApiErrorAlert
                error={voidError}
                onReloadResource={() => openVoidModal(voidTarget.id)}
              />
            </div>

            <form onSubmit={handleVoidSubmit} className="mt-4 space-y-4">
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">
                  Lý do hủy hóa đơn *
                </label>
                <textarea
                  required
                  rows={3}
                  value={voidReason}
                  onChange={(e) => setVoidReason(e.target.value)}
                  placeholder="VD: Sai thuế suất VAT, nhà cung cấp xuất lại hóa đơn điều chỉnh..."
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
                />
              </div>

              <div className="flex justify-end gap-3 border-t border-slate-800 pt-4">
                <button
                  type="button"
                  onClick={() => setVoidTarget(null)}
                  className="rounded-lg border border-slate-700 px-4 py-2 text-sm text-slate-300 hover:bg-slate-800"
                >
                  Đóng
                </button>
                <button
                  type="submit"
                  disabled={voiding}
                  className="rounded-lg bg-rose-600 px-4 py-2 text-sm font-semibold text-white hover:bg-rose-500 disabled:opacity-50"
                >
                  {voiding ? 'Đang hủy...' : 'Xác nhận Void'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}