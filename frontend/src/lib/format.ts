type Numeric = number | string | null | undefined;

const MONEY = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 });
const QTY = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 4 });
const PERCENT = new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 });

export function toNumber(value: Numeric): number {
  const n = Number(value ?? 0);
  return Number.isFinite(n) ? n : 0;
}

export function formatMoney(value: Numeric, currency?: string): string {
  const text = MONEY.format(toNumber(value));
  if (!currency) return text;
  return currency === 'VND' ? `${text} ₫` : `${text} ${currency}`;
}

export function formatQty(value: Numeric): string {
  return QTY.format(toNumber(value));
}

/** Nhận số đã ở thang phần trăm, ví dụ 5 thành "5%". */
export function formatPercent(value: Numeric): string {
  return `${PERCENT.format(toNumber(value))}%`;
}

/** Nhận thuế suất dạng thập phân, ví dụ 0.08 thành "8%". */
export function formatRate(rate: Numeric): string {
  return formatPercent(toNumber(rate) * 100);
}

/** 2026-12-15 thành 15/12/2026, không qua múi giờ. */
export function formatDate(isoDate: string | null | undefined): string {
  if (!isoDate) return '';
  const [y, m, d] = isoDate.slice(0, 10).split('-');
  return y && m && d ? `${d}/${m}/${y}` : isoDate;
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '';
  return new Date(iso).toLocaleString('vi-VN', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  });
}

/** Ngày hôm nay theo giờ máy người dùng, dạng yyyy-MM-dd cho ô chọn ngày. */
export function todayLocal(): string {
  const now = new Date();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${now.getFullYear()}-${month}-${day}`;
}
