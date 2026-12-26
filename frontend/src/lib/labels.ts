import { UserRole } from './api/types';
import { formatQty, formatRate } from './format';

/** Hình ký hiệu đi kèm chữ, để trạng thái không chỉ phân biệt bằng màu. */
export type Tone = 'waiting' | 'active' | 'done' | 'problem' | 'closed';

export interface StatusLabel {
  text: string;
  tone: Tone;
}

export const INVOICE_STATUS: Record<string, StatusLabel> = {
  RECEIVED: { text: 'Chưa đối chiếu', tone: 'waiting' },
  MATCHING: { text: 'Đang đối chiếu', tone: 'active' },
  EXCEPTION: { text: 'Có ngoại lệ', tone: 'problem' },
  MATCHED: { text: 'Chờ duyệt', tone: 'active' },
  APPROVED: { text: 'Chờ ghi sổ', tone: 'active' },
  POSTED: { text: 'Đã ghi sổ', tone: 'done' },
  REJECTED: { text: 'Bị từ chối', tone: 'problem' },
  VOID: { text: 'Đã hủy', tone: 'closed' },
};

export const PO_STATUS: Record<string, StatusLabel> = {
  OPEN: { text: 'Đang mở', tone: 'waiting' },
  PARTIALLY_INVOICED: { text: 'Ghi sổ một phần', tone: 'active' },
  FULLY_INVOICED: { text: 'Ghi sổ đủ', tone: 'done' },
  CLOSED: { text: 'Đã đóng', tone: 'closed' },
};

export const MATCH_STATUS: Record<string, StatusLabel> = {
  PROPOSED: { text: 'Chờ duyệt', tone: 'active' },
  APPROVED: { text: 'Chờ ghi sổ', tone: 'active' },
  POSTED: { text: 'Đã ghi sổ', tone: 'done' },
  REJECTED: { text: 'Bị từ chối', tone: 'problem' },
  CANCELLED: { text: 'Đã hủy', tone: 'closed' },
  SUPERSEDED: { text: 'Đã thay thế', tone: 'closed' },
};

export const EXCEPTION_STATUS: Record<string, StatusLabel> = {
  OPEN: { text: 'Chưa xử lý', tone: 'problem' },
  RESOLVED: { text: 'Đã xử lý', tone: 'done' },
  WAIVED: { text: 'Đã chấp nhận', tone: 'done' },
  DISMISSED: { text: 'Đã bỏ qua', tone: 'closed' },
};

export const POLICY_STATUS = {
  active: { text: 'Đang áp dụng', tone: 'done' },
  inactive: { text: 'Đã tắt', tone: 'closed' },
} as const satisfies Record<string, StatusLabel>;

export const ROLE_LABEL: Record<UserRole, string> = {
  ADMIN: 'Quản trị',
  MATCHER: 'Đối chiếu',
  APPROVER: 'Duyệt',
  POSTER: 'Ghi sổ',
  AUDITOR: 'Kiểm toán',
};

const ACTOR_LABEL: Record<UserRole, string> = {
  ADMIN: 'Quản trị viên',
  MATCHER: 'Người đối chiếu',
  APPROVER: 'Người duyệt',
  POSTER: 'Người ghi sổ',
  AUDITOR: 'Kiểm toán viên',
};

/** Gọi người thực hiện theo vai trò, vì API nhật ký không trả tên. */
export function actorName(roles: readonly string[]): string {
  const known = new Set(roles.map((r) => r.toUpperCase().replace(/^ROLE_/, '')));
  return Array.from(known, (r) => ACTOR_LABEL[r as UserRole] ?? r).join(', ') || 'Người dùng';
}

export function roleNames(roles: readonly string[]): string {
  return roles.map((r) => ROLE_LABEL[r.toUpperCase() as UserRole] ?? r).join(', ');
}

export type ResolutionAction =
  | 'OVERRIDE_TOLERANCE'
  | 'REQUEST_CREDIT_NOTE'
  | 'REQUEST_GRN'
  | 'REMATCH'
  | 'DISMISS';

export const RESOLUTION: Record<
  ResolutionAction,
  { label: string; effect: string; done: string; needsReason: boolean }
