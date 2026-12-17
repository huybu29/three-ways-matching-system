import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse } from './types';

export type PoStatus = 'OPEN' | 'CLOSED';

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
    description?: string;
    ordered_qty: number;
    unit_price: number;
    vat_rate: number;
  }>;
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
  return data;
}

export async function getPurchaseOrder(id: string): Promise<PurchaseOrderDto> {
  const response = await apiClient.get<PurchaseOrderDto>(`/api/purchase-orders/${id}`);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/purchase-orders/${id}`, etag);
  } else if (typeof response.data.version === 'number') {
    setResourceEtag(`/api/purchase-orders/${id}`, `"${response.data.version}"`);
  }
  return response.data;
}

export async function createPurchaseOrder(
  payload: CreatePurchaseOrderPayload
): Promise<PurchaseOrderDto> {
  const { data } = await apiClient.post<PurchaseOrderDto>('/api/purchase-orders', payload);
  return data;
}

export async function closePurchaseOrder(id: string): Promise<PurchaseOrderDto> {
  const { data } = await apiClient.post<PurchaseOrderDto>(`/api/purchase-orders/${id}/close`);
  return data;
}