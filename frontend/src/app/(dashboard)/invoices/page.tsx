'use client';

import { FormEvent, useState } from 'react';
import Link from 'next/link';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { DraftLine, LineItems, lineTotals, newLine } from '@/components/documents/LineItems';
import { ReasonDialog } from '@/components/documents/ReasonDialog';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterInput, FilterSelect, SelectField, TextField } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { Status } from '@/components/ui/Status';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import {
  createInvoice,
  getInvoice,
  InvoiceDto,
  invoiceNumber,
  InvoiceStatus,
  listInvoices,
  voidInvoice,
} from '@/lib/api/invoices';
import { fetchAllPages } from '@/lib/api/pagination';
import { getPurchaseOrder, listPurchaseOrders, PurchaseOrderDto } from '@/lib/api/purchaseOrders';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatDate, formatMoney, todayLocal, toNumber } from '@/lib/format';
import { INVOICE_STATUS } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useSuppliers } from '@/lib/queries';

export default function InvoicesPage() {
  const { hasAnyRole } = useAuth();
  const canCreate = hasAnyRole(['ADMIN', 'MATCHER']);
  const canVoid = hasAnyRole(['ADMIN', 'APPROVER']);
  const queryClient = useQueryClient();
  const { notify } = useNotice();
  const { suppliers, nameOf } = useSuppliers();

  const [status, setStatus] = useState<InvoiceStatus | ''>('');
  const [supplierId, setSupplierId] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [creating, setCreating] = useState(false);
  const [voiding, setVoiding] = useState<InvoiceDto | null>(null);

  const query = useInfiniteQuery({
    queryKey: ['invoices', 'list', status, supplierId, from, to],
    queryFn: ({ pageParam }) =>
      listInvoices({
        status: status || undefined,
        supplier_id: supplierId || undefined,
        issue_date_from: from || undefined,
        issue_date_to: to || undefined,
        limit: 30,
        cursor: pageParam,
      }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const openVoid = useMutation({ mutationFn: (id: string) => getInvoice(id), onSuccess: setVoiding });
  const doVoid = useMutation({
    mutationFn: ({ invoice, reason }: { invoice: InvoiceDto; reason: string }) => voidInvoice(invoice.id, reason),
    onSuccess: async (_, { invoice }) => {
      await queryClient.invalidateQueries();
      setVoiding(null);
      notify(`Đã hủy hóa đơn ${invoiceNumber(invoice)}`);
    },
  });

  const invoices = query.data?.pages.flatMap((page) => page.items) ?? [];
  const filtered = Boolean(status || supplierId || from || to);

  return (
    <>
      <PageHeader
        title="Hóa đơn"
        actions={
          canCreate && (
            <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
              Nhập hóa đơn
            </button>
          )
        }
      />

      <FilterBar>
        <FilterSelect
          label="Trạng thái"
          value={status}
          onChange={(e) => setStatus(e.target.value as InvoiceStatus | '')}
        >
          <option value="">Tất cả</option>
          {Object.entries(INVOICE_STATUS)
            .filter(([value]) => value !== 'MATCHING')
            .map(([value, label]) => (
              <option key={value} value={value}>
                {label.text}
              </option>
            ))}
        </FilterSelect>
        <FilterSelect label="Nhà cung cấp" value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
          <option value="">Tất cả</option>
          {suppliers.map((s) => (
            <option key={s.id} value={s.id}>
              {s.code}
            </option>
          ))}
        </FilterSelect>
        <FilterInput label="Từ ngày" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
        <FilterInput label="Đến ngày" type="date" value={to} onChange={(e) => setTo(e.target.value)} />
        {filtered && (
          <button
            type="button"
            className="btn"
            onClick={() => {
              setStatus('');
              setSupplierId('');
              setFrom('');
              setTo('');
            }}
          >
            Bỏ lọc
          </button>
        )}
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error ?? openVoid.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng hóa đơn">
        <table className="ledger">
          <caption className="sr-only">Danh sách hóa đơn, mới nhất trước</caption>
          <thead>
            <tr>
              <th scope="col">Số hóa đơn</th>
              <th scope="col">Nhà cung cấp</th>
              <th scope="col">Ngày</th>
              <th scope="col" className="num">
                Tổng thanh toán
              </th>
              <th scope="col">Trạng thái</th>
              {canVoid && (
                <th scope="col">
                  <span className="sr-only">Thao tác</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {invoices.length === 0 && (
              <EmptyRow columns={canVoid ? 6 : 5} loading={query.isLoading} failed={query.isError}>
                {filtered ? 'Không có hóa đơn nào khớp bộ lọc.' : 'Chưa có hóa đơn nào.'}
              </EmptyRow>
            )}
            {invoices.map((inv) => (
              <tr key={inv.id}>
                <th scope="row" className="whitespace-nowrap">
                  <Link href={`/matching?invoice=${inv.id}`}>{invoiceNumber(inv)}</Link>
                </th>
                <td className="clip" title={nameOf(inv.supplier_id)}>
                  {nameOf(inv.supplier_id)}
                </td>
                <td className="date">{formatDate(inv.issue_date)}</td>
                <td className="num">{formatMoney(inv.total, inv.currency)}</td>
                <td>
                  <Status label={INVOICE_STATUS[inv.status]} fallback={inv.status} />
                </td>
                {canVoid && (
                  <td className="text-right">
                    {inv.status !== 'VOID' && inv.status !== 'POSTED' && (
                      <button
                        type="button"
                        className="btn btn-row btn-danger"
                        disabled={openVoid.isPending}
                        onClick={() => {
                          doVoid.reset();
                          openVoid.mutate(inv.id);
                        }}
                        aria-label={`Hủy hóa đơn ${invoiceNumber(inv)}`}
                      >
                        Hủy
                      </button>
                    )}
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
        label="Xem thêm hóa đơn"
      />

      {creating && (
        <CreateInvoiceDialog
          onClose={() => setCreating(false)}
          onCreated={(invoice) => {
            setCreating(false);
            notify(`Đã nhập hóa đơn ${invoiceNumber(invoice)}`);
          }}
        />
      )}
      {voiding && (
        <ReasonDialog
          title={`Hủy hóa đơn ${invoiceNumber(voiding)}?`}
          reasonLabel="Lý do hủy"
          reasonRequired
          confirmLabel="Hủy hóa đơn"
          danger
          pending={doVoid.isPending}
          error={asProblem(doVoid.error)}
          onConfirm={(reason) => doVoid.mutate({ invoice: voiding, reason })}
          onClose={() => setVoiding(null)}
          onReload={() => {
            doVoid.reset();
            openVoid.mutate(voiding.id);
          }}
        >
          <p>
            Hóa đơn đã hủy không khôi phục được. Đối chiếu đang có của hóa đơn này bị hủy theo và số lượng đang giữ được
            trả lại cho đơn đặt hàng.
          </p>
        </ReasonDialog>
      )}
    </>
  );
}

interface InvoiceDraftLine extends DraftLine {
  po_line_id: string;
}

const newInvoiceLine = (): InvoiceDraftLine => ({ ...newLine(), po_line_id: '' });

/** Đề xuất phần còn lại của đơn, vì đó thường là phần nhà cung cấp xuất hóa đơn đợt này. */
function linesFromOrder(order: PurchaseOrderDto): InvoiceDraftLine[] {
  const lines = (order.lines ?? []).map((line) => {
    const left = toNumber(line.capacity?.available_qty);
    return {
      ...newLine({
        item_code: line.item_code,
        description: line.description ?? '',
        qty: String(left > 0 ? left : toNumber(line.ordered_qty)),
        unit_price: String(toNumber(line.unit_price)),
        vat_rate: String(toNumber(line.vat_rate)),
      }),
      po_line_id: line.id,
    };
  });
  return lines.length > 0 ? lines : [newInvoiceLine()];
}

function CreateInvoiceDialog({
  onClose,
  onCreated,
}: {
  onClose: () => void;
  onCreated: (invoice: InvoiceDto) => void;
}) {
  const queryClient = useQueryClient();
  const { suppliers, nameOf } = useSuppliers();
  const ordersQuery = useQuery({
    queryKey: ['purchase-orders', 'all'],
    queryFn: () => fetchAllPages((page) => listPurchaseOrders(page)),
  });
  const orders = (ordersQuery.data ?? []).filter((o) => o.status !== 'CLOSED');

  const [order, setOrder] = useState<PurchaseOrderDto | null>(null);
  const [supplierId, setSupplierId] = useState('');
  const [series, setSeries] = useState('');
  const [number, setNumber] = useState('');
  const [issueDate, setIssueDate] = useState(todayLocal);
  const [currency, setCurrency] = useState<'VND' | 'USD'>('VND');
  const [lines, setLines] = useState<InvoiceDraftLine[]>(() => [newInvoiceLine()]);

  const pickOrder = useMutation({
    mutationFn: (id: string) => getPurchaseOrder(id),
    onSuccess: (picked) => {
      setOrder(picked);
      setSupplierId(picked.supplier_id);
      setCurrency(picked.currency);
      setLines(linesFromOrder(picked));
    },
  });
  const create = useMutation({
    mutationFn: () => {
      const totals = lineTotals(lines);
      return createInvoice({
        supplier_id: supplierId,
        purchase_order_id: order?.id ?? null,
        invoice_series: series.trim().toUpperCase(),
        invoice_number: number.trim(),
        issue_date: issueDate,
        currency,
        subtotal: Number(totals.subtotal.toFixed(4)),
        vat_amount: Number(totals.vat.toFixed(4)),
        total: Number(totals.total.toFixed(4)),
        lines: lines.map((line, index) => ({
          line_no: index + 1,
          po_line_id: line.po_line_id || null,
          item_code: line.item_code.trim().toUpperCase(),
          description: line.description.trim() || undefined,
          qty: Number(line.qty),
          unit_price: Number(line.unit_price),
          vat_rate: Number(line.vat_rate),
        })),
      });
    },
    onSuccess: async (invoice) => {
      await queryClient.invalidateQueries();
      onCreated(invoice);
    },
  });

  return (
    <Dialog title="Nhập hóa đơn" onClose={onClose} width="54rem">
      <ApiErrorAlert error={asProblem(create.error ?? pickOrder.error)} />
      <form
        className="space-y-6"
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          create.mutate();
        }}
      >
        <SelectField
          label="Đơn đặt hàng"
          value={pickOrder.isPending ? pickOrder.variables : (order?.id ?? '')}
          disabled={pickOrder.isPending}
          onChange={(e) => {
            if (e.target.value) {
              pickOrder.mutate(e.target.value);
            } else {
              setOrder(null);
              setLines((prev) => prev.map((line) => ({ ...line, po_line_id: '' })));
            }
          }}
          hint={
            order
              ? 'Dòng hàng đã điền theo phần còn lại của đơn. Sửa lại cho đúng với hóa đơn giấy.'
              : 'Chọn đơn để điền sẵn dòng hàng. Để trống thì hóa đơn vào danh sách ngoại lệ, chờ ghép với đơn sau.'
          }
        >
          <option value="">Hóa đơn không ghi số đơn</option>
          {orders.map((o) => (
            <option key={o.id} value={o.id}>
              {o.po_number}, {nameOf(o.supplier_id)}
            </option>
          ))}
        </SelectField>

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label="Nhà cung cấp"
            required
            className="sm:col-span-2"
            value={supplierId}
            disabled={Boolean(order)}
            onChange={(e) => setSupplierId(e.target.value)}
          >
            <option value="">Chọn nhà cung cấp</option>
            {suppliers.map((s) => (
              <option key={s.id} value={s.id}>
                {s.code} {s.name}, MST {s.tax_code}
              </option>
            ))}
          </SelectField>
          <TextField
            label="Ký hiệu"
            required
            maxLength={50}
            placeholder="1C26TAA"
            value={series}
            onChange={(e) => setSeries(e.target.value)}
          />
          <TextField
            label="Số hóa đơn"
            required
            maxLength={50}
            value={number}
            onChange={(e) => setNumber(e.target.value)}
          />
          <TextField
            label="Ngày hóa đơn"
            type="date"
            required
            value={issueDate}
            onChange={(e) => setIssueDate(e.target.value)}
          />
          <SelectField
            label="Loại tiền"
            required
            value={currency}
            onChange={(e) => setCurrency(e.target.value as 'VND' | 'USD')}
          >
            <option value="VND">Đồng (VND)</option>
            <option value="USD">Đô la Mỹ (USD)</option>
          </SelectField>
        </div>

        <LineItems
          lines={lines}
          onChange={setLines}
          createLine={newInvoiceLine}
          currency={currency}
          extra={
            order
              ? (line, update) => (
                  <SelectField
                    label="Ứng với dòng của đơn"
                    value={line.po_line_id}
                    onChange={(e) => update({ po_line_id: e.target.value })}
                  >
                    <option value="">Không có trong đơn</option>
                    {(order.lines ?? []).map((poLine) => (
                      <option key={poLine.id} value={poLine.id}>
                        Dòng {poLine.line_no}, {poLine.item_code}
                      </option>
                    ))}
                  </SelectField>
                )
              : undefined
          }
        />

        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={create.isPending || pickOrder.isPending}>
            {create.isPending ? 'Đang lưu…' : 'Nhập hóa đơn'}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