> = {
  OVERRIDE_TOLERANCE: {
    label: 'Chấp nhận mức lệch',
    effect: 'Giữ đối chiếu và chuyển sang chờ duyệt. Lý do được lưu vào nhật ký.',
    done: 'Đã chấp nhận mức lệch',
    needsReason: true,
  },
  REMATCH: {
    label: 'Đối chiếu lại',
    effect: 'Chạy đối chiếu tự động cho hóa đơn này ngay bây giờ.',
    done: 'Đã đối chiếu lại',
    needsReason: false,
  },
  REQUEST_GRN: {
    label: 'Chờ nhập kho',
    effect: 'Ngoại lệ vẫn mở. Khi có phiếu nhập kho mới, dòng này sẽ được nhắc đối chiếu lại.',
    done: 'Đã chuyển sang chờ nhập kho',
    needsReason: false,
  },
  REQUEST_CREDIT_NOTE: {
    label: 'Yêu cầu nhà cung cấp điều chỉnh',
    effect: 'Đóng ngoại lệ và ghi nhận đã yêu cầu chứng từ điều chỉnh.',
    done: 'Đã ghi nhận yêu cầu điều chỉnh',
    needsReason: false,
  },
  DISMISS: {
    label: 'Bỏ qua',
    effect: 'Đóng ngoại lệ, không thay đổi chứng từ. Lý do được lưu vào nhật ký.',
    done: 'Đã bỏ qua ngoại lệ',
    needsReason: true,
  },
};

/** Khi người xử lý không ghi chú, máy chủ tự lưu "Action: REMATCH"; đổi sang tên cách xử lý. */
export function resolutionNoteText(note: string): string {
  const action = /^Action: (\w+)$/.exec(note)?.[1];
  return action && action in RESOLUTION ? RESOLUTION[action as ResolutionAction].label : note;
}

interface ExceptionGuide {
  label: string;
  /** Việc nên làm, viết cho người xử lý. */
  advice: string;
  /** Cách xử lý, cách hay dùng nhất đứng đầu. */
  actions: ResolutionAction[];
}

const VARIANCE_ACTIONS: ResolutionAction[] = [
  'OVERRIDE_TOLERANCE',
  'REQUEST_CREDIT_NOTE',
  'REMATCH',
  'DISMISS',
];

export const EXCEPTION: Record<string, ExceptionGuide> = {
  PRICE_VARIANCE: {
    label: 'Lệch đơn giá',
    advice: 'Hỏi bộ phận mua hàng xem giá mới đã được thỏa thuận chưa. Nếu rồi, chấp nhận mức lệch và ghi rõ căn cứ.',
    actions: VARIANCE_ACTIONS,
  },
  QTY_VARIANCE: {
    label: 'Lệch số lượng',
    advice: 'Kiểm tra số lượng thực nhận. Nếu kho còn thiếu phiếu, nhập kho bổ sung rồi đối chiếu lại.',
    actions: ['REMATCH', 'REQUEST_GRN', 'OVERRIDE_TOLERANCE', 'REQUEST_CREDIT_NOTE', 'DISMISS'],
  },
  AMOUNT_VARIANCE: {
    label: 'Lệch thành tiền',
    advice: 'Thường đi cùng lệch giá hoặc lệch số lượng. Xử lý nguyên nhân đó thì ngoại lệ này đóng theo.',
    actions: VARIANCE_ACTIONS,
  },
  MISSING_GRN: {
    label: 'Chưa nhập kho',
    advice: 'Hàng đã về thì tạo phiếu nhập kho trước, rồi chọn đối chiếu lại.',
    actions: ['REMATCH', 'REQUEST_GRN', 'DISMISS'],
  },
  MISSING_PO: {
    label: 'Không có đơn đặt hàng',
    advice: 'Tạo đơn đặt hàng và phiếu nhập kho còn thiếu rồi đối chiếu lại, hoặc ghép tay hóa đơn vào đơn đặt hàng đúng.',
    actions: ['REMATCH', 'DISMISS'],
  },
  NO_CANDIDATE_PO: {
    label: 'Không tìm được đơn phù hợp',
    advice: 'Kiểm tra mã hàng và nhà cung cấp, hoặc ghép tay hóa đơn vào đơn đặt hàng đúng.',
    actions: ['REMATCH', 'DISMISS'],
  },
  CAPACITY_EXCEEDED: {
    label: 'Vượt hạn mức đơn hàng',
    advice: 'Một hóa đơn khác đã giữ hết số lượng của đơn. Hủy đối chiếu đang giữ chỗ rồi đối chiếu lại, hoặc hủy hóa đơn này.',
    actions: ['REMATCH', 'REQUEST_CREDIT_NOTE', 'DISMISS'],
  },
  DUPLICATE_INVOICE: {
    label: 'Hóa đơn trùng',
    advice: 'Có người đã nhập lại hóa đơn này và bị từ chối. Bản gốc không bị ảnh hưởng, bỏ qua rồi đối chiếu như bình thường.',
    actions: ['DISMISS', 'REMATCH'],
  },
  TAX_RATE_MISMATCH: {
    label: 'Sai thuế suất',
    advice: 'So thuế suất với quy định đang áp dụng cho mặt hàng. Hóa đơn đúng thì bỏ qua kèm lý do, sai thì yêu cầu điều chỉnh.',
    actions: ['DISMISS', 'REQUEST_CREDIT_NOTE', 'REMATCH'],
  },
  TAX_CODE_MISMATCH: {
    label: 'Sai mã số thuế',
    advice: 'Danh mục sai thì sửa mã số thuế nhà cung cấp rồi đối chiếu lại. Hóa đơn sai thì hủy để nhà cung cấp xuất lại. Bỏ qua không giải quyết được, vì lần sau vẫn báo lại.',
    actions: ['REMATCH', 'REQUEST_CREDIT_NOTE', 'DISMISS'],
  },
  CURRENCY_MISMATCH: {
    label: 'Khác loại tiền',
    advice: 'Hóa đơn và đơn đặt hàng phải cùng loại tiền. Yêu cầu nhà cung cấp xuất lại hoặc chọn đúng đơn đặt hàng.',
    actions: ['REQUEST_CREDIT_NOTE', 'REMATCH', 'DISMISS'],
  },
};

