'use client';

import { ReactNode } from 'react';
import { Plus, X } from 'lucide-react';
import { SelectField, TextField } from '@/components/ui/Field';
import { formatMoney, formatRate, toNumber } from '@/lib/format';

export interface DraftLine {
  key: string;
  item_code: string;
  description: string;
  qty: string;
  unit_price: string;
  vat_rate: string;
}

const COMMON_RATES = [0, 0.05, 0.08, 0.1];

let nextKey = 0;

export function newLine(overrides: Partial<DraftLine> = {}): DraftLine {
  nextKey += 1;
  return {
    key: `line-${nextKey}`,
    item_code: '',
    description: '',
    qty: '',
    unit_price: '',
    vat_rate: '0.1',
    ...overrides,
  };
}

export function lineTotals(lines: DraftLine[]) {
  let subtotal = 0;
  let vat = 0;
  for (const line of lines) {
    const amount = toNumber(line.qty) * toNumber(line.unit_price);
    subtotal += amount;
    vat += amount * toNumber(line.vat_rate);
  }
  return { subtotal, vat, total: subtotal + vat };
}

/** Các dòng hàng của đơn đặt hàng hoặc hóa đơn, kèm tổng tiền tính ngay khi nhập. */
export function LineItems<T extends DraftLine>({
  lines,
  onChange,
  createLine,
  currency,
  extra,
}: {
  lines: T[];
  onChange: (lines: T[]) => void;
  createLine: () => T;
  currency: string;
  extra?: (line: T, update: (patch: Partial<T>) => void) => ReactNode;
}) {
  const totals = lineTotals(lines);
  const update = (key: string) => (patch: Partial<T>) =>
    onChange(lines.map((line) => (line.key === key ? { ...line, ...patch } : line)));

  return (
    <fieldset>
      <legend className="mb-2 font-bold">Dòng hàng</legend>
      <ol className="border-t border-ink">
        {lines.map((line, index) => {
          const set = update(line.key);
          const rate = toNumber(line.vat_rate);
          const rates = COMMON_RATES.includes(rate) ? COMMON_RATES : [...COMMON_RATES, rate].sort((a, b) => a - b);
          return (
            <li key={line.key} className="border-b border-rule py-4" aria-label={`Dòng ${index + 1}`}>
              <div className="grid items-start gap-3 sm:grid-cols-[minmax(0,1.4fr)_minmax(0,0.8fr)_minmax(0,1.1fr)_minmax(0,0.7fr)_auto]">
                <TextField
                  label="Mã hàng"
                  required
                  maxLength={100}
                  value={line.item_code}
                  onChange={(e) => set({ item_code: e.target.value } as Partial<T>)}
                />
                <TextField
                  label="Số lượng"
                  type="number"
                  numeric
                  required
                  min="0.0001"
                  step="0.0001"
                  value={line.qty}
                  onChange={(e) => set({ qty: e.target.value } as Partial<T>)}
                />
                <TextField
                  label="Đơn giá"
                  type="number"
                  numeric
                  required
                  min="0"
                  step="0.0001"
                  value={line.unit_price}
                  onChange={(e) => set({ unit_price: e.target.value } as Partial<T>)}
                />
                <SelectField
                  label="Thuế suất"
                  required
                  value={String(rate)}
                  onChange={(e) => set({ vat_rate: e.target.value } as Partial<T>)}
                >
                  {rates.map((r) => (
                    <option key={r} value={String(r)}>
                      {formatRate(r)}
                    </option>
                  ))}
                </SelectField>
                <button
                  type="button"
                  className="btn mt-7 px-2.5"
                  disabled={lines.length === 1}
                  onClick={() => onChange(lines.filter((l) => l.key !== line.key))}
                  aria-label={`Xóa dòng ${index + 1}`}
                >
                  <X size={18} aria-hidden />
                </button>
              </div>
              <div className="mt-3 grid gap-3 sm:grid-cols-2">
                <TextField
                  label="Mô tả"
                  maxLength={500}
                  value={line.description}
                  onChange={(e) => set({ description: e.target.value } as Partial<T>)}
                />
                {extra?.(line, set)}
              </div>
            </li>
          );
        })}
      </ol>
      <div className="mt-3 flex flex-wrap items-start justify-between gap-4">
        <button type="button" className="btn btn-small" onClick={() => onChange([...lines, createLine()])}>
          <Plus size={16} aria-hidden /> Thêm dòng
        </button>
        <dl className="min-w-64 tabular-nums">
          <div className="flex justify-between gap-6">
            <dt>Tiền hàng</dt>
            <dd>{formatMoney(totals.subtotal, currency)}</dd>
          </div>
          <div className="flex justify-between gap-6">
            <dt>Thuế GTGT</dt>
            <dd>{formatMoney(totals.vat, currency)}</dd>
          </div>
          <div className="mt-1 flex justify-between gap-6 border-b-4 border-t border-double border-ink border-t-ink py-1 font-bold">
            <dt>Tổng cộng</dt>
            <dd>{formatMoney(totals.total, currency)}</dd>
          </div>
        </dl>
      </div>
    </fieldset>
  );
}
