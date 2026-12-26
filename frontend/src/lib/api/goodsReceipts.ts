import { apiClient } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export interface GoodsReceiptLineDto {
  id: string;
  po_line_id: string;
  received_qty: string;
  notes: string | null;
}

export interface GoodsReceiptDto {
  id: string;
  grn_number: string;
  purchase_order_id: string;
  received_date: string;
  notes: string | null;
  created_at: string;
  lines?: GoodsReceiptLineDto[];
}

export interface CreateGoodsReceiptPayload {
  grn_number: string;
  purchase_order_id: string;
  received_date: string;
  notes?: string;
  lines: Array<{
    po_line_id: string;
    received_qty: number;
    notes?: string;
  }>;
}

export async function listGoodsReceipts(params?: {
  purchase_order_id?: string;
  grn_number?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<GoodsReceiptDto>> {
  const { data } = await apiClient.get<CursorResponse<GoodsReceiptDto>>('/api/goods-receipts', {
    params,
  });
  return normalizeCursorResponse<GoodsReceiptDto>(data);
}

export async function getGoodsReceipt(id: string): Promise<GoodsReceiptDto> {
  const { data } = await apiClient.get<GoodsReceiptDto>(`/api/goods-receipts/${id}`);
  return unwrapEntity<GoodsReceiptDto>(data);
}

export async function createGoodsReceipt(
  payload: CreateGoodsReceiptPayload
): Promise<GoodsReceiptDto> {
  const { data } = await apiClient.post<GoodsReceiptDto>('/api/goods-receipts', payload);
  return unwrapEntity<GoodsReceiptDto>(data);
}