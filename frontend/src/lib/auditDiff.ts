import { AuditLogDto } from './api/audit';
import { formatDate, formatMoney, formatPercent, formatQty } from './format';
import {
  EXCEPTION_STATUS,
  exceptionLabel,
  INVOICE_STATUS,
  MATCH_STATUS,
  PO_STATUS,
  resolutionNoteText,
  StatusLabel,
} from './labels';

type Data = Record<string, unknown>;

const FIELD_LABEL: Record<string, string> = {
  status: 'Trạng thái',
  status_reason: 'Lý do',
  summary_reason: 'Ghi chú',
  resolution_note: 'Ghi chú xử lý',
  message: 'Nội dung',
  exception_type: 'Loại ngoại lệ',
  source: 'Cách ghép',
  code: 'Mã',
  name: 'Tên',
  tax_code: 'Mã số thuế',
  supplier_tax_code: 'Mã số thuế',
  address: 'Địa chỉ',
  po_number: 'Số đơn đặt hàng',
  grn_number: 'Số phiếu nhập kho',
  invoice_series: 'Ký hiệu hóa đơn',
  invoice_number: 'Số hóa đơn',
  issue_date: 'Ngày hóa đơn',
  order_date: 'Ngày đặt',
  received_date: 'Ngày nhận',
  currency: 'Loại tiền',
  subtotal: 'Tiền hàng',
  vat_amount: 'Tiền thuế',
  total: 'Tổng thanh toán',
  total_amount: 'Tổng tiền',
  total_matched_amount: 'Tiền đã ghép',
  notes: 'Ghi chú',
  is_active: 'Đang áp dụng',
  is_default: 'Chính sách mặc định',
  require_grn: 'Bắt buộc phiếu nhập kho',
  item_category: 'Nhóm hàng',
  min_amount: 'Hóa đơn từ',
  max_amount: 'Hóa đơn đến',
  qty_tolerance_pct: 'Lệch số lượng',
  price_tolerance_pct: 'Lệch đơn giá',
  amount_tolerance_abs: 'Lệch thành tiền',
  has_variance_exception: 'Có mức lệch',
};

const STATUS_LABEL: Record<string, Record<string, StatusLabel>> = {
  INVOICE: INVOICE_STATUS,
  MATCH: MATCH_STATUS,
  MATCH_EXCEPTION: EXCEPTION_STATUS,
  PURCHASE_ORDER: PO_STATUS,
};

/** Dữ liệu trước và sau có lúc đặt tên khóa khác kiểu nhau, đưa về cùng một kiểu để so được. */
function normalize(data: Data | null): Data {
  if (!data) return {};
  const source = (data.body && typeof data.body === 'object' ? data.body : data) as Data;
  const out: Data = {};
  for (const [key, value] of Object.entries(source)) {
    const snake = key.replace(/[A-Z]/g, (c) => `_${c.toLowerCase()}`);
    out[snake === 'active' ? 'is_active' : snake === 'default' ? 'is_default' : snake] = value;
  }
  return out;
}

function show(entity: string, field: string, value: unknown): string {
  if (value === null || value === undefined || value === '') return '';
  if (typeof value === 'boolean') return value ? 'Có' : 'Không';
  if (field === 'status') return STATUS_LABEL[entity]?.[String(value)]?.text ?? String(value);
  if (field === 'exception_type') return exceptionLabel(String(value));
  if (field === 'source') return value === 'MANUAL' ? 'Ghép tay' : value === 'AUTO' ? 'Ghép tự động' : String(value);
  if (field.endsWith('_date')) return formatDate(String(value));
  if (field.endsWith('_pct')) return formatPercent(value as number);
  // Cùng một số nhưng có lúc được lưu dạng 10000, có lúc dạng "10000.0000"
  if (typeof value === 'number' || /^-?\d+\.\d{4}$/.test(String(value))) {
    return field.includes('qty') ? formatQty(value as number) : formatMoney(value as number);
  }
  return resolutionNoteText(String(value));
}

export interface AuditChange {
  field: string;
  label: string;
  before: string;
  after: string;
}

/** Ghi chú và lý do sinh ra cùng lúc với thao tác, nên vẫn cần hiện dù bản trước không có. */
const REASON_FIELDS = new Set(['status_reason', 'summary_reason', 'resolution_note']);

/**
 * Các trường người dùng hiểu được và có thay đổi. Bản ghi tạo mới thì trả mọi trường có giá trị.
 * Bản trước đôi khi chỉ lưu một phần dữ liệu: trường không được lưu thì không coi là đã thay đổi.
 */
export function auditChanges(log: AuditLogDto): AuditChange[] {
  const before = normalize(log.before_data);
  const after = normalize(log.after_data);
  const comparable = (field: string) => !log.before_data || field in before || REASON_FIELDS.has(field);
  return Object.entries(FIELD_LABEL)
    .filter(([field]) => comparable(field))
    .map(([field, label]) => ({
      field,
      label,
      before:
        log.before_data && !(field in before) && field in after && after[field]
          ? 'Không được ghi lại'
          : show(log.entity_type, field, before[field]),
      after: field in after ? show(log.entity_type, field, after[field]) : show(log.entity_type, field, before[field]),
    }))
    .filter((change) => change.before !== change.after);
}

/** Tên chứng từ để người đọc nhận ra, ví dụ số hóa đơn. */
export function auditSubject(log: AuditLogDto): { text: string; invoiceId: string | null } {
  const data = { ...normalize(log.before_data), ...normalize(log.after_data) };
  if (data.invoice_number) return { text: `${data.invoice_series}-${data.invoice_number}`, invoiceId: null };
  const own = data.po_number ?? data.grn_number;
  if (own) return { text: String(own), invoiceId: null };
  if (data.name) return { text: data.code ? `${data.code} ${data.name}` : String(data.name), invoiceId: null };
  return { text: '', invoiceId: typeof data.invoice_id === 'string' ? data.invoice_id : null };
}
