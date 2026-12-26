'use client';

import { FormEvent, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, X } from 'lucide-react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { CapacityExceededModal } from '@/components/matching/CapacityExceededModal';
import { SelectField, TextField } from '@/components/ui/Field';
import { InvoiceDto, InvoiceLineDto } from '@/lib/api/invoices';
import { createManualMatch } from '@/lib/api/matches';
import { fetchAllPages } from '@/lib/api/pagination';
import { listPurchaseOrders, PoStatus, PurchaseOrderDto } from '@/lib/api/purchaseOrders';
import { formatQty, toNumber } from '@/lib/format';
import { asProblem } from '@/lib/problem';
import { usePurchaseOrders } from '@/lib/queries';

interface Row {
  key: number;
  invoiceLineId: string;
  poLineId: string;
  /** null: chưa chọn, để màn hình tự lấy phiếu duy nhất nếu có. */
  grnLineId: string | null;
  qty: string;
}

/** Đơn còn ghép được: đang mở hoặc mới ghi sổ một phần. */
async function listMatchableOrders(supplierId: string): Promise<PurchaseOrderDto[]> {
  const statuses: PoStatus[] = ['OPEN', 'PARTIALLY_INVOICED'];
  const lists = await Promise.all(
    statuses.map((status) =>
      fetchAllPages((page) => listPurchaseOrders({ supplier_id: supplierId, status, ...page }))
    )
  );
  return lists.flat();
}

function openQty(line: InvoiceLineDto): number {
  return Math.max(0, toNumber(line.qty) - toNumber(line.matched_qty));
}

