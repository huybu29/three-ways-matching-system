'use client';

import { FormEvent, Fragment, useState } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ChevronDown, ChevronRight } from 'lucide-react';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { DraftLine, LineItems, newLine } from '@/components/documents/LineItems';
import { ReasonDialog } from '@/components/documents/ReasonDialog';
import { PoLineCapacityBar } from '@/components/po/PoLineCapacityBar';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterInput, FilterSelect, SelectField, TextField } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { Status } from '@/components/ui/Status';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import {
  closePurchaseOrder,
  createPurchaseOrder,
  getPurchaseOrder,
  listPurchaseOrders,
  PoStatus,
  PurchaseOrderDto,
} from '@/lib/api/purchaseOrders';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatDate, formatMoney, formatQty, formatRate, todayLocal } from '@/lib/format';
import { PO_STATUS } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useSuppliers } from '@/lib/queries';
import { useSettled } from '@/lib/useSettled';

export default function PurchaseOrdersPage() {
  const { hasAnyRole } = useAuth();
  const canCreate = hasAnyRole(['ADMIN', 'MATCHER']);
  const canClose = hasAnyRole(['ADMIN', 'APPROVER']);
  const queryClient = useQueryClient();
  const { notify } = useNotice();
  const { nameOf } = useSuppliers();

  const [status, setStatus] = useState<PoStatus | ''>('');
  const [search, setSearch] = useState('');
  const poNumber = useSettled(search.trim());
  const [expandedId, setExpandedId] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);
  const [closing, setClosing] = useState<PurchaseOrderDto | null>(null);

  const query = useInfiniteQuery({
    queryKey: ['purchase-orders', 'list', status, poNumber],
    queryFn: ({ pageParam }) =>
      listPurchaseOrders({
        status: status || undefined,
        po_number: poNumber || undefined,
        limit: 30,
        cursor: pageParam,
      }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const close = useMutation({
    mutationFn: (order: PurchaseOrderDto) => closePurchaseOrder(order.id, order.version),
    onSuccess: async (order) => {
      await queryClient.invalidateQueries();
      setClosing(null);
      notify(`Đã đóng đơn ${order.po_number}`);
    },
  });

  const orders = query.data?.pages.flatMap((page) => page.items) ?? [];
  const columns = canClose ? 6 : 5;

  return (
    <>
      <PageHeader
        title="Đơn đặt hàng"
        actions={
          canCreate && (
            <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
              Tạo đơn đặt hàng
            </button>
          )
        }
      />

      <FilterBar>
        <FilterInput label="Số đơn" type="search" value={search} onChange={(e) => setSearch(e.target.value)} />
        <FilterSelect label="Trạng thái" value={status} onChange={(e) => setStatus(e.target.value as PoStatus | '')}>
          <option value="">Tất cả</option>
          {Object.entries(PO_STATUS).map(([value, label]) => (
            <option key={value} value={value}>
              {label.text}
            </option>
          ))}
        </FilterSelect>
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng đơn đặt hàng">
        <table className="ledger">
          <caption className="sr-only">Danh sách đơn đặt hàng, mới nhất trước</caption>
          <thead>
            <tr>
              <th scope="col">Số đơn</th>
              <th scope="col">Nhà cung cấp</th>
              <th scope="col">Ngày đặt</th>
              <th scope="col" className="num">
                Tiền hàng
              </th>
              <th scope="col">Trạng thái</th>
              {canClose && (
                <th scope="col">
                  <span className="sr-only">Thao tác</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {orders.length === 0 && (
              <EmptyRow columns={columns} loading={query.isLoading} failed={query.isError}>
                {poNumber || status ? 'Không có đơn nào khớp bộ lọc.' : 'Chưa có đơn đặt hàng nào.'}
              </EmptyRow>
            )}
            {orders.map((order) => {
              const expanded = expandedId === order.id;
              return (
                <Fragment key={order.id}>
                  <tr>
                    <th scope="row">
                      <button
                        type="button"
                        className="flex items-center gap-1.5 whitespace-nowrap text-left font-semibold text-pen hover:underline"
                        aria-expanded={expanded}
                        onClick={() => setExpandedId(expanded ? null : order.id)}
                      >
                        {expanded ? <ChevronDown size={18} aria-hidden /> : <ChevronRight size={18} aria-hidden />}
                        {order.po_number}
                      </button>
                    </th>
                    <td className="clip" title={nameOf(order.supplier_id)}>
                      {nameOf(order.supplier_id)}
                    </td>
                    <td className="date">{formatDate(order.order_date)}</td>
                    <td className="num">{formatMoney(order.total_amount, order.currency)}</td>
                    <td>
                      <Status label={PO_STATUS[order.status]} fallback={order.status} />
                    </td>
                    {canClose && (
                      <td className="text-right">
                        {order.status === 'OPEN' && (
                          <button
                            type="button"
                            className="btn btn-row"
                            onClick={() => {
                              close.reset();
                              setClosing(order);
                            }}
                            aria-label={`Đóng đơn ${order.po_number}`}
                          >
                            Đóng đơn
                          </button>
                        )}
                      </td>
                    )}
                  </tr>
                  {expanded && (
                    <tr>
                      <td colSpan={columns} className="!bg-slip-po !px-5 !py-4">
                        <OrderLines orderId={order.id} />
                      </td>
                    </tr>
                  )}
                </Fragment>
              );
            })}
          </tbody>
        </table>
      </LedgerScroll>
      <LoadMore
        hasMore={Boolean(query.hasNextPage)}
        loading={query.isFetchingNextPage}
        onLoad={() => query.fetchNextPage()}
        label="Xem thêm đơn đặt hàng"
      />

      {creating && (
        <CreateOrderDialog
          onClose={() => setCreating(false)}
          onCreated={(order) => {
            setCreating(false);
            setExpandedId(order.id);
            notify(`Đã tạo đơn đặt hàng ${order.po_number}`);
          }}
        />
      )}
      {closing && (
        <ReasonDialog
          title={`Đóng đơn ${closing.po_number}?`}
          confirmLabel="Đóng đơn"
          danger
          pending={close.isPending}
          error={asProblem(close.error)}
          onConfirm={() => close.mutate(closing)}
          onClose={() => setClosing(null)}
          onReload={async () => {
            await query.refetch();
            setClosing(null);
          }}
        >
          <p>Đơn đã đóng thì không nhập kho hay ghép hóa đơn vào được nữa, và không mở lại được.</p>
        </ReasonDialog>
      )}
    </>
  );
}

function OrderLines({ orderId }: { orderId: string }) {
  const query = useQuery({ queryKey: ['purchase-order', orderId], queryFn: () => getPurchaseOrder(orderId) });
  if (query.error) return <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />;
  if (!query.data) return <p className="text-ink-soft">Đang tải…</p>;
  const { lines = [], currency } = query.data;

  return (
    <table className="ledger">
      <caption className="sr-only">Dòng hàng của đơn {query.data.po_number}</caption>
      <thead>
        <tr>
          <th scope="col">Mặt hàng</th>
          <th scope="col" className="num">
            Đơn giá
          </th>
          <th scope="col" className="num">
            Thuế suất
          </th>
          <th scope="col" className="num">
            Đặt
          </th>
          <th scope="col" className="num">
            Đã nhập kho
          </th>
          <th scope="col">Đã dùng cho hóa đơn</th>
        </tr>
      </thead>
      <tbody>
        {lines.map((line) => (
          <tr key={line.id}>
            <th scope="row">
              {line.item_code}
              {line.description && <div className="font-normal">{line.description}</div>}
              {line.item_category && <div className="font-normal text-ink-soft">Nhóm hàng {line.item_category}</div>}
            </th>
            <td className="num">{formatMoney(line.unit_price, currency)}</td>
            <td className="num">{formatRate(line.vat_rate)}</td>
            <td className="num">{formatQty(line.ordered_qty)}</td>
            <td className="num">{formatQty(line.capacity?.received_qty)}</td>
            <td>
              <PoLineCapacityBar
                orderedQty={line.ordered_qty}
                allocatedQty={line.capacity?.allocated_qty ?? 0}
                reservedQty={line.capacity?.reserved_qty ?? 0}
                availableQty={line.capacity?.available_qty}
              />
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

interface OrderDraftLine extends DraftLine {
  item_category: string;
}

const newOrderLine = (): OrderDraftLine => ({ ...newLine(), item_category: '' });

function CreateOrderDialog({
  onClose,
  onCreated,
}: {
  onClose: () => void;
  onCreated: (order: PurchaseOrderDto) => void;
}) {
  const queryClient = useQueryClient();
  const { suppliers } = useSuppliers();
  const [poNumber, setPoNumber] = useState('');
  const [supplierId, setSupplierId] = useState('');
  const [orderDate, setOrderDate] = useState(todayLocal);
  const [currency, setCurrency] = useState<'VND' | 'USD'>('VND');
  const [lines, setLines] = useState<OrderDraftLine[]>(() => [newOrderLine()]);

  const create = useMutation({
    mutationFn: () =>
      createPurchaseOrder({
        po_number: poNumber.trim().toUpperCase(),
        supplier_id: supplierId,
        order_date: orderDate,
        currency,
        lines: lines.map((line, index) => ({
          line_no: index + 1,
          item_code: line.item_code.trim().toUpperCase(),
          item_category: line.item_category.trim() || undefined,
          description: line.description.trim() || undefined,
          ordered_qty: Number(line.qty),
          unit_price: Number(line.unit_price),
          vat_rate: Number(line.vat_rate),
        })),
      }),
    onSuccess: async (order) => {
      await queryClient.invalidateQueries();
      onCreated(order);
    },
  });

  return (
    <Dialog title="Tạo đơn đặt hàng" onClose={onClose} width="54rem">
      <ApiErrorAlert error={asProblem(create.error)} />
      <form
        className="space-y-6"
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          create.mutate();
        }}
      >
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="Số đơn đặt hàng"
            required
            maxLength={50}
            value={poNumber}
            onChange={(e) => setPoNumber(e.target.value)}
          />
          <SelectField label="Nhà cung cấp" required value={supplierId} onChange={(e) => setSupplierId(e.target.value)}>
            <option value="">Chọn nhà cung cấp</option>
            {suppliers.map((s) => (
              <option key={s.id} value={s.id}>
                {s.code} {s.name}
              </option>
            ))}
          </SelectField>
          <TextField
            label="Ngày đặt"
            type="date"
            required
            value={orderDate}
            onChange={(e) => setOrderDate(e.target.value)}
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
          createLine={newOrderLine}
          currency={currency}
          extra={(line, update) => (
            <TextField
              label="Nhóm hàng"
              hint="Để áp dụng chính sách dung sai riêng của nhóm"
              maxLength={100}
              value={line.item_category}
              onChange={(e) => update({ item_category: e.target.value })}
            />
          )}
        />

        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={create.isPending}>
            {create.isPending ? 'Đang lưu…' : 'Tạo đơn đặt hàng'}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
