import { useQueries, useQuery } from '@tanstack/react-query';
import { listExceptions } from './api/exceptions';
import { getInvoice, InvoiceDto } from './api/invoices';
import { getGoodsReceipt, GoodsReceiptDto, listGoodsReceipts } from './api/goodsReceipts';
import { fetchAllPages } from './api/pagination';
import { getPurchaseOrder, PurchaseOrderDto } from './api/purchaseOrders';
import { listSuppliers, SupplierDto } from './api/suppliers';

/** Danh mục nhà cung cấp dùng chung cho ô chọn và để hiện tên thay cho mã. */
export function useSuppliers() {
  const query = useQuery({
    queryKey: ['suppliers', 'all'],
    queryFn: () => fetchAllPages((page) => listSuppliers(page)),
    staleTime: 60_000,
  });
  const suppliers: SupplierDto[] = query.data ?? [];
  const byId = new Map(suppliers.map((s) => [s.id, s]));
  return {
    suppliers,
    isLoading: query.isLoading,
    nameOf: (id: string) => byId.get(id)?.name ?? '',
    byId,
  };
}

/** API danh sách không trả các dòng nhập kho, nên phải đọc chi tiết từng phiếu. */
export async function fetchReceiptsWithLines(purchaseOrderId: string): Promise<GoodsReceiptDto[]> {
  const receipts = await fetchAllPages((page) =>
    listGoodsReceipts({ purchase_order_id: purchaseOrderId, ...page })
  );
  return Promise.all(receipts.map((receipt) => getGoodsReceipt(receipt.id)));
}

/** Chi tiết đơn đặt hàng kèm phiếu nhập kho của từng đơn. */
export function usePurchaseOrders(ids: string[]) {
  const unique = Array.from(new Set(ids.filter(Boolean)));
  const orderQueries = useQueries({
    queries: unique.map((id) => ({
      queryKey: ['purchase-order', id],
      queryFn: () => getPurchaseOrder(id),
    })),
  });
  const receiptQueries = useQueries({
    queries: unique.map((id) => ({
      queryKey: ['receipts-of-order', id],
      queryFn: () => fetchReceiptsWithLines(id),
    })),
  });

  return {
    orders: orderQueries.map((q) => q.data).filter((o): o is PurchaseOrderDto => Boolean(o)),
    receipts: receiptQueries.flatMap((q) => q.data ?? []),
    isLoading: orderQueries.some((q) => q.isLoading) || receiptQueries.some((q) => q.isLoading),
  };
}

/** Mọi ngoại lệ đang mở. API chưa lọc được theo hóa đơn nên lọc ở đây. */
export function useOpenExceptions() {
  const query = useQuery({
    queryKey: ['exceptions', 'open-all'],
    queryFn: () => fetchAllPages((page) => listExceptions({ status: 'OPEN', ...page })),
  });
  const all = query.data ?? [];
  return {
    all,
    ofInvoice: (invoiceId: string) => all.filter((ex) => ex.invoiceId === invoiceId),
  };
}

/** Hóa đơn theo mã, dùng để hiện số hóa đơn thay cho mã khi API chỉ trả mã. */
export function useInvoicesById(ids: string[]): Map<string, InvoiceDto> {
  const unique = Array.from(new Set(ids.filter(Boolean)));
  const queries = useQueries({
    queries: unique.map((id) => ({
      queryKey: ['invoice', id],
      queryFn: () => getInvoice(id),
      staleTime: 30_000,
      retry: false,
    })),
  });
  return new Map(queries.flatMap((q) => (q.data ? [[q.data.id, q.data] as const] : [])));
}
