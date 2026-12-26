import { apiClient, setResourceEtag } from './axiosClient';
import { CursorResponse, normalizeCursorResponse, unwrapEntity } from './types';

export type MatchStatus =
  | 'PROPOSED'
  | 'APPROVED'
  | 'POSTED'
  | 'REJECTED'
  | 'CANCELLED'
  | 'SUPERSEDED';
export type MatchSource = 'AUTO' | 'MANUAL';
export type AllocationState = 'NONE' | 'RESERVED' | 'ALLOCATED' | 'RELEASED';

export interface MatchLineDto {
  id: string;
  invoice_line_id: string;
  po_id: string;
  po_line_id: string;
  grn_line_id: string | null;
  matched_qty: string;
  invoice_unit_price: string;
  po_unit_price: string;
  matched_amount: string;
  qty_variance: string | null;
  qty_variance_pct: string | null;
  price_variance: string | null;
  price_variance_pct: string | null;
  confidence_score: string | null;
  within_tolerance: boolean;
}

export interface MatchProposalDto {
  id: string;
  invoice_id: string;
  status: MatchStatus | string;
  source: MatchSource | string;
  allocation_state: AllocationState | string;
  overall_confidence: string | null;
  tolerance_policy_id: string | null;
  has_variance_exception: boolean;
  summary_reason: string | null;
  proposed_by: string | null;
  approved_by: string | null;
  posted_by: string | null;
  line_count: number;
  exception_line_count: number;
  total_matched_amount: string;
  version: number | null;
  lines: MatchLineDto[];
}

export interface MatchExceptionSummaryDto {
  id?: string;
  type: string;
  severity?: string;
  status?: string;
  message: string;
}

export interface MatchRunResponseDto {
  invoice_id: string;
  invoice_status: string;
  invoice_version: number | null;
  match: MatchProposalDto | null;
  exceptions: MatchExceptionSummaryDto[];
  total_lines_processed: number;
  reserved_pair_count: number;
  capacity_exceeded_count: number;
  missing_po_count: number;
  missing_grn_count: number;
  variance_exception_count: number;
  overall_confidence: string | null;
  run_at: string | null;
}

export interface ManualAllocationLinePayload {
  invoice_line_id: string;
  po_line_id: string;
  grn_line_id?: string | null;
  qty: string;
}

export interface CreateManualMatchPayload {
  invoice_id: string;
  allocations: ManualAllocationLinePayload[];
  require_grn?: boolean;
  supplier_tax_code?: string;
}

function strOrNull(obj: Record<string, unknown>, snake: string, camel: string): string | null {
  const v = obj[snake] ?? obj[camel];
  return v !== undefined && v !== null ? String(v) : null;
}

function strOrZero(obj: Record<string, unknown>, snake: string, camel: string): string {
  return strOrNull(obj, snake, camel) ?? '0';
}

function numOrZero(obj: Record<string, unknown>, snake: string, camel: string): number {
  const v = obj[snake] ?? obj[camel];
  const n = Number(v);
  return Number.isFinite(n) ? n : 0;
}

function boolVal(obj: Record<string, unknown>, snake: string, camel: string, fallback = false): boolean {
  const v = obj[snake] ?? obj[camel];
  return typeof v === 'boolean' ? v : fallback;
}

function normalizeMatchLine(raw: unknown): MatchLineDto {
  const l = (raw ?? {}) as Record<string, unknown>;
  return {
    id: strOrNull(l, 'id', 'id') ?? '',
    invoice_line_id: strOrNull(l, 'invoice_line_id', 'invoiceLineId') ?? '',
    po_id: strOrNull(l, 'po_id', 'poId') ?? '',
    po_line_id: strOrNull(l, 'po_line_id', 'poLineId') ?? '',
    grn_line_id: strOrNull(l, 'grn_line_id', 'grnLineId'),
    matched_qty: strOrZero(l, 'matched_qty', 'matchedQty'),
    invoice_unit_price: strOrZero(l, 'invoice_unit_price', 'invoiceUnitPrice'),
    po_unit_price: strOrZero(l, 'po_unit_price', 'poUnitPrice'),
    matched_amount: strOrZero(l, 'matched_amount', 'matchedAmount'),
    qty_variance: strOrNull(l, 'qty_variance', 'qtyVariance'),
    qty_variance_pct: strOrNull(l, 'qty_variance_pct', 'qtyVariancePct'),
    price_variance: strOrNull(l, 'price_variance', 'priceVariance'),
    price_variance_pct: strOrNull(l, 'price_variance_pct', 'priceVariancePct'),
    confidence_score: strOrNull(l, 'confidence_score', 'confidenceScore'),
    within_tolerance: boolVal(l, 'within_tolerance', 'withinTolerance', true),
  };
}

