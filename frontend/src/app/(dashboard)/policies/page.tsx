'use client';

import { FormEvent, useCallback, useEffect, useState } from 'react';
import { AlertTriangle, CheckCircle2, Pencil, Plus, RefreshCw, X } from 'lucide-react';
import {
  createPolicy,
  getPolicy,
  listPolicies,
  TolerancePolicyDto,
  updatePolicy,
} from '@/lib/api/policies';
import { listSuppliers, SupplierDto } from '@/lib/api/suppliers';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

export default function TolerancePoliciesPage() {
  const { hasAnyRole } = useAuth();
  const canManagePolicy = hasAnyRole(['ADMIN', 'ACCOUNTANT']);

  const [policies, setPolicies] = useState<TolerancePolicyDto[]>([]);
  const [suppliers, setSuppliers] = useState<SupplierDto[]>([]);
  const [activeOnly, setActiveOnly] = useState<boolean | undefined>(true);
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);

  const [modalOpen, setModalOpen] = useState(false);
  const [editingPolicy, setEditingPolicy] = useState<TolerancePolicyDto | null>(null);
  const [name, setName] = useState('');
  const [supplierId, setSupplierId] = useState('');
  const [itemCategory, setItemCategory] = useState('');
  const [minAmount, setMinAmount] = useState('');
  const [maxAmount, setMaxAmount] = useState('');
  const [qtyPct, setQtyPct] = useState('2.0000');
  const [pricePct, setPricePct] = useState('1.0000');
  const [amountAbs, setAmountAbs] = useState('10000.0000');
  const [requireGrn, setRequireGrn] = useState(true);
  const [isDefault, setIsDefault] = useState(false);
  const [active, setActive] = useState(true);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<ProblemDetailError | null>(null);

  const loadData = useCallback(async () => {
    setLoading(true);
    setPageError(null);
    try {
      const [policyRes, supplierRes] = await Promise.all([
        listPolicies({ active: activeOnly, limit: 50 }),
        listSuppliers({ limit: 100 }),
      ]);
      setPolicies(policyRes.items);
      setSuppliers(supplierRes.items);
    } catch (err) {
      if (isProblemDetailError(err)) {
        setPageError(err);
      }
    } finally {
      setLoading(false);
    }
  }, [activeOnly]);

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      listPolicies({ active: activeOnly, limit: 50 }),
      listSuppliers({ limit: 100 }),
    ])
      .then(([policyRes, supplierRes]) => {
        if (cancelled) return;
        setPolicies(policyRes.items);
        setSuppliers(supplierRes.items);
      })
      .catch((err) => {
        if (!cancelled && isProblemDetailError(err)) {
          setPageError(err);
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [activeOnly]);
  function openCreateModal() {
    setEditingPolicy(null);
    setName('');
    setSupplierId('');
    setItemCategory('');
    setMinAmount('');
    setMaxAmount('');
    setQtyPct('2.0000');
    setPricePct('1.0000');
    setAmountAbs('10000.0000');
    setRequireGrn(true);
    setIsDefault(false);
    setActive(true);
    setFormError(null);
    setModalOpen(true);
  }

  async function openEditModal(policyId: string) {
    setFormError(null);
    try {
      const fresh = await getPolicy(policyId);
      setEditingPolicy(fresh);
      setName(fresh.name);
      setSupplierId(fresh.supplier_id || '');
      setItemCategory(fresh.item_category || '');
      setMinAmount(fresh.min_amount || '');
      setMaxAmount(fresh.max_amount || '');
      setQtyPct(fresh.qty_tolerance_pct);
      setPricePct(fresh.price_tolerance_pct);
      setAmountAbs(fresh.amount_tolerance_abs);
      setRequireGrn(fresh.require_grn);
      setIsDefault(fresh.is_default);
      setActive(fresh.active);
      setModalOpen(true);
    } catch (err) {
      if (isProblemDetailError(err)) {
        setPageError(err);
      }
    }
  }

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    setSaving(true);

    const payload = {
      name: name.trim(),
      supplier_id: isDefault ? null : supplierId || null,
      item_category: isDefault ? null : itemCategory.trim() || null,
      min_amount: minAmount.trim() || null,
      max_amount: maxAmount.trim() || null,
      qty_tolerance_pct: qtyPct.trim(),
      price_tolerance_pct: pricePct.trim(),
      amount_tolerance_abs: amountAbs.trim() || '0',
      require_grn: requireGrn,
      is_default: isDefault,
      active,
    };

    try {
      if (editingPolicy) {
        await updatePolicy(editingPolicy.id, payload);
      } else {
        await createPolicy(payload);
      }
      setModalOpen(false);
      await loadData();
    } catch (err) {
      if (isProblemDetailError(err)) {
        setFormError(err);
      }
    } finally {
      setSaving(false);
    }
  }

  const supplierNameById = new Map(suppliers.map((s) => [s.id, `${s.code} - ${s.name}`]));

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Chính sách dung sai đối chiếu</h1>
          <p className="mt-1 text-sm text-slate-400">
            Cấu hình ngưỡng chênh lệch số lượng, đơn giá, thành tiền và yêu cầu phiếu nhập kho (2-way / 3-way).
          </p>
        </div>

        <div className="flex items-center gap-3">
          <select
            value={activeOnly === undefined ? 'all' : activeOnly ? 'active' : 'inactive'}
            onChange={(e) => {
              const val = e.target.value;
              setLoading(true);
              setPageError(null);
              setActiveOnly(val === 'all' ? undefined : val === 'active');
            }}
            className="rounded-lg border border-slate-700 bg-slate-900 px-3 py-2 text-sm text-slate-200 outline-none"
          >
            <option value="active">Đang áp dụng</option>
            <option value="inactive">Đã vô hiệu hóa</option>
            <option value="all">Tất cả trạng thái</option>
          </select>

          {canManagePolicy && (
            <button
              type="button"
              onClick={openCreateModal}
              className="flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white transition hover:bg-indigo-500"
            >
              <Plus className="h-4 w-4" />
              Thêm chính sách
            </button>
          )}
        </div>
      </div>

      {pageError && (
        <div className="rounded-xl border border-rose-500/40 bg-rose-950/25 p-4 text-sm text-rose-300">
          <span className="font-semibold">[{pageError.code}]</span> {pageError.detail}
        </div>
      )}

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="px-4 py-3">Tên chính sách</th>
              <th className="px-4 py-3">Phạm vi áp dụng</th>
              <th className="px-4 py-3 text-right">Dung sai SL</th>
              <th className="px-4 py-3 text-right">Dung sai Giá</th>
              <th className="px-4 py-3 text-right">Lệch tiền tối đa</th>
              <th className="px-4 py-3 text-center">Chế độ</th>
              <th className="px-4 py-3 text-center">Trạng thái</th>
              {canManagePolicy && <th className="px-4 py-3 text-right">Thao tác</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading ? (
              <tr>
                <td
                  colSpan={canManagePolicy ? 8 : 7}
                  className="px-4 py-8 text-center text-slate-400"
                >
                  Đang tải chính sách dung sai...
                </td>
              </tr>
            ) : policies.length === 0 ? (
              <tr>
                <td
                  colSpan={canManagePolicy ? 8 : 7}
                  className="px-4 py-8 text-center text-slate-400"
                >
                  Chưa có chính sách dung sai nào.
                </td>
              </tr>
            ) : (
              policies.map((p) => (
                <tr key={p.id} className="hover:bg-slate-800/40">
                  <td className="px-4 py-3">
                    <div className="font-medium text-white">{p.name}</div>
                    {p.is_default && (
                      <span className="mt-1 inline-flex items-center gap-1 rounded bg-emerald-500/15 px-2 py-0.5 text-[11px] font-semibold text-emerald-300">
                        <CheckCircle2 className="h-3 w-3" />
                        Mặc định toàn hệ thống
                      </span>
                    )}
                  </td>
                  <td className="px-4 py-3 text-xs text-slate-300">
                    {p.supplier_id
                      ? supplierNameById.get(p.supplier_id) || p.supplier_id
                      : 'Tất cả nhà cung cấp'}
                    {p.item_category && (
                      <div className="text-slate-400">Nhóm hàng: {p.item_category}</div>
                    )}
                  </td>
                  <td className="px-4 py-3 text-right font-mono text-slate-200">
                    {Number(p.qty_tolerance_pct).toFixed(2)}%
                  </td>
                  <td className="px-4 py-3 text-right font-mono text-slate-200">
                    {Number(p.price_tolerance_pct).toFixed(2)}%
                  </td>
                  <td className="px-4 py-3 text-right font-mono text-slate-200">
                    {Number(p.amount_tolerance_abs).toLocaleString('vi-VN')}
                  </td>
                  <td className="px-4 py-3 text-center">
                    <span
                      className={`rounded px-2 py-0.5 text-xs font-medium ${
                        p.require_grn
                          ? 'bg-indigo-500/20 text-indigo-300'
                          : 'bg-amber-500/20 text-amber-300'
                      }`}
                    >
                      {p.require_grn ? '3-Way (Cần GRN)' : '2-Way (Bỏ qua GRN)'}
                    </span>
                  </td>
                  <td className="px-4 py-3 text-center">
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-xs font-medium ${
                        p.active
                          ? 'bg-emerald-500/15 text-emerald-300'
                          : 'bg-slate-800 text-slate-400'
                      }`}
                    >
                      {p.active ? 'Hiệu lực' : 'Ngưng dùng'}
                    </span>
                  </td>
                  {canManagePolicy && (
                    <td className="px-4 py-3 text-right">
                      <button
                        type="button"
                        onClick={() => openEditModal(p.id)}
                        className="inline-flex items-center gap-1.5 rounded-lg border border-slate-700 bg-slate-800/80 px-2.5 py-1.5 text-xs font-medium text-slate-200 transition hover:border-indigo-500/50 hover:text-white"
                      >
                        <Pencil className="h-3.5 w-3.5" />
                        Sửa
                      </button>
                    </td>
                  )}
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="max-h-[90vh] w-full max-w-xl overflow-y-auto rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">
                {editingPolicy ? 'Cập nhật chính sách dung sai' : 'Tạo chính sách dung sai mới'}
              </h2>
              <button
                type="button"
                onClick={() => setModalOpen(false)}
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-800 hover:text-white"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            {formError && (
              <div className="mt-4 rounded-lg border border-rose-500/40 bg-rose-950/30 p-3 text-xs text-rose-200">
                <div className="flex items-center gap-2 font-semibold text-rose-400">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  <span>
                    [{formError.status} - {formError.code}] {formError.title}
                  </span>
                </div>
                <p className="mt-1">{formError.detail}</p>
                {formError.status === 412 && editingPolicy && (
                  <button
                    type="button"
                    onClick={() => openEditModal(editingPolicy.id)}
                    className="mt-2 inline-flex items-center gap-1.5 rounded bg-rose-500/20 px-2.5 py-1 font-medium text-rose-200 hover:bg-rose-500/30"
                  >
                    <RefreshCw className="h-3.5 w-3.5" />
                    Tải lại phiên bản mới nhất
                  </button>
                )}
              </div>
            )}

            <form onSubmit={handleSubmit} className="mt-4 space-y-4">
              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">
                  Tên chính sách *
                </label>
                <input
                  type="text"
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="VD: Dung sai nhóm thiết bị điện tử"
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
                />
              </div>

              <div className="flex flex-wrap gap-6 rounded-lg border border-slate-800 bg-slate-950/60 p-3">
                <label className="flex cursor-pointer items-center gap-2 text-xs text-slate-200">
                  <input
                    type="checkbox"
                    checked={isDefault}
                    onChange={(e) => {
                      setIsDefault(e.target.checked);
                      if (e.target.checked) {
                        setSupplierId('');
                        setItemCategory('');
                      }
                    }}
                    className="rounded border-slate-600 bg-slate-900 text-indigo-600"
                  />
                  Đặt làm chính sách mặc định toàn hệ thống
                </label>

                <label className="flex cursor-pointer items-center gap-2 text-xs text-slate-200">
                  <input
                    type="checkbox"
                    checked={requireGrn}
                    onChange={(e) => setRequireGrn(e.target.checked)}
                    className="rounded border-slate-600 bg-slate-900 text-indigo-600"
                  />
                  Bắt buộc có phiếu nhập kho (3-Way)
                </label>

                <label className="flex cursor-pointer items-center gap-2 text-xs text-slate-200">
                  <input
                    type="checkbox"
                    checked={active}
                    onChange={(e) => setActive(e.target.checked)}
                    className="rounded border-slate-600 bg-slate-900 text-indigo-600"
                  />
                  Đang hiệu lực
                </label>
              </div>

              {!isDefault && (
                <div className="grid grid-cols-2 gap-4">
                  <div>
                    <label className="mb-1 block text-xs font-medium text-slate-300">
                      Nhà cung cấp áp dụng
                    </label>
                    <select
                      value={supplierId}
                      onChange={(e) => setSupplierId(e.target.value)}
                      className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
                    >
                      <option value="">-- Tất cả nhà cung cấp --</option>
                      {suppliers.map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.code} - {s.name}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label className="mb-1 block text-xs font-medium text-slate-300">
                      Nhóm hàng (item_category)
                    </label>
                    <input
                      type="text"
                      value={itemCategory}
                      onChange={(e) => setItemCategory(e.target.value)}
                      placeholder="VD: RAW_MATERIAL"
                      className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
                    />
                  </div>
                </div>
              )}

              <div className="grid grid-cols-3 gap-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Dung sai SL (%) *
                  </label>
                  <input
                    type="number"
                    step="0.0001"
                    min="0"
                    max="100"
                    required
                    value={qtyPct}
                    onChange={(e) => setQtyPct(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>

                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Dung sai Giá (%) *
                  </label>
                  <input
                    type="number"
                    step="0.0001"
                    min="0"
                    max="100"
                    required
                    value={pricePct}
                    onChange={(e) => setPricePct(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>

                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Lệch tiền tối đa
                  </label>
                  <input
                    type="number"
                    step="0.0001"
                    min="0"
                    value={amountAbs}
                    onChange={(e) => setAmountAbs(e.target.value)}
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>
              </div>

              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Giá trị đơn tối thiểu (min_amount)
                  </label>
                  <input
                    type="number"
                    step="0.01"
                    min="0"
                    value={minAmount}
                    onChange={(e) => setMinAmount(e.target.value)}
                    placeholder="Để trống nếu không giới hạn"
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>

                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Giá trị đơn tối đa (max_amount)
                  </label>
                  <input
                    type="number"
                    step="0.01"
                    min="0"
                    value={maxAmount}
                    onChange={(e) => setMaxAmount(e.target.value)}
                    placeholder="Để trống nếu không giới hạn"
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>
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
                  {saving ? 'Đang lưu...' : editingPolicy ? 'Cập nhật' : 'Tạo chính sách'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
}