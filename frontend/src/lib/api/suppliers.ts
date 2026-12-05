import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse } from './types';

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
  const { data } = await apiClient.get<CursorResponse<SupplierDto>>('/api/suppliers', {
    params,
  });
  return data;
}

export async function getSupplier(id: string): Promise<SupplierDto> {
  const response = await apiClient.get<SupplierDto>(`/api/suppliers/${id}`);
  const etag = response.headers['etag'];
  if (etag) {
    setResourceEtag(`/api/suppliers/${id}`, etag);
  } else if (typeof response.data.version === 'number') {
    setResourceEtag(`/api/suppliers/${id}`, `"${response.data.version}"`);
  }
  return response.data;
}

export async function createSupplier(payload: SupplierPayload): Promise<SupplierDto> {
  const { data } = await apiClient.post<SupplierDto>('/api/suppliers', payload);
  return data;
}

export async function updateSupplier(id: string, payload: SupplierPayload): Promise<SupplierDto> {
  const { data } = await apiClient.put<SupplierDto>(`/api/suppliers/${id}`, payload);
  return data;
}