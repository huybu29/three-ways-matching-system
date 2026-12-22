'use client';

import { FormEvent, useCallback, useEffect, useState } from 'react';
import { AlertTriangle, Pencil, Plus, RefreshCw, Search, X } from 'lucide-react';
import {
  createSupplier,
  getSupplier,
  listSuppliers,
  SupplierDto,
  updateSupplier,
} from '@/lib/api/suppliers';
import { isProblemDetailError, ProblemDetailError } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

export default function SuppliersPage() {
  const { hasAnyRole } = useAuth();
  // Đổi thành ['ADMIN'] nếu SupplierController chỉ cho phép ADMIN ghi dữ liệu
  const canWrite = hasAnyRole(['ADMIN', 'MATCHER']);

  const [items, setItems] = useState<SupplierDto[]>([]);
  const [nextCursor, setNextCursor] = useState<string | null>(null);
  const [hasMore, setHasMore] = useState(false);
  const [taxInput, setTaxInput] = useState('');
  const [appliedTaxFilter, setAppliedTaxFilter] = useState('');
  const [loading, setLoading] = useState(true);
  const [pageError, setPageError] = useState<ProblemDetailError | null>(null);

  const [modalOpen, setModalOpen] = useState(false);
  const [editingSupplier, setEditingSupplier] = useState<SupplierDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [taxCode, setTaxCode] = useState('');
  const [address, setAddress] = useState('');
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<ProblemDetailError | null>(null);

  const fetchSuppliers = useCallback(
    async (cursor?: string) => {
      setLoading(true);
      setPageError(null);
      try {
        const res = await listSuppliers({
          tax_code: appliedTaxFilter.trim() || undefined,
          limit: 20,
          cursor,
        });
        setItems((prev) => (cursor ? [...prev, ...res.items] : res.items));
        setNextCursor(res.next_cursor);
        setHasMore(res.has_more);
      } catch (err) {
        if (isProblemDetailError(err)) {
          setPageError(err);
        } else {
          setPageError({
            status: 0,
            code: 'NETWORK_ERROR',
            title: 'Lỗi kết nối',
            detail: 'Không thể kết nối tới máy chủ API.',
          });
        }
      } finally {
        setLoading(false);
      }
    },
    [appliedTaxFilter]
  );

  useEffect(() => {
    let cancelled = false;
    listSuppliers({
      tax_code: appliedTaxFilter.trim() || undefined,
      limit: 20,
    })
      .then((res) => {
        if (cancelled) return;
        setItems(res.items);
        setNextCursor(res.next_cursor);
        setHasMore(res.has_more);
      })
      .catch((err) => {
        if (cancelled) return;
        if (isProblemDetailError(err)) {
          setPageError(err);
        } else {
          setPageError({
            status: 0,
            code: 'NETWORK_ERROR',
            title: 'Lỗi kết nối',
            detail: 'Không thể kết nối tới máy chủ API.',
          });
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [appliedTaxFilter]);

  function openCreateModal() {
    setEditingSupplier(null);
    setCode('');
    setName('');
    setTaxCode('');
    setAddress('');
    setFormError(null);
    setModalOpen(true);
  }

  async function openEditModal(supplierId: string) {
    setFormError(null);
    try {
      const fresh = await getSupplier(supplierId);
      setEditingSupplier(fresh);
      setCode(fresh.code);
      setName(fresh.name);
      setTaxCode(fresh.tax_code);
      setAddress(fresh.address || '');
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

    try {
      if (editingSupplier) {
        await updateSupplier(editingSupplier.id, {
          code: code.trim().toUpperCase(),
          name: name.trim(),
          tax_code: taxCode.trim(),
          address: address.trim() || undefined,
        });
      } else {
        await createSupplier({
          code: code.trim().toUpperCase(),
          name: name.trim(),
          tax_code: taxCode.trim(),
          address: address.trim() || undefined,
        });
      }
      setModalOpen(false);
      await fetchSuppliers();
    } catch (err) {
      if (isProblemDetailError(err)) {
        setFormError(err);
      } else {
        setFormError({
          status: 0,
          code: 'NETWORK_ERROR',
          title: 'Lỗi kết nối',
          detail: 'Không gửi được yêu cầu lên máy chủ.',
        });
      }
    } finally {
      setSaving(false);
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Quản lý Nhà cung cấp</h1>
          <p className="mt-1 text-sm text-slate-400">
            Danh mục nhà cung cấp chuẩn hóa Mã số thuế (10 số hoặc chi nhánh -XXX) và khóa lạc quan ETag.
          </p>
        </div>

        {canWrite && (
          <button
            type="button"
            onClick={openCreateModal}
            className="flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2 text-sm font-semibold text-white transition hover:bg-indigo-500"
          >
            <Plus className="h-4 w-4" />
            Thêm nhà cung cấp
          </button>
        )}
      </div>

      <form
        onSubmit={(e) => {
          e.preventDefault();
          if (taxInput !== appliedTaxFilter) {
            setLoading(true);
            setPageError(null);
            setAppliedTaxFilter(taxInput);
          } else {
            void fetchSuppliers();
          }
        }}
        className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-800 bg-slate-900/60 p-4"
      >
        <div className="relative min-w-[260px] flex-1">
          <Search className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-500" />
          <input
            type="text"
            value={taxInput}
            onChange={(e) => setTaxInput(e.target.value)}
            placeholder="Lọc theo mã số thuế (VD: 0301234567)..."
            className="w-full rounded-lg border border-slate-700 bg-slate-950 py-2 pl-9 pr-3 text-sm text-white outline-none focus:border-indigo-500"
          />
        </div>
        <button
          type="submit"
          className="rounded-lg bg-slate-800 px-4 py-2 text-sm font-medium text-slate-200 transition hover:bg-slate-700"
        >
          Tìm kiếm
        </button>
        {appliedTaxFilter && (
          <button
            type="button"
            onClick={() => {
              setTaxInput('');
              setLoading(true);
              setPageError(null);
              setAppliedTaxFilter('');
            }}
            className="rounded-lg border border-slate-700 px-3 py-2 text-sm text-slate-400 hover:text-white"
          >
            Xóa lọc
          </button>
        )}
      </form>

      {pageError && (
        <div className="rounded-xl border border-rose-500/40 bg-rose-950/25 p-4 text-sm text-rose-300">
          <span className="font-semibold">[{pageError.code}]</span> {pageError.detail}
        </div>
      )}

      <div className="overflow-hidden rounded-xl border border-slate-800 bg-slate-900/50">
        <table className="w-full border-collapse text-left text-sm">
          <thead>
            <tr className="border-b border-slate-800 bg-slate-900 text-xs uppercase text-slate-400">
              <th className="px-4 py-3">Mã NCC</th>
              <th className="px-4 py-3">Tên nhà cung cấp</th>
              <th className="px-4 py-3">Mã số thuế</th>
              <th className="px-4 py-3">Địa chỉ</th>
              {canWrite && <th className="px-4 py-3 text-right">Thao tác</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-800/80">
            {loading && items.length === 0 ? (
              <tr>
                <td colSpan={canWrite ? 5 : 4} className="px-4 py-8 text-center text-slate-400">
                  Đang tải danh sách nhà cung cấp...
                </td>
              </tr>
            ) : items.length === 0 ? (
              <tr>
                <td colSpan={canWrite ? 5 : 4} className="px-4 py-8 text-center text-slate-400">
                  Không có nhà cung cấp nào phù hợp.
                </td>
              </tr>
            ) : (
              items.map((sup) => (
                <tr key={sup.id} className="hover:bg-slate-800/40">
                  <td className="px-4 py-3 font-mono text-xs font-semibold text-indigo-300">
                    {sup.code}
                  </td>
                  <td className="px-4 py-3 font-medium text-white">{sup.name}</td>
                  <td className="px-4 py-3 font-mono text-slate-300">{sup.tax_code}</td>
                  <td className="px-4 py-3 text-slate-400">{sup.address || '—'}</td>
                  {canWrite && (
                    <td className="px-4 py-3 text-right">
                      <button
                        type="button"
                        onClick={() => openEditModal(sup.id)}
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

      {hasMore && nextCursor && (
        <div className="flex justify-center">
          <button
            type="button"
            disabled={loading}
            onClick={() => fetchSuppliers(nextCursor)}
            className="rounded-lg border border-slate-700 bg-slate-900 px-4 py-2 text-sm text-slate-300 hover:bg-slate-800"
          >
            {loading ? 'Đang tải...' : 'Tải thêm nhà cung cấp'}
          </button>
        </div>
      )}

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4">
          <div className="w-full max-w-lg rounded-2xl border border-slate-800 bg-slate-900 p-6 shadow-2xl">
            <div className="flex items-center justify-between border-b border-slate-800 pb-3">
              <h2 className="text-lg font-semibold text-white">
                {editingSupplier ? `Cập nhật NCC: ${editingSupplier.code}` : 'Thêm nhà cung cấp mới'}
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
                {formError.status === 412 && editingSupplier && (
                  <button
                    type="button"
                    onClick={() => openEditModal(editingSupplier.id)}
                    className="mt-2 inline-flex items-center gap-1.5 rounded bg-rose-500/20 px-2.5 py-1 font-medium text-rose-200 hover:bg-rose-500/30"
                  >
                    <RefreshCw className="h-3.5 w-3.5" />
                    Tải lại phiên bản mới nhất
                  </button>
                )}
              </div>
            )}

            <form onSubmit={handleSubmit} className="mt-4 space-y-4">
              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Mã nhà cung cấp *
                  </label>
                  <input
                    type="text"
                    required
                    disabled={Boolean(editingSupplier)}
                    value={code}
                    onChange={(e) => setCode(e.target.value)}
                    placeholder="SUP-VN-003"
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white uppercase outline-none focus:border-indigo-500 disabled:opacity-60"
                  />
                </div>
                <div>
                  <label className="mb-1 block text-xs font-medium text-slate-300">
                    Mã số thuế *
                  </label>
                  <input
                    type="text"
                    required
                    value={taxCode}
                    onChange={(e) => setTaxCode(e.target.value)}
                    placeholder="0301234567 hoặc 0301234567-001"
                    className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 font-mono text-sm text-white outline-none focus:border-indigo-500"
                  />
                </div>
              </div>

              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">
                  Tên doanh nghiệp *
                </label>
                <input
                  type="text"
                  required
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Công ty TNHH..."
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
                />
              </div>

              <div>
                <label className="mb-1 block text-xs font-medium text-slate-300">Địa chỉ</label>
                <input
                  type="text"
                  value={address}
                  onChange={(e) => setAddress(e.target.value)}
                  placeholder="Số nhà, đường, quận/huyện, tỉnh/thành..."
                  className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm text-white outline-none focus:border-indigo-500"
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
                  {saving ? 'Đang lưu...' : editingSupplier ? 'Cập nhật' : 'Tạo mới'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
} 