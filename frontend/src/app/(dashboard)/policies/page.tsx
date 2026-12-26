'use client';

import { FormEvent, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert, fieldError } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterSelect, SelectField, TextField } from '@/components/ui/Field';
import { EmptyRow, FilterBar, PageHeader } from '@/components/ui/Page';
import { useNotice } from '@/components/ui/Notice';
import { Status } from '@/components/ui/Status';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { fetchAllPages } from '@/lib/api/pagination';
import {
  createPolicy,
  getPolicy,
  listPolicies,
  TolerancePolicyDto,
  updatePolicy,
} from '@/lib/api/policies';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatMoney, formatPercent, toNumber } from '@/lib/format';
import { POLICY_STATUS } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useSuppliers } from '@/lib/queries';

type View = 'active' | 'inactive' | 'all';

function amountRange(policy: TolerancePolicyDto): string | null {
  const { min_amount: min, max_amount: max } = policy;
  if (min && max) return `Hóa đơn từ ${formatMoney(min)} đến ${formatMoney(max)}`;
  if (min) return `Hóa đơn từ ${formatMoney(min)} trở lên`;
  if (max) return `Hóa đơn đến ${formatMoney(max)}`;
  return null;
}

export default function PoliciesPage() {
  const { hasAnyRole } = useAuth();
  const canWrite = hasAnyRole(['ADMIN']);
  const { notify } = useNotice();
  const { nameOf } = useSuppliers();
  const [view, setView] = useState<View>('active');
  const [form, setForm] = useState<{ policy: TolerancePolicyDto | null; key: number } | null>(null);

  const query = useQuery({
    queryKey: ['policies', view],
    queryFn: () =>
      fetchAllPages((page) => listPolicies({ is_active: view === 'all' ? undefined : view === 'active', ...page })),
  });
  const openForEdit = useMutation({
    mutationFn: (id: string) => getPolicy(id),
    onSuccess: (policy) => setForm((prev) => ({ policy, key: (prev?.key ?? 0) + 1 })),
  });

  const policies = query.data ?? [];
  const columns = 6 + (view === 'all' ? 1 : 0) + (canWrite ? 1 : 0);

  return (
    <>
      <PageHeader
        title="Chính sách dung sai"
        description="Mức lệch được bỏ qua khi đối chiếu. Chính sách riêng ưu tiên hơn mặc định."
        actions={
          canWrite && (
            <button type="button" className="btn btn-primary" onClick={() => setForm({ policy: null, key: 0 })}>
              Thêm chính sách
            </button>
          )
        }
      />

      <FilterBar>
        <FilterSelect label="Trạng thái" value={view} onChange={(e) => setView(e.target.value as View)}>
          <option value="active">Đang áp dụng</option>
          <option value="inactive">Đã tắt</option>
          <option value="all">Tất cả</option>
        </FilterSelect>
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error ?? openForEdit.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng chính sách">
        <table className="ledger">
          <caption className="sr-only">Danh sách chính sách dung sai</caption>
          <thead>
            <tr>
              <th scope="col">Tên chính sách</th>
              <th scope="col">Áp dụng cho</th>
              <th scope="col" className="num">
                Lệch số lượng
              </th>
              <th scope="col" className="num">
                Lệch đơn giá
              </th>
              <th scope="col" className="num">
                Lệch thành tiền
              </th>
              <th scope="col" className="whitespace-nowrap">
                Phiếu nhập kho
              </th>
              {view === 'all' && <th scope="col">Trạng thái</th>}
              {canWrite && (
                <th scope="col">
                  <span className="sr-only">Thao tác</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {policies.length === 0 && (
              <EmptyRow columns={columns} loading={query.isLoading} failed={query.isError}>
                {view === 'inactive' ? 'Không có chính sách nào đang tắt.' : 'Chưa có chính sách nào. Cần ít nhất một chính sách mặc định để đối chiếu.'}
              </EmptyRow>
            )}
            {policies.map((p) => (
              <tr key={p.id}>
                <th scope="row">{p.name}</th>
                <td>
                  {p.is_default ? 'Mặc định cho mọi hóa đơn' : p.supplier_id ? nameOf(p.supplier_id) : 'Mọi nhà cung cấp'}
                  {p.item_category && <div className="text-ink-soft">Nhóm hàng {p.item_category}</div>}
                  {amountRange(p) && <div className="text-ink-soft">{amountRange(p)}</div>}
                </td>
                <td className="num">{formatPercent(p.qty_tolerance_pct)}</td>
                <td className="num">{formatPercent(p.price_tolerance_pct)}</td>
                <td className="num">{formatMoney(p.amount_tolerance_abs)}</td>
                <td>{p.require_grn ? 'Bắt buộc' : 'Không cần'}</td>
                {view === 'all' && (
                  <td>
                    <Status label={p.is_active ? POLICY_STATUS.active : POLICY_STATUS.inactive} />
                  </td>
                )}
                {canWrite && (
                  <td className="text-right">
                    <button
                      type="button"
                      className="btn btn-row"
                      disabled={openForEdit.isPending}
                      onClick={() => openForEdit.mutate(p.id)}
                      aria-label={`Sửa ${p.name}`}
                    >
                      Sửa
                    </button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </LedgerScroll>

      {form && (
        <PolicyDialog
          key={form.key}
          policy={form.policy}
          onClose={() => setForm(null)}
          onReload={() => form.policy && openForEdit.mutate(form.policy.id)}
          onSaved={(saved, created) => {
            setForm(null);
            notify(created ? `Đã thêm chính sách ${saved.name}` : `Đã lưu chính sách ${saved.name}`);
          }}
        />
      )}
    </>
  );
}

/** Bỏ các số 0 thừa của máy chủ, ví dụ "1.5000" thành "1.5". */
function plain(value: string | null | undefined): string {
  return value ? String(toNumber(value)) : '';
}

function PolicyDialog({
  policy,
  onClose,
  onReload,
  onSaved,
}: {
  policy: TolerancePolicyDto | null;
  onClose: () => void;
  onReload: () => void;
  onSaved: (policy: TolerancePolicyDto, created: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const { suppliers } = useSuppliers();
  const [name, setName] = useState(policy?.name ?? '');
  const [isDefault, setIsDefault] = useState(policy?.is_default ?? false);
  const [supplierId, setSupplierId] = useState(policy?.supplier_id ?? '');
  const [itemCategory, setItemCategory] = useState(policy?.item_category ?? '');
  const [minAmount, setMinAmount] = useState(plain(policy?.min_amount));
  const [maxAmount, setMaxAmount] = useState(plain(policy?.max_amount));
  const [qtyPct, setQtyPct] = useState(policy ? plain(policy.qty_tolerance_pct) : '2');
  const [pricePct, setPricePct] = useState(policy ? plain(policy.price_tolerance_pct) : '1');
  const [amountAbs, setAmountAbs] = useState(policy ? plain(policy.amount_tolerance_abs) : '10000');
  const [requireGrn, setRequireGrn] = useState(policy?.require_grn ?? true);
  const [active, setActive] = useState(policy?.is_active ?? true);

  const save = useMutation({
    mutationFn: () => {
      const payload = {
        name: name.trim(),
        supplier_id: isDefault ? null : supplierId || null,
        item_category: isDefault ? null : itemCategory.trim() || null,
        min_amount: isDefault ? null : minAmount.trim() || null,
        max_amount: isDefault ? null : maxAmount.trim() || null,
        qty_tolerance_pct: qtyPct.trim(),
        price_tolerance_pct: pricePct.trim(),
        amount_tolerance_abs: amountAbs.trim() || '0',
        require_grn: requireGrn,
        is_default: isDefault,
        is_active: active,
      };
      return policy ? updatePolicy(policy.id, payload) : createPolicy(payload);
    },
    onSuccess: async (saved) => {
      await queryClient.invalidateQueries({ queryKey: ['policies'] });
      onSaved(saved, !policy);
    },
  });
  const error = asProblem(save.error);

  return (
    <Dialog title={policy ? 'Sửa chính sách dung sai' : 'Thêm chính sách dung sai'} onClose={onClose} width="44rem">
      <ApiErrorAlert error={error} onReloadResource={onReload} />
      <form
        className="space-y-6"
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          save.mutate();
        }}
      >
        <TextField
          label="Tên chính sách"
          required
          maxLength={100}
          value={name}
          onChange={(e) => setName(e.target.value)}
          error={fieldError(error, 'name')}
        />

        <fieldset>
          <legend className="mb-2 font-bold">Áp dụng cho</legend>
          <label className="check">
            <input type="checkbox" checked={isDefault} onChange={(e) => setIsDefault(e.target.checked)} />
            Mọi hóa đơn chưa có chính sách riêng (chính sách mặc định)
          </label>
          {!isDefault && (
            <div className="mt-3 grid gap-4 sm:grid-cols-2">
              <SelectField label="Nhà cung cấp" value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
                <option value="">Mọi nhà cung cấp</option>
                {suppliers.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.code} {s.name}
                  </option>
                ))}
              </SelectField>
              <TextField
                label="Nhóm hàng"
                maxLength={100}
                value={itemCategory}
                onChange={(e) => setItemCategory(e.target.value)}
              />
              <TextField
                label="Hóa đơn từ (₫)"
                type="number"
                numeric
                min={0}
                step="any"
                value={minAmount}
                onChange={(e) => setMinAmount(e.target.value)}
              />
              <TextField
                label="Hóa đơn đến (₫)"
                type="number"
                numeric
                min={0}
                step="any"
                value={maxAmount}
                onChange={(e) => setMaxAmount(e.target.value)}
              />
            </div>
          )}
        </fieldset>

        <fieldset>
          <legend className="mb-2 font-bold">Mức lệch cho phép</legend>
          <div className="grid gap-4 sm:grid-cols-3">
            <TextField
              label="Số lượng (%)"
              type="number"
              numeric
              required
              min={0}
              max={100}
              step="0.0001"
              value={qtyPct}
              onChange={(e) => setQtyPct(e.target.value)}
            />
            <TextField
              label="Đơn giá (%)"
              type="number"
              numeric
              required
              min={0}
              max={100}
              step="0.0001"
              value={pricePct}
              onChange={(e) => setPricePct(e.target.value)}
            />
            <TextField
              label="Thành tiền (₫)"
              type="number"
              numeric
              required
              min={0}
              step="any"
              value={amountAbs}
              onChange={(e) => setAmountAbs(e.target.value)}
            />
          </div>
        </fieldset>

        <div className="flex flex-col gap-2">
          <label className="check">
            <input type="checkbox" checked={requireGrn} onChange={(e) => setRequireGrn(e.target.checked)} />
            Bắt buộc có phiếu nhập kho
          </label>
          <label className="check">
            <input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} />
            Đang áp dụng
          </label>
        </div>

        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Đang lưu…' : policy ? 'Lưu thay đổi' : 'Thêm chính sách'}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