/** Máy chủ ghi số dạng 12.0000 trong câu mô tả; viết lại theo cách người Việt đọc. */
export function exceptionMessage(ex: { exceptionType: string; message: string }): string {
  const show = ex.exceptionType === 'TAX_RATE_MISMATCH' ? formatRate : formatQty;
  return ex.message.replace(/\b\d+\.\d{4}\b/g, (n) => show(n));
}

export function exceptionLabel(type: string): string {
  return EXCEPTION[type]?.label ?? type;
}

export const ENTITY_LABEL: Record<string, string> = {
  MATCH: 'Đối chiếu',
  INVOICE: 'Hóa đơn',
  MATCH_EXCEPTION: 'Ngoại lệ',
  PURCHASE_ORDER: 'Đơn đặt hàng',
  GOODS_RECEIPT: 'Phiếu nhập kho',
  SUPPLIER: 'Nhà cung cấp',
  POLICY: 'Chính sách dung sai',
};

const ACTION_LABEL: Record<string, string> = {
  CREATE: 'Tạo mới',
  UPDATE: 'Sửa',
  VOID: 'Hủy',
  CLOSE: 'Đóng',
  CANCEL: 'Hủy',
  APPROVE: 'Duyệt',
  REJECT: 'Từ chối',
  POST: 'Ghi sổ',
  RESET_TO_RECEIVED: 'Trả về chưa đối chiếu',
  AUTO_MATCH: 'Đối chiếu tự động',
  START_MATCHING: 'Bắt đầu đối chiếu',
  MARK_MATCHED: 'Chuyển sang chờ duyệt',
  MARK_EXCEPTION: 'Chuyển sang ngoại lệ',
  MARK_APPROVED: 'Chuyển sang chờ ghi sổ',
  MARK_POSTED: 'Chuyển sang đã ghi sổ',
  REJECT_DUPLICATE: 'Từ chối hóa đơn trùng',
  PROPOSE_MATCH: 'Tạo đối chiếu',
  APPROVE_MATCH: 'Duyệt',
  REJECT_MATCH: 'Từ chối',
  POST_MATCH: 'Ghi sổ',
  CANCEL_MATCH: 'Hủy',
  OVERRIDE_TOLERANCE: 'Chấp nhận mức lệch',
  UPSERT_OPEN_EXCEPTION: 'Ghi nhận ngoại lệ',
  RESOLVE_EXCEPTION: 'Xử lý ngoại lệ',
  WAIVE_EXCEPTION: 'Đóng theo ngoại lệ khác',
};

/** Hành động chưa có tên tiếng Việt vẫn hiện mã gốc để không mất thông tin kiểm toán. */
export function auditActionLabel(action: string): string {
  return ACTION_LABEL[action] ?? action;
}
