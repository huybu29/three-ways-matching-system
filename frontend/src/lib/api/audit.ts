import { apiClient } from './axiosClient';
import { CursorResponse, normalizeCursorResponse } from './types';

export interface AuditLogDto {
  id: number;
  occurred_at: string;
  actor_id: string | null;
  /** Trống khi hệ thống tự ghi hoặc người dùng không còn tồn tại. */
  actor_username: string | null;
  actor_roles: string[] | null;
  action: string;
  entity_type: string;
  entity_id: string;
  before_data: Record<string, unknown> | null;
  after_data: Record<string, unknown> | null;
  request_id: string | null;
  ip_address: string | null;
}

export async function listAuditLogs(params?: {
  entity_type?: string;
  entity_id?: string;
  actor_id?: string;
  actor_username?: string;
  from?: string;
  to?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<AuditLogDto>> {
  const { data } = await apiClient.get('/api/audit-logs', { params });
  return normalizeCursorResponse<AuditLogDto>(data);
}
