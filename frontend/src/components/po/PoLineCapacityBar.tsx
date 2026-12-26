import { formatQty, toNumber } from '@/lib/format';

interface PoLineCapacityBarProps {
  orderedQty: number | string;
  allocatedQty: number | string;
  reservedQty: number | string;
  availableQty?: number | string;
}

/** Số lượng của một dòng PO đã dùng đến đâu. Số viết ra bằng chữ, thanh chỉ để nhìn nhanh. */
export function PoLineCapacityBar({ orderedQty, allocatedQty, reservedQty, availableQty }: PoLineCapacityBarProps) {
  const ordered = Math.max(0, toNumber(orderedQty));
  const posted = Math.max(0, toNumber(allocatedQty));
  const held = Math.max(0, toNumber(reservedQty));
  const left = availableQty !== undefined ? Math.max(0, toNumber(availableQty)) : Math.max(0, ordered - posted - held);
  const share = (value: number) => (ordered > 0 ? `${Math.min(100, (value / ordered) * 100)}%` : '0%');

  return (
    <div className="min-w-[13rem]">
      <div className="flex h-3 w-full border border-rule-strong bg-paper" aria-hidden>
        <div style={{ width: share(posted) }} className="bg-ok" />
        <div
          style={{
            width: share(held),
            backgroundImage: 'repeating-linear-gradient(135deg, #14487f 0 3px, #ffffff 3px 6px)',
          }}
        />
      </div>
      <dl className="mt-1 flex flex-wrap gap-x-4 text-sm tabular-nums">
        {[
          ['Đã ghi sổ', posted],
          ['Đang giữ', held],
          ['Còn lại', left],
        ].map(([name, value]) => (
          <div key={name} className="flex gap-1">
            <dt className="text-ink-soft">{name}</dt>
            <dd className="font-semibold">{formatQty(value)}</dd>
          </div>
        ))}
      </dl>
    </div>
  );
}
