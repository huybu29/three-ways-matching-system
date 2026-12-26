'use client';

import { FormEvent, useState } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterSelect, SelectField, TextAreaField, TextField } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { createGoodsReceipt, GoodsReceiptDto, listGoodsReceipts } from '@/lib/api/goodsReceipts';
import { fetchAllPages } from '@/lib/api/pagination';
import { getPurchaseOrder, listPurchaseOrders, PurchaseOrderLineDto } from '@/lib/api/purchaseOrders';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatDate, formatQty, todayLocal, toNumber } from '@/lib/format';
import { asProblem } from '@/lib/problem';
import { useSuppliers } from '@/lib/queries';

function useAllOrders() {
  const query = useQuery({
    queryKey: ['purchase-orders', 'all'],
    queryFn: () => fetchAllPages((page) => listPurchaseOrders(page)),
  });
  return query.data ?? [];
}

export default function GoodsReceiptsPage() {
  const { hasAnyRole } = useAuth();
  const canCreate = hasAnyRole(['ADMIN', 'MATCHER']);
  const { notify } = useNotice();
  const { nameOf } = useSuppliers();
  const orders = useAllOrders();
  const orderById = new Map(orders.map((o) => [o.id, o]));
  const [orderId, setOrderId] = useState('');
  const [creating, setCreating] = useState(false);

  const query = useInfiniteQuery({
    queryKey: ['goods-receipts', orderId],
    queryFn: ({ pageParam }) =>
      listGoodsReceipts({ purchase_order_id: orderId || undefined, limit: 50, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });
  const receipts = query.data?.pages.flatMap((page) => page.items) ?? [];

  return (
    <>
      <PageHeader
        title="Phiếu nhập kho"
        actions={
          canCreate && (
            <button type="button" className="btn btn-primary" onClick={() => setCreating(true)}>
              Tạo phiếu nhập kho
            </button>
          )
        }
      />

      <FilterBar>
        <FilterSelect label="Đơn đặt hàng" value={orderId} onChange={(e) => setOrderId(e.target.value)}>
          <option value="">Tất cả</option>
          {orders.map((o) => (
            <option key={o.id} value={o.id}>
              {o.po_number}
            </option>
          ))}
        </FilterSelect>
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng phiếu nhập kho">
        <table className="ledger">
          <caption className="sr-only">Danh sách phiếu nhập kho</caption>
          <thead>
            <tr>
              <th scope="col">Số phiếu</th>
              <th scope="col">Đơn đặt hàng</th>
              <th scope="col">Nhà cung cấp</th>
              <th scope="col">Ngày nhập</th>
              <th scope="col">Ghi chú</th>
            </tr>
          </thead>
          <tbody>
            {receipts.length === 0 && (
              <EmptyRow columns={5} loading={query.isLoading} failed={query.isError}>
                {orderId ? 'Đơn này chưa có phiếu nhập kho nào.' : 'Chưa có phiếu nhập kho nào.'}
              </EmptyRow>
            )}
            {receipts.map((r) => {
              const order = orderById.get(r.purchase_order_id);
              return (
                <tr key={r.id}>
                  <th scope="row" className="whitespace-nowrap">
                    {r.grn_number}
                  </th>
                  <td className="whitespace-nowrap">{order?.po_number}</td>
                  <td className="clip" title={order && nameOf(order.supplier_id)}>
                    {order && nameOf(order.supplier_id)}
                  </td>
                  <td className="date">{formatDate(r.received_date)}</td>
                  <td>
                    <div className="w-60">{r.notes}</div>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </LedgerScroll>
      <LoadMore
        hasMore={Boolean(query.hasNextPage)}
        loading={query.isFetchingNextPage}
        onLoad={() => query.fetchNextPage()}
        label="Xem thêm phiếu nhập kho"
      />

      {creating && (
        <CreateReceiptDialog
          onClose={() => setCreating(false)}
          onCreated={(receipt) => {
            setCreating(false);
            notify(`Đã tạo phiếu nhập kho ${receipt.grn_number}`);
          }}
        />
      )}
    </>
  );
}

function stillToReceive(line: PurchaseOrderLineDto): number {
  return Math.max(0, toNumber(line.ordered_qty) - toNumber(line.capacity?.received_qty));
}

function CreateReceiptDialog({
  onClose,
  onCreated,
}: {
  onClose: () => void;
  onCreated: (receipt: GoodsReceiptDto) => void;
}) {
  const queryClient = useQueryClient();
  const { nameOf } = useSuppliers();
  // Đơn đã ghi sổ một phần hoặc toàn bộ vẫn có thể còn hàng về, chỉ đơn đã đóng mới không nhập kho nữa
  const orders = useAllOrders().filter((o) => o.status !== 'CLOSED');
  const [grnNumber, setGrnNumber] = useState('');
  const [receivedDate, setReceivedDate] = useState(todayLocal);
  const [orderId, setOrderId] = useState('');
  const [notes, setNotes] = useState('');
  const [edited, setEdited] = useState<Record<string, string>>({});

  const orderQuery = useQuery({
    queryKey: ['purchase-order', orderId],
    queryFn: () => getPurchaseOrder(orderId),
    enabled: Boolean(orderId),
    staleTime: 0,
  });
  const lines = orderQuery.data?.lines ?? [];
  const qtyOf = (line: PurchaseOrderLineDto) => edited[line.id] ?? String(stillToReceive(line));

  const create = useMutation({
    mutationFn: () =>
      createGoodsReceipt({
        grn_number: grnNumber.trim().toUpperCase(),
        purchase_order_id: orderId,
        received_date: receivedDate,
        notes: notes.trim() || undefined,
        lines: lines
          .map((line) => ({ po_line_id: line.id, received_qty: toNumber(qtyOf(line)) }))
          .filter((line) => line.received_qty > 0),
      }),
    onSuccess: async (receipt) => {
      await queryClient.invalidateQueries();
      onCreated(receipt);
    },
  });

  return (
    <Dialog title="Tạo phiếu nhập kho" onClose={onClose} width="46rem">
      <ApiErrorAlert error={asProblem(create.error ?? orderQuery.error)} />
      <form
        className="space-y-5"
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          create.mutate();
        }}
      >
        <SelectField
          label="Đơn đặt hàng"
          required
          value={orderId}
          onChange={(e) => {
            setOrderId(e.target.value);
            setEdited({});
          }}
        >
          <option value="">Chọn đơn đặt hàng</option>
          {orders.map((o) => (
            <option key={o.id} value={o.id}>
              {o.po_number}, {nameOf(o.supplier_id)}
            </option>
          ))}
        </SelectField>

        {orderId && (
          <LedgerScroll label="Bảng dòng nhập kho">
            <table className="ledger">
              <caption className="mb-2 text-left font-bold">Số lượng nhận đợt này</caption>
              <thead>
                <tr>
                  <th scope="col">Mặt hàng</th>
                  <th scope="col" className="num">
                    Đặt
                  </th>
                  <th scope="col" className="num">
                    Đã nhận
                  </th>
                  <th scope="col" className="num">
                    Nhận đợt này
                  </th>
                </tr>
              </thead>
              <tbody>
                {lines.length === 0 && (
                  <EmptyRow columns={4} loading={orderQuery.isLoading}>
                    Đơn này không có dòng hàng nào.
                  </EmptyRow>
                )}
                {lines.map((line) => (
                  <tr key={line.id}>
                    <th scope="row">
                      {line.item_code}
                      {line.description && <div className="font-normal text-ink-soft">{line.description}</div>}
                    </th>
                    <td className="num">{formatQty(line.ordered_qty)}</td>
                    <td className="num">{formatQty(line.capacity?.received_qty)}</td>
                    <td className="w-40">
                      <TextField
                        label={`Số lượng nhận của ${line.item_code}`}
                        hideLabel
                        type="number"
                        numeric
                        min={0}
                        step="0.0001"
                        required
                        value={qtyOf(line)}
                        onChange={(e) => setEdited((prev) => ({ ...prev, [line.id]: e.target.value }))}
                      />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </LedgerScroll>
        )}

        <div className="grid gap-4 sm:grid-cols-2">
          <TextField
            label="Số phiếu nhập kho"
            required
            maxLength={50}
            value={grnNumber}
            onChange={(e) => setGrnNumber(e.target.value)}
          />
          <TextField
            label="Ngày nhập kho"
            type="date"
            required
            value={receivedDate}
            onChange={(e) => setReceivedDate(e.target.value)}
          />
        </div>
        <TextAreaField label="Ghi chú" rows={2} value={notes} onChange={(e) => setNotes(e.target.value)} />

        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={create.isPending || !orderQuery.data}>
            {create.isPending ? 'Đang lưu…' : 'Tạo phiếu nhập kho'}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