export function ManualMatchBuilder({
  invoice,
  onClose,
  onCreated,
}: {
  invoice: InvoiceDto;
  onClose: () => void;
  onCreated: () => void;
}) {
  const invoiceLines = invoice.lines ?? [];
  const [rows, setRows] = useState<Row[]>(() =>
    invoiceLines.map((line, index) => ({
      key: index,
      invoiceLineId: line.id,
      poLineId: line.po_line_id ?? '',
      grnLineId: null,
      qty: String(openQty(line)),
    }))
  );
  const [requireGrn, setRequireGrn] = useState(false);
  const [taxCode, setTaxCode] = useState('');
  const [problem, setProblem] = useState<string | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['purchase-orders', 'matchable', invoice.supplier_id],
    queryFn: () => listMatchableOrders(invoice.supplier_id),
  });
  const { orders, receipts, isLoading } = usePurchaseOrders((ordersQuery.data ?? []).map((o) => o.id));
  const poLines = orders.flatMap((order) => (order.lines ?? []).map((line) => ({ order, line })));

  const grnChoices = (poLineId: string) =>
    receipts.flatMap((receipt) =>
      (receipt.lines ?? [])
        .filter((line) => line.po_line_id === poLineId)
        .map((line) => ({ id: line.id, number: receipt.grn_number, qty: line.received_qty }))
    );
  const grnOf = (row: Row): string => {
    if (row.grnLineId !== null) return row.grnLineId;
    const choices = grnChoices(row.poLineId);
    return choices.length === 1 ? choices[0].id : '';
  };

  const allocated = (lineId: string) =>
    rows.filter((r) => r.invoiceLineId === lineId).reduce((sum, r) => sum + toNumber(r.qty), 0);

  const update = (key: number, patch: Partial<Row>) =>
    setRows((prev) => prev.map((row) => (row.key === key ? { ...row, ...patch } : row)));

  const addRow = () => {
    const target = invoiceLines.find((line) => allocated(line.id) < openQty(line)) ?? invoiceLines.at(-1);
    if (!target) return;
    const left = Math.max(0, openQty(target) - allocated(target.id));
    setRows((prev) => [
      ...prev,
      {
        key: Math.max(-1, ...prev.map((r) => r.key)) + 1,
        invoiceLineId: target.id,
        poLineId: '',
        grnLineId: null,
        qty: left > 0 ? String(left) : '',
      },
    ]);
  };

  const create = useMutation({
    mutationFn: () =>
      createManualMatch({
        invoice_id: invoice.id,
        require_grn: requireGrn,
        supplier_tax_code: taxCode.trim() || undefined,
        allocations: rows.map((row) => ({
          invoice_line_id: row.invoiceLineId,
          po_line_id: row.poLineId,
          grn_line_id: grnOf(row) || null,
          qty: toNumber(row.qty).toFixed(4),
        })),
      }),
    onSuccess: onCreated,
  });

  function submit(e: FormEvent) {
    e.preventDefault();
    const pairs = new Set(rows.map((row) => `${row.invoiceLineId}:${row.poLineId}`));
    if (pairs.size < rows.length) {
      setProblem('Có hai dòng ghép cùng một dòng hóa đơn vào cùng một dòng đơn đặt hàng. Gộp chúng lại thành một.');
      return;
    }
    const over = invoiceLines.find((line) => allocated(line.id) > openQty(line) + 1e-6);
    if (over) {
      setProblem(
        `${over.item_code}: đang ghép ${formatQty(allocated(over.id))}, nhiều hơn ${formatQty(openQty(over))} ghi trên hóa đơn.`
      );
      return;
    }
    setProblem(null);
    create.mutate();
  }

  const queryClient = useQueryClient();
  const error = asProblem(create.error);
  const capacityError = error?.code === 'ALLOCATION_CAPACITY_EXCEEDED' ? error : null;
  const loading = ordersQuery.isLoading || isLoading;

  return (
    <form onSubmit={submit} className="border-y border-ink py-5">
      <h3>Ghép tay với đơn đặt hàng</h3>
      <p className="mt-1 max-w-[70ch] text-ink-soft">
        Hóa đơn gồm hàng của nhiều đơn thì thêm dòng ghép và chia số lượng cho từng đơn.
      </p>

      {!loading && poLines.length === 0 && (
        <p className="note note-warn mt-4">
          Nhà cung cấp này không còn đơn đặt hàng nào đang mở. Tạo đơn đặt hàng trước rồi quay lại ghép.
        </p>
      )}

      <ol className="mt-4">
        {rows.map((row, index) => {
          const choices = grnChoices(row.poLineId);
          const po = poLines.find(({ line }) => line.id === row.poLineId);
          return (
            <li
              key={row.key}
              aria-label={`Dòng ghép ${index + 1}`}
              className="grid items-start gap-3 border-t border-rule py-4 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_2.5rem]"
            >
              <SelectField
                label="Dòng hóa đơn"
                required
                value={row.invoiceLineId}
                onChange={(e) => update(row.key, { invoiceLineId: e.target.value })}
              >
                {invoiceLines.map((line) => (
                  <option key={line.id} value={line.id}>
                    {line.item_code}, còn {formatQty(openQty(line))}
                  </option>
                ))}
              </SelectField>
              <SelectField
                label="Dòng đơn đặt hàng"
                required
                value={row.poLineId}
                onChange={(e) => update(row.key, { poLineId: e.target.value, grnLineId: null })}
              >
                <option value="">{loading ? 'Đang tải…' : 'Chọn dòng đơn'}</option>
                {poLines.map(({ order, line }) => (
                  <option key={line.id} value={line.id}>
                    {order.po_number}, {line.item_code}, còn {formatQty(line.capacity?.available_qty)}
                  </option>
                ))}
              </SelectField>
              <button
                type="button"
                className="btn w-fit px-2.5 sm:mt-7"
                disabled={rows.length === 1}
                onClick={() => setRows((prev) => prev.filter((r) => r.key !== row.key))}
                aria-label={`Xóa dòng ghép ${index + 1}`}
              >
                <X size={18} aria-hidden />
              </button>
              <SelectField
                label="Phiếu nhập kho"
                value={grnOf(row)}
                disabled={choices.length === 0}
                onChange={(e) => update(row.key, { grnLineId: e.target.value })}
              >
                <option value="">{row.poLineId && choices.length === 0 ? 'Chưa nhập kho' : 'Không chọn'}</option>
                {choices.map((choice) => (
                  <option key={choice.id} value={choice.id}>
                    {choice.number}, nhận {formatQty(choice.qty)}
                  </option>
                ))}
              </SelectField>
              <TextField
                label="Số lượng"
                type="number"
                numeric
                required
                min="0.0001"
                step="0.0001"
                value={row.qty}
                onChange={(e) => update(row.key, { qty: e.target.value })}
                error={
                  po && toNumber(row.qty) > toNumber(po.line.capacity?.available_qty)
                    ? `Đơn chỉ còn ${formatQty(po.line.capacity?.available_qty)}`
                    : undefined
                }
              />
            </li>
          );
        })}
      </ol>

      <div className="flex flex-wrap items-start justify-between gap-4 border-t border-rule pt-4">
        <button type="button" className="btn btn-small" onClick={addRow}>
          <Plus size={16} aria-hidden /> Thêm dòng ghép
        </button>
        <ul className="tabular-nums" aria-label="Số lượng đã ghép">
          {invoiceLines.map((line) => (
            <li key={line.id}>
              {line.item_code}: ghép <strong>{formatQty(allocated(line.id))}</strong> trên {formatQty(openQty(line))}
            </li>
          ))}
        </ul>
      </div>

      <details className="mt-4">
        <summary className="font-semibold text-pen">Kiểm tra thêm</summary>
        <div className="mt-3 grid gap-4 sm:grid-cols-2">
          <label className="check">
            <input type="checkbox" checked={requireGrn} onChange={(e) => setRequireGrn(e.target.checked)} />
            Không cho ghép quá số đã nhập kho
          </label>
          <TextField
            label="Mã số thuế ghi trên hóa đơn"
            hint="Nhập để so với danh mục nhà cung cấp"
            value={taxCode}
            onChange={(e) => setTaxCode(e.target.value)}
          />
        </div>
      </details>

      <div className="mt-5">
        {problem && (
          <p role="alert" className="note note-bad mb-5 font-semibold text-bad">
            {problem}
          </p>
        )}
        <ApiErrorAlert error={capacityError ? null : (error ?? asProblem(ordersQuery.error))} onRetryRequest={() => create.mutate()} />
        <div className="flex flex-wrap gap-3">
          <button type="submit" className="btn btn-primary" disabled={create.isPending || loading}>
            {create.isPending ? 'Đang ghép…' : 'Ghép'}
          </button>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
        </div>
      </div>

      {capacityError && (
        <CapacityExceededModal
          error={capacityError}
          onClose={create.reset}
          onReload={() => {
            create.reset();
            queryClient.invalidateQueries({ queryKey: ['purchase-order'] });
          }}
        />
      )}
    </form>
  );
}
