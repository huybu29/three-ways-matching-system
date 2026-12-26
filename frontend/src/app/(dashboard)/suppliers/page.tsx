'use client';

import { FormEvent, useState } from 'react';
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert, fieldError } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterInput, TextAreaField, TextField } from '@/components/ui/Field';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { useNotice } from '@/components/ui/Notice';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { createSupplier, getSupplier, listSuppliers, SupplierDto, updateSupplier } from '@/lib/api/suppliers';
import { useAuth } from '@/lib/auth/AuthContext';
import { asProblem } from '@/lib/problem';
import { useSettled } from '@/lib/useSettled';

export default function SuppliersPage() {
  const { hasAnyRole } = useAuth();
  const canWrite = hasAnyRole(['ADMIN']);
  const { notify } = useNotice();

  const [taxInput, setTaxInput] = useState('');
  // Máy chủ chỉ tìm đúng cả mã, nên gõ chưa đủ thì vẫn hiện toàn bộ danh sách
  const settledTax = useSettled(taxInput.trim());
  const taxCode = settledTax.length >= 10 ? settledTax : '';
  const [form, setForm] = useState<{ supplier: SupplierDto | null; key: number } | null>(null);

  const query = useInfiniteQuery({
    queryKey: ['suppliers', 'list', taxCode],
    queryFn: ({ pageParam }) => listSuppliers({ tax_code: taxCode || undefined, limit: 30, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const openForEdit = useMutation({
    mutationFn: (id: string) => getSupplier(id),
    onSuccess: (supplier) => setForm((prev) => ({ supplier, key: (prev?.key ?? 0) + 1 })),
  });

  const suppliers = query.data?.pages.flatMap((page) => page.items) ?? [];
  const columns = canWrite ? 5 : 4;

  return (
    <>
      <PageHeader
        title="Nhà cung cấp"
        actions={
          canWrite && (
            <button type="button" className="btn btn-primary" onClick={() => setForm({ supplier: null, key: 0 })}>
              Thêm nhà cung cấp
            </button>
          )
        }
      />

      <FilterBar>
        <FilterInput
          label="Mã số thuế"
          type="search"
          inputMode="numeric"
          placeholder="Nhập đủ 10 số"
          value={taxInput}
          onChange={(e) => setTaxInput(e.target.value)}
        />
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error ?? openForEdit.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng nhà cung cấp">
        <table className="ledger">
          <caption className="sr-only">Danh sách nhà cung cấp</caption>
          <thead>
            <tr>
              <th scope="col">Mã</th>
              <th scope="col">Tên</th>
              <th scope="col">Mã số thuế</th>
              <th scope="col">Địa chỉ</th>
              {canWrite && (
                <th scope="col">
                  <span className="sr-only">Thao tác</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {suppliers.length === 0 && (
              <EmptyRow columns={columns} loading={query.isLoading} failed={query.isError}>
                {taxCode ? `Không có nhà cung cấp nào có mã số thuế ${taxCode}.` : 'Chưa có nhà cung cấp nào.'}
              </EmptyRow>
            )}
            {suppliers.map((s) => (
              <tr key={s.id}>
                <th scope="row" className="whitespace-nowrap">
                  {s.code}
                </th>
                <td className="clip" title={s.name}>
                  {s.name}
                </td>
                <td className="date">{s.tax_code}</td>
                <td className="whitespace-nowrap">{s.address}</td>
                {canWrite && (
                  <td className="text-right">
                    <button
                      type="button"
                      className="btn btn-row"
                      disabled={openForEdit.isPending}
                      onClick={() => openForEdit.mutate(s.id)}
                      aria-label={`Sửa ${s.code}`}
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
      <LoadMore
        hasMore={Boolean(query.hasNextPage)}
        loading={query.isFetchingNextPage}
        onLoad={() => query.fetchNextPage()}
        label="Xem thêm nhà cung cấp"
      />

      {form && (
        <SupplierDialog
          key={form.key}
          supplier={form.supplier}
          onClose={() => setForm(null)}
          onReload={() => form.supplier && openForEdit.mutate(form.supplier.id)}
          onSaved={(saved, created) => {
            setForm(null);
            notify(created ? `Đã thêm nhà cung cấp ${saved.code}` : `Đã lưu nhà cung cấp ${saved.code}`);
          }}
        />
      )}
    </>
  );
}

function SupplierDialog({
  supplier,
  onClose,
  onReload,
  onSaved,
}: {
  supplier: SupplierDto | null;
  onClose: () => void;
  onReload: () => void;
  onSaved: (supplier: SupplierDto, created: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const [code, setCode] = useState(supplier?.code ?? '');
  const [name, setName] = useState(supplier?.name ?? '');
  const [taxCode, setTaxCode] = useState(supplier?.tax_code ?? '');
  const [address, setAddress] = useState(supplier?.address ?? '');

  const save = useMutation({
    mutationFn: () => {
      const payload = {
        code: code.trim().toUpperCase(),
        name: name.trim(),
        tax_code: taxCode.trim(),
        address: address.trim() || undefined,
      };
      return supplier ? updateSupplier(supplier.id, payload) : createSupplier(payload);
    },
    onSuccess: async (saved) => {
      await queryClient.invalidateQueries({ queryKey: ['suppliers'] });
      onSaved(saved, !supplier);
    },
  });
  const error = asProblem(save.error);

  return (
    <Dialog title={supplier ? `Sửa nhà cung cấp ${supplier.code}` : 'Thêm nhà cung cấp'} onClose={onClose}>
      <ApiErrorAlert error={error} onReloadResource={onReload} />
      <form
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          save.mutate();
        }}
        className="space-y-4"
      >
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="Mã nhà cung cấp"
            required
            maxLength={50}
            value={code}
            onChange={(e) => setCode(e.target.value)}
            error={fieldError(error, 'code')}
          />
          <TextField
            label="Mã số thuế"
            required
            inputMode="numeric"
            value={taxCode}
            onChange={(e) => setTaxCode(e.target.value)}
            hint="10 số, chi nhánh thêm gạch nối và 3 số, ví dụ 0312345678-001"
            error={fieldError(error, 'taxCode')}
          />
        </div>
        <TextField
          label="Tên doanh nghiệp"
          required
          maxLength={255}
          value={name}
          onChange={(e) => setName(e.target.value)}
          error={fieldError(error, 'name')}
        />
        <TextAreaField
          label="Địa chỉ"
          rows={2}
          maxLength={500}
          value={address}
          onChange={(e) => setAddress(e.target.value)}
          error={fieldError(error, 'address')}
        />
        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={save.isPending}>
            {save.isPending ? 'Đang lưu…' : supplier ? 'Lưu thay đổi' : 'Thêm nhà cung cấp'}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
