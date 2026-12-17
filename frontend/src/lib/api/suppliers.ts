import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export interface SupplierDto {
  id: string;
  code: string;
  name: string;
  tax_code: string;
  address: string | null;
  version?: number;
  created_at: string;
}

export interface SupplierPayload {
  code: string;
  name: string;
  tax_code: string;
  address?: string;
}

export async function listSuppliers(params?: {
  tax_code?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<SupplierDto>> {
  const { data } = await apiClient.get('/api/suppliers', { params });
  return normalizeCursorResponse<SupplierDto>(data);
}

export async function getSupplier(id: string): Promise<SupplierDto> {
  const response = await apiClient.get(`/api/suppliers/${id}`);
  const entity = unwrapEntity<SupplierDto>(response.data);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/suppliers/${id}`, etag);
  } else if (typeof entity.version === 'number') {
    setResourceEtag(`/api/suppliers/${id}`, `"${entity.version}"`);
  }
  return entity;
}

export async function createSupplier(payload: SupplierPayload): Promise<SupplierDto> {
  const { data } = await apiClient.post('/api/suppliers', payload);
  return unwrapEntity<SupplierDto>(data);
}

export async function updateSupplier(id: string, payload: SupplierPayload): Promise<SupplierDto> {
  const { data } = await apiClient.put(`/api/suppliers/${id}`, payload);
  return unwrapEntity<SupplierDto>(data);
}