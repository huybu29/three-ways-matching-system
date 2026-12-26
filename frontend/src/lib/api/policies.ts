import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export interface TolerancePolicyDto {
  id: string;
  name: string;
  supplier_id: string | null;
  item_category: string | null;
  min_amount: string | null;
  max_amount: string | null;
  qty_tolerance_pct: string;
  price_tolerance_pct: string;
  amount_tolerance_abs: string;
  require_grn: boolean;
  is_default: boolean;
  is_active: boolean;
  version: number;
  created_at: string;
}

export interface TolerancePolicyPayload {
  name: string;
  supplier_id?: string | null;
  item_category?: string | null;
  min_amount?: string | null;
  max_amount?: string | null;
  qty_tolerance_pct: string;
  price_tolerance_pct: string;
  amount_tolerance_abs?: string;
  require_grn: boolean;
  is_default: boolean;
  is_active: boolean;
}

export async function listPolicies(params?: {
  supplier_id?: string;
  is_active?: boolean;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<TolerancePolicyDto>> {
  const { data } = await apiClient.get<CursorResponse<TolerancePolicyDto>>(
    '/api/tolerance-policies',
    { params }
  );
  return normalizeCursorResponse<TolerancePolicyDto>(data);
}

export async function getPolicy(id: string): Promise<TolerancePolicyDto> {
  const response = await apiClient.get<TolerancePolicyDto>(`/api/tolerance-policies/${id}`);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/tolerance-policies/${id}`, etag);
  } else if (typeof response.data.version === 'number') {
    setResourceEtag(`/api/tolerance-policies/${id}`, `"${response.data.version}"`);
  }
  return unwrapEntity<TolerancePolicyDto>(response.data);
}

export async function createPolicy(
  payload: TolerancePolicyPayload
): Promise<TolerancePolicyDto> {
  const { data } = await apiClient.post<TolerancePolicyDto>('/api/tolerance-policies', payload);
  return unwrapEntity<TolerancePolicyDto>(data);
}

export async function updatePolicy(
  id: string,
  payload: TolerancePolicyPayload
): Promise<TolerancePolicyDto> {
  const { data } = await apiClient.put<TolerancePolicyDto>(
    `/api/tolerance-policies/${id}`,
    payload
  );
  return unwrapEntity<TolerancePolicyDto>(data);
}