import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export type PoStatus = 'OPEN' | 'PARTIALLY_INVOICED' | 'FULLY_INVOICED' | 'CLOSED';

export interface CapacitySnapshotDto {
  ordered_qty: string;
  received_qty: string;
  reserved_qty: string;
  allocated_qty: string;
  available_qty: string;
}

export interface PurchaseOrderLineDto {
  id: string;
  line_no: number;
  item_code: string;
  item_category?: string | null;
  description: string | null;
  ordered_qty: string;
  unit_price: string;
  vat_rate: string;
  line_amount: string;
  capacity?: CapacitySnapshotDto;
}

export interface PurchaseOrderDto {
  id: string;
  po_number: string;
  supplier_id: string;
  order_date: string;
  currency: 'VND' | 'USD';
  status: PoStatus;
  total_amount: string;
  version: number;
  created_at: string;
  lines?: PurchaseOrderLineDto[];
}

export interface CreatePurchaseOrderPayload {
  po_number: string;
  supplier_id: string;
  order_date: string;
  currency: 'VND' | 'USD';
  lines: Array<{
    line_no: number;
    item_code: string;
    item_category?: string;
    description?: string;
    ordered_qty: number;
    unit_price: number;
    vat_rate: number;
  }>;
}

function normalizeCapacity(raw: unknown): CapacitySnapshotDto | undefined {
  if (!raw || typeof raw !== 'object') return undefined;
  const c = raw as Record<string, unknown>;
  const pick = (snake: string, camel: string): string => {
    const val = c[snake] ?? c[camel];
    return val !== undefined && val !== null ? String(val) : '0';
  };

  const orderedQty = pick('ordered_qty', 'orderedQty');
  const receivedQty = pick('received_qty', 'receivedQty');
  const reservedQty = pick('reserved_qty', 'reservedQty');
  const allocatedQty = pick('allocated_qty', 'allocatedQty');

  const rawAvailable = c['available_qty'] ?? c['availableQty'];
  const availableQty =
    rawAvailable !== undefined && rawAvailable !== null
      ? String(rawAvailable)
      : String(
          Math.max(0, Number(orderedQty) - Number(allocatedQty) - Number(reservedQty))
        );

  return {
    ordered_qty: orderedQty,
    received_qty: receivedQty,
    reserved_qty: reservedQty,
    allocated_qty: allocatedQty,
    available_qty: availableQty,
  };
}

export async function listPurchaseOrders(params?: {
  supplier_id?: string;
  status?: PoStatus;
  po_number?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<PurchaseOrderDto>> {
  const { data } = await apiClient.get<CursorResponse<PurchaseOrderDto>>('/api/purchase-orders', {
    params,
  });
  return normalizeCursorResponse<PurchaseOrderDto>(data);
}

export async function getLineCapacity(
  poId: string,
  lineId: string
): Promise<CapacitySnapshotDto | undefined> {
  const { data } = await apiClient.get<unknown>(
    `/api/purchase-orders/${poId}/lines/${lineId}/capacity`
  );
  return normalizeCapacity(unwrapEntity(data));
}

export async function getPurchaseOrder(id: string): Promise<PurchaseOrderDto> {
  const response = await apiClient.get<PurchaseOrderDto>(`/api/purchase-orders/${id}`);
  const po = unwrapEntity<PurchaseOrderDto>(response.data);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/purchase-orders/${id}`, etag);
  } else if (typeof po.version === 'number') {
    setResourceEtag(`/api/purchase-orders/${id}`, `"${po.version}"`);
  }

  if (po.lines && po.lines.length > 0) {
    const linesWithCapacity = await Promise.all(
      po.lines.map(async (line) => {
        const normalizedExisting = normalizeCapacity(line.capacity);
        if (normalizedExisting) {
          return { ...line, capacity: normalizedExisting };
        }
        try {
          const capacity = await getLineCapacity(id, line.id);
          return { ...line, capacity };
        } catch {
          return line;
        }
      })
    );
    return { ...po, lines: linesWithCapacity };
  }

  return po;
}

export async function createPurchaseOrder(
  payload: CreatePurchaseOrderPayload
): Promise<PurchaseOrderDto> {
  const { data } = await apiClient.post<PurchaseOrderDto>('/api/purchase-orders', payload);
  return unwrapEntity<PurchaseOrderDto>(data);
}

export async function closePurchaseOrder(id: string, version: number): Promise<PurchaseOrderDto> {
  setResourceEtag(`/api/purchase-orders/${id}`, `"${version}"`);
  const { data } = await apiClient.post<PurchaseOrderDto>(`/api/purchase-orders/${id}/close`);
  return unwrapEntity<PurchaseOrderDto>(data);
}