export function normalizeMatchProposal(raw: unknown): MatchProposalDto {
  const m = (raw ?? {}) as Record<string, unknown>;
  const rawLines = Array.isArray(m.lines) ? m.lines : [];
  const lines = rawLines.map(normalizeMatchLine);

  const exceptionLineCount =
    m.exception_line_count !== undefined || m.exceptionLineCount !== undefined
      ? numOrZero(m, 'exception_line_count', 'exceptionLineCount')
      : lines.filter((line) => !line.within_tolerance).length;

  const computedTotalAmount = lines.reduce(
    (sum, line) => sum + (Number(line.matched_amount) || 0),
    0
  );

  const rawVersion = m.version;
  const version =
    rawVersion !== undefined && rawVersion !== null && Number.isFinite(Number(rawVersion))
      ? Number(rawVersion)
      : null;

  return {
    id: strOrNull(m, 'id', 'id') ?? '',
    invoice_id: strOrNull(m, 'invoice_id', 'invoiceId') ?? '',
    status: strOrNull(m, 'status', 'status') ?? 'PROPOSED',
    source: strOrNull(m, 'source', 'source') ?? 'MANUAL',
    allocation_state: strOrNull(m, 'allocation_state', 'allocationState') ?? 'NONE',
    overall_confidence: strOrNull(m, 'overall_confidence', 'overallConfidence'),
    tolerance_policy_id: strOrNull(m, 'tolerance_policy_id', 'tolerancePolicyId'),
    has_variance_exception: boolVal(m, 'has_variance_exception', 'hasVarianceException', exceptionLineCount > 0),
    summary_reason: strOrNull(m, 'summary_reason', 'summaryReason'),
    proposed_by: strOrNull(m, 'proposed_by', 'proposedBy'),
    approved_by: strOrNull(m, 'approved_by', 'approvedBy'),
    posted_by: strOrNull(m, 'posted_by', 'postedBy'),
    line_count:
      m.line_count !== undefined || m.lineCount !== undefined
        ? numOrZero(m, 'line_count', 'lineCount')
        : lines.length,
    exception_line_count: exceptionLineCount,
    total_matched_amount:
      strOrNull(m, 'total_matched_amount', 'totalMatchedAmount') ?? String(computedTotalAmount),
    version,
    lines,
  };
}

function normalizeExceptionSummary(raw: unknown): MatchExceptionSummaryDto {
  const e = (raw ?? {}) as Record<string, unknown>;
  return {
    id: strOrNull(e, 'id', 'id') ?? undefined,
    type:
      strOrNull(e, 'exception_type', 'exceptionType') ??
      strOrNull(e, 'type', 'type') ??
      strOrNull(e, 'code', 'code') ??
      'EXCEPTION',
    severity: strOrNull(e, 'severity', 'severity') ?? undefined,
    status: strOrNull(e, 'status', 'status') ?? undefined,
    message:
      strOrNull(e, 'message', 'message') ??
      strOrNull(e, 'reason', 'reason') ??
      strOrNull(e, 'summary', 'summary') ??
      strOrNull(e, 'detail', 'detail') ??
      'Phát hiện ngoại lệ trong quá trình đối chiếu tự động.',
  };
}

function cacheMatchEtag(match: MatchProposalDto | null, headerEtag?: string): void {
  if (!match || !match.id) return;
  const effectiveEtag =
    headerEtag || (match.version !== null ? `"${match.version}"` : undefined);
  if (effectiveEtag) {
    setResourceEtag(`/api/matches/${match.id}`, effectiveEtag);
  }
}

