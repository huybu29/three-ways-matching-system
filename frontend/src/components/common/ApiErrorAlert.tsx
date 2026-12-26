'use client';

import { useEffect, useRef } from 'react';
import { ProblemDetailError } from '@/lib/api/types';
import { formatQty } from '@/lib/format';

interface ApiErrorAlertProps {
  error: ProblemDetailError | null;
  onReloadResource?: () => void;
  onRetryRequest?: () => void;
}

interface Guidance {
  title: string;
  advice?: string;
  /** Lỗi do chờ hoặc do người khác vừa sửa: làm lại là được, không phải nhập sai. */
  action?: 'reload' | 'retry';
}

function guidanceFor(error: ProblemDetailError): Guidance {
  switch (error.code) {
    case 'DUPLICATE_INVOICE':
      return {
        title: 'Hóa đơn này đã được nhập trước đó',
        advice: 'Trùng cả mã số thuế, ký hiệu và số hóa đơn. Lần nhập lại này đã được ghi vào nhật ký.',
      };
    case 'DUPLICATE_RESOURCE':
      return { title: 'Dữ liệu bị trùng', advice: 'Đổi sang giá trị khác rồi lưu lại.' };
    case 'ALLOCATION_CAPACITY_EXCEEDED':
      return {
        title: 'Đơn đặt hàng không còn đủ số lượng',
        advice: 'Giảm số lượng ghép, hoặc hủy đối chiếu khác đang giữ chỗ trên đơn này.',
      };
    case 'LOCK_CONFLICT':
    case 'DEADLOCK_DETECTED':
    case 'IDEMPOTENCY_IN_PROGRESS':
      return {
        title: 'Có người khác đang xử lý chứng từ này',
        advice: 'Đợi vài giây rồi thử lại.',
        action: 'retry',
      };
    case 'VERSION_CONFLICT':
    case 'PRECONDITION_REQUIRED':
      return {
        title: 'Dữ liệu vừa được người khác sửa',
        advice: 'Tải lại bản mới nhất rồi làm lại thao tác, để không ghi đè lên thay đổi của họ.',
        action: 'reload',
      };
    case 'SOD_VIOLATION':
      return {
        title: 'Cần một người khác làm bước này',
        advice: 'Người tạo đối chiếu, người duyệt và người ghi sổ phải là ba người khác nhau.',
      };
    case 'DATABASE_TIMEOUT':
      return { title: 'Hệ thống phản hồi chậm', advice: 'Đợi một lát rồi thử lại.', action: 'retry' };
    default:
      if (error.status === 0) {
        return {
          title: 'Không kết nối được máy chủ',
          advice: 'Kiểm tra mạng hoặc báo quản trị hệ thống nếu lỗi kéo dài.',
          action: 'retry',
        };
      }
      return { title: error.title };
  }
}

/** Mã nội bộ trong câu lỗi của máy chủ không giúp gì cho người dùng. */
function withoutIds(detail: string): string {
  return detail.replace(/\s*\(id=[0-9a-f-]{36}\)/gi, '');
}

export function ApiErrorAlert({ error, onReloadResource, onRetryRequest }: ApiErrorAlertProps) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (error) ref.current?.scrollIntoView({ block: 'nearest' });
  }, [error]);

  if (!error) return null;

  const { title, advice, action } = guidanceFor(error);
  const fieldErrors = error.errors ?? [];
  const capacity = error.capacity;
  const showDetail =
    error.status !== 0 &&
    error.code !== 'VERSION_CONFLICT' &&
    fieldErrors.length === 0 &&
    !capacity &&
    Boolean(error.detail);
  const handler = action === 'reload' ? onReloadResource : action === 'retry' ? (onRetryRequest ?? onReloadResource) : undefined;

  return (
    <div ref={ref} role="alert" className="note note-bad mb-5">
      <p className="font-bold text-bad">{title}</p>
      {showDetail && <p className="mt-1">{withoutIds(error.detail)}</p>}
      {capacity && (
        <p className="mt-1">
          Đặt {formatQty(capacity.ordered_qty)}, đã ghi sổ {formatQty(capacity.allocated_qty)}, đang giữ{' '}
          {formatQty(capacity.reserved_qty)}. Còn lại <strong>{formatQty(capacity.remaining_qty)}</strong>.
        </p>
      )}
      {fieldErrors.length > 0 && (
        <ul className="mt-1 list-disc pl-5">
          {fieldErrors.map((item) => (
            <li key={`${item.field}-${item.message}`}>{item.message}</li>
          ))}
        </ul>
      )}
      {advice && <p className="mt-1">{advice}</p>}
      {handler && (
        <button type="button" className="btn btn-small mt-3" onClick={handler}>
          {action === 'reload' ? 'Tải lại bản mới nhất' : 'Thử lại'}
        </button>
      )}
      <p className="mt-2 text-sm text-ink-soft">
        Mã lỗi {error.code}
        {error.traceId && <>, mã tra cứu {error.traceId}</>}
      </p>
    </div>
  );
}

/** Lấy lỗi của một ô nhập theo tên trường máy chủ trả về. */
export function fieldError(error: ProblemDetailError | null, field: string): string | undefined {
  return error?.errors?.find((item) => item.field === field)?.message;
}
