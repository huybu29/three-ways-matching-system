import { apiClient } from './axiosClient';
import { ResolutionAction } from '../labels';
import { CursorResponse, normalizeCursorResponse } from './types';

export interface MatchExceptionDto {
  id: string;
  invoiceId: string;
  invoiceLineId: string | null;
  poLineId: string | null;
  matchId: string | null;
  exceptionType: string;
  status: 'OPEN' | 'RESOLVED' | 'WAIVED' | 'DISMISSED';
  message: string;
  details: Record<string, unknown> | null;
  resolutionNote: string | null;
  resolvedAt: string | null;
  version: number;
}

export async function listExceptions(params?: {
  status?: string;
  type?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<MatchExceptionDto>> {
  const { data } = await apiClient.get('/api/exceptions', { params });
  return normalizeCursorResponse<MatchExceptionDto>(data);
}

export async function resolveException(
  exception: MatchExceptionDto,
  action: ResolutionAction,
  comment: string
): Promise<void> {
  await apiClient.post(
    `/api/exceptions/${exception.id}/resolve`,
    { action, comment: comment.trim() || undefined },
    { headers: { 'If-Match': `"${exception.version}"` } }
  );
}
