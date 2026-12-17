import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export type InvoiceStatus =
  | 'RECEIVED'
  | 'MATCHED'
  | 'EXCEPTION'
  | 'APPROVED'
  | 'POSTED'
  | 'VOID';

export interface InvoiceLineDto {
  id: string;
  line_no: number;
  po_line_id: string | null;
  item_code: string;
  description: string | null;
  qty: string;
  unit_price: string;
  vat_rate: string;
  line_amount: string;
  vat_amount: string;
  total_amount: string;
}

export interface InvoiceDto {
  id: string;
  supplier_id: string;
  purchase_order_id: string | null;
  invoice_series: string;
  invoice_number: string;
  issue_date: string;
  currency: 'VND' | 'USD';
  status: InvoiceStatus;
  status_reason: string | null;
  subtotal: string;
  vat_amount: string;
  total: string;
  version: number;
  created_at: string;
  lines?: InvoiceLineDto[];
}

export interface CreateInvoicePayload {
  supplier_id: string;
  purchase_order_id?: string | null;
  invoice_series: string;
  invoice_number: string;
  issue_date: string;
  currency: 'VND' | 'USD';
  subtotal: number;
  vat_amount: number;
  total: number;
  lines: Array<{
    line_no: number;
    po_line_id?: string | null;
    item_code: string;
    description?: string;
    qty: number;
    unit_price: number;
    vat_rate: number;
  }>;
}

export async function listInvoices(params?: {
  status?: InvoiceStatus;
  supplier_id?: string;
  issue_date_from?: string;
  issue_date_to?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<InvoiceDto>> {
  const { data } = await apiClient.get<CursorResponse<InvoiceDto>>('/api/invoices', {
    params,
  });
  return normalizeCursorResponse<InvoiceDto>(data);
}

export async function getInvoice(id: string): Promise<InvoiceDto> {
  const response = await apiClient.get<InvoiceDto>(`/api/invoices/${id}`);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/invoices/${id}`, etag);
  } else if (typeof response.data.version === 'number') {
    setResourceEtag(`/api/invoices/${id}`, `"${response.data.version}"`);
  }
  return response.data;
}

export async function createInvoice(payload: CreateInvoicePayload): Promise<InvoiceDto> {
  const { data } = await apiClient.post<InvoiceDto>('/api/invoices', payload);
  return unwrapEntity<InvoiceDto>(data);
}

export async function voidInvoice(id: string, reason: string): Promise<InvoiceDto> {
  const { data } = await apiClient.post<InvoiceDto>(`/api/invoices/${id}/void`, { reason });
  return unwrapEntity<InvoiceDto>(data);
}