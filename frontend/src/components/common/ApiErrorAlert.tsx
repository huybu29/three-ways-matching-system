'use client';

import { AlertOctagon, Clock, CopyX, RefreshCw, ShieldQuestion } from 'lucide-react';
import { ProblemDetailError } from '@/lib/api/types';

interface ApiErrorAlertProps {
  error: ProblemDetailError | null;
  onReloadResource?: () => void;
  onRetryRequest?: () => void;
}

export function ApiErrorAlert({
  error,
  onReloadResource,
  onRetryRequest,
}: ApiErrorAlertProps) {
  if (!error) return null;

  const renderSpecificGuidance = () => {
    if (error.status === 409) {
      switch (error.code) {
        case 'DUPLICATE_INVOICE':
          return (
            <div className="mt-2 flex items-start gap-2 rounded bg-rose-950/60 p-2 text-rose-200">
              <CopyX className="mt-0.5 h-4 w-4 shrink-0 text-rose-400" />
              <span>
                Hóa đơn có cùng <strong>Mã số thuế + Ký hiệu + Số hóa đơn</strong> đã tồn tại trên hệ thống và đã được ghi nhận vào nhật ký kiểm toán (Audit Log).
              </span>
            </div>
          );
        case 'DUPLICATE_RESOURCE':
          return (
            <div className="mt-2 flex items-start gap-2 rounded bg-rose-950/60 p-2 text-rose-200">
              <CopyX className="mt-0.5 h-4 w-4 shrink-0 text-rose-400" />
              <span>Mã chứng từ hoặc định danh tài nguyên đã tồn tại. Vui lòng đổi mã khác.</span>
            </div>
          );
        case 'ALLOCATION_CAPACITY_EXCEEDED':
          return (
            <div className="mt-2 rounded bg-rose-950/60 p-2 text-rose-200">
              Hạn mức dòng đơn đặt hàng (PO line) không đủ để giữ chỗ. Hãy điều chỉnh lại số lượng phân bổ hoặc tải lại hạn mức mới nhất.
            </div>
          );
        case 'LOCK_CONFLICT':
        case 'DEADLOCK_DETECTED':
          return (
            <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded bg-amber-950/60 p-2 text-amber-200">
              <span className="flex items-center gap-2">
                <Clock className="h-4 w-4 shrink-0 text-amber-400" />
                Giao dịch đang xung đột khóa dữ liệu đồng thời
                {error.retryAfterSeconds ? ` (thử lại sau ${error.retryAfterSeconds}s)` : ''}.
              </span>
              {onRetryRequest && (
                <button
                  type="button"
                  onClick={onRetryRequest}
                  className="inline-flex items-center gap-1 rounded bg-amber-500/20 px-2.5 py-1 font-medium text-amber-200 hover:bg-amber-500/30"
                >
                  <RefreshCw className="h-3.5 w-3.5" />
                  Thử lại
                </button>
              )}
            </div>
          );
        case 'IDEMPOTENCY_IN_PROGRESS':
          return (
            <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded bg-amber-950/60 p-2 text-amber-200">
              <span className="flex items-center gap-2">
                <Clock className="h-4 w-4 shrink-0 text-amber-400" />
                Yêu cầu trùng khóa đang được xử lý đồng thời
                {error.retryAfterSeconds ? ` (thử lại sau ${error.retryAfterSeconds}s)` : ''}.
              </span>
              {onRetryRequest && (
                <button
                  type="button"
                  onClick={onRetryRequest}
                  className="inline-flex items-center gap-1 rounded bg-amber-500/20 px-2.5 py-1 font-medium text-amber-200 hover:bg-amber-500/30"
                >
                  <RefreshCw className="h-3.5 w-3.5" />
                  Thử gửi lại
                </button>
              )}
            </div>
          );
        case 'IDEMPOTENCY_KEY_REUSED':
          return (
            <div className="mt-2 rounded bg-rose-950/60 p-2 text-rose-200">
              Khóa <code>Idempotency-Key</code> đã gắn với nội dung dữ liệu khác trước đó. Hãy tải lại trang hoặc tạo yêu cầu mới.
            </div>
          );
        default:
          return null;
      }
    }

    if (error.status === 412 || error.code === 'VERSION_CONFLICT') {
      return (
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded bg-amber-950/60 p-2 text-amber-200">
          <span>
            Dữ liệu vừa được người dùng khác cập nhật (xung đột phiên bản <code>If-Match</code>).
          </span>
          {onReloadResource && (
            <button
              type="button"
              onClick={onReloadResource}
              className="inline-flex items-center gap-1.5 rounded bg-amber-500/20 px-2.5 py-1 font-medium text-amber-100 hover:bg-amber-500/30"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Tải lại phiên bản mới nhất
            </button>
          )}
        </div>
      );
    }

    if (error.status === 428 || error.code === 'PRECONDITION_REQUIRED') {
      return (
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded bg-amber-950/60 p-2 text-amber-200">
          <span className="flex items-center gap-2">
            <ShieldQuestion className="h-4 w-4 shrink-0 text-amber-400" />
            Thiếu điều kiện tiên quyết <code>If-Match</code> (ETag). Cần tải chi tiết chứng từ trước khi ghi.
          </span>
          {onReloadResource && (
            <button
              type="button"
              onClick={onReloadResource}
              className="inline-flex items-center gap-1.5 rounded bg-amber-500/20 px-2.5 py-1 font-medium text-amber-100 hover:bg-amber-500/30"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Nạp ETag mới
            </button>
          )}
        </div>
      );
    }

    if (error.status === 503 || error.status === 504 || error.code === 'DATABASE_TIMEOUT') {
      return (
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded bg-amber-950/60 p-2 text-amber-200">
          <span>
            Hệ thống xử lý cơ sở dữ liệu quá thời gian chờ
            {error.retryAfterSeconds ? ` (thử lại sau ${error.retryAfterSeconds}s)` : ''}.
          </span>
          {onRetryRequest && (
            <button
              type="button"
              onClick={onRetryRequest}
              className="inline-flex items-center gap-1 rounded bg-amber-500/20 px-2.5 py-1 font-medium text-amber-200 hover:bg-amber-500/30"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Gửi lại yêu cầu
            </button>
          )}
        </div>
      );
    }

    return null;
  };

  return (
    <div className="rounded-xl border border-rose-500/40 bg-rose-950/30 p-3.5 text-xs text-rose-200">
      <div className="flex items-center gap-2 font-semibold text-rose-400">
        <AlertOctagon className="h-4 w-4 shrink-0" />
        <span>
          [{error.status} · {error.code}] {error.title}
        </span>
      </div>
      <p className="mt-1 text-slate-200">{error.detail}</p>
      {renderSpecificGuidance()}
    </div>
  );
}