export async function runAutoMatch(invoiceId: string): Promise<MatchRunResponseDto> {
  const response = await apiClient.post<unknown>(`/api/invoices/${invoiceId}/match-runs`);
  const raw = unwrapEntity<Record<string, unknown>>(response.data);
  const match = raw.match ? normalizeMatchProposal(raw.match) : null;
  cacheMatchEtag(match, response.headers['etag']);

  const rawExceptions = Array.isArray(raw.exceptions) ? raw.exceptions : [];
  const rawInvVersion = raw.invoice_version ?? raw.invoiceVersion;

  return {
    invoice_id: strOrNull(raw, 'invoice_id', 'invoiceId') ?? invoiceId,
    invoice_status: strOrNull(raw, 'invoice_status', 'invoiceStatus') ?? '',
    invoice_version:
      rawInvVersion !== undefined && rawInvVersion !== null && Number.isFinite(Number(rawInvVersion))
        ? Number(rawInvVersion)
        : null,
    match,
    exceptions: rawExceptions.map(normalizeExceptionSummary),
    total_lines_processed: numOrZero(raw, 'total_lines_processed', 'totalLinesProcessed'),
    reserved_pair_count: numOrZero(raw, 'reserved_pair_count', 'reservedPairCount'),
    capacity_exceeded_count: numOrZero(raw, 'capacity_exceeded_count', 'capacityExceededCount'),
    missing_po_count: numOrZero(raw, 'missing_po_count', 'missingPoCount'),
    missing_grn_count: numOrZero(raw, 'missing_grn_count', 'missingGrnCount'),
    variance_exception_count: numOrZero(raw, 'variance_exception_count', 'varianceExceptionCount'),
    overall_confidence: strOrNull(raw, 'overall_confidence', 'overallConfidence'),
    run_at: strOrNull(raw, 'run_at', 'runAt'),
  };
}

export async function listMatches(params?: {
  status?: MatchStatus;
  invoice_id?: string;
  limit?: number;
  cursor?: string;
}): Promise<CursorResponse<MatchProposalDto>> {
  const { data } = await apiClient.get<unknown>('/api/matches', { params });
  const normalized = normalizeCursorResponse<unknown>(data);
  const items = normalized.items.map(normalizeMatchProposal);
  for (const item of items) {
    cacheMatchEtag(item);
  }
  return {
    items,
    next_cursor: normalized.next_cursor,
    has_more: normalized.has_more,
  };
}

export async function getMatch(matchId: string): Promise<MatchProposalDto> {
  const response = await apiClient.get<unknown>(`/api/matches/${matchId}`);
  const match = normalizeMatchProposal(unwrapEntity(response.data));
  cacheMatchEtag(match, response.headers['etag']);
  return match;
}

export async function createManualMatch(
  payload: CreateManualMatchPayload
): Promise<MatchProposalDto> {
  const response = await apiClient.post<unknown>('/api/matches', payload);
  const match = normalizeMatchProposal(unwrapEntity(response.data));
  cacheMatchEtag(match, response.headers['etag']);
  return match;
}

export async function cancelMatch(
  matchId: string,
  reason: string,
  version?: number | null
): Promise<MatchProposalDto> {
  const headers: Record<string, string> = {};
  if (version !== undefined && version !== null) {
    headers['If-Match'] = `"${version}"`;
  }
  const response = await apiClient.post<unknown>(
    `/api/matches/${matchId}/cancel`,
    { reason: reason.trim() || 'Hủy đối chiếu' },
    { headers }
  );
  const match = normalizeMatchProposal(unwrapEntity(response.data));
  cacheMatchEtag(match, response.headers['etag']);
  return match;
}

/** Duyệt, từ chối hoặc ghi sổ đúng phiên bản người dùng đang xem. */
export async function decideMatch(
  match: Pick<MatchProposalDto, 'id' | 'version'>,
  action: 'approve' | 'reject' | 'post',
  note?: string
): Promise<void> {
  const text = note?.trim() || undefined;
  const body = action === 'approve' ? { comment: text } : action === 'reject' ? { reason: text } : {};
  await apiClient.post(`/api/matches/${match.id}/${action}`, body, {
    headers: { 'If-Match': `"${match.version ?? 0}"` },
  });
}
