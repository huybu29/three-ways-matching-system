'use client';

interface PoLineCapacityBarProps {
  orderedQty: number | string;
  allocatedQty: number | string;
  reservedQty: number | string;
  availableQty?: number | string;
  receivedQty?: number | string;
}

export function PoLineCapacityBar({
  orderedQty,
  allocatedQty,
  reservedQty,
  availableQty,
  receivedQty,
}: PoLineCapacityBarProps) {
  const ordered = Math.max(0, Number(orderedQty) || 0);
  const allocated = Math.max(0, Number(allocatedQty) || 0);
  const reserved = Math.max(0, Number(reservedQty) || 0);
  const received = receivedQty !== undefined ? Math.max(0, Number(receivedQty) || 0) : undefined;
  const available =
    availableQty !== undefined
      ? Math.max(0, Number(availableQty) || 0)
      : Math.max(0, ordered - allocated - reserved);

  const allocatedPct = ordered > 0 ? Math.min(100, (allocated / ordered) * 100) : 0;
  const reservedPct =
    ordered > 0 ? Math.min(100 - allocatedPct, (reserved / ordered) * 100) : 0;
  const availablePct = Math.max(0, 100 - allocatedPct - reservedPct);
  const isOverCommitted = allocated + reserved > ordered + 1e-6;

  return (
    <div className="min-w-[230px] space-y-1.5">
      <div className="flex h-2.5 w-full overflow-hidden rounded-full bg-slate-800">
        {allocatedPct > 0 && (
          <div
            style={{ width: `${allocatedPct}%` }}
            className="bg-emerald-500 transition-all"
            title={`Đã hạch toán (Allocated): ${allocated}`}
          />
        )}
        {reservedPct > 0 && (
          <div
            style={{ width: `${reservedPct}%` }}
            className="bg-amber-400 transition-all"
            title={`Đang giữ chỗ (Reserved): ${reserved}`}
          />
        )}
        {availablePct > 0 && (
          <div
            style={{ width: `${availablePct}%` }}
            className="bg-slate-700/70 transition-all"
            title={`Còn lại (Available): ${available}`}
          />
        )}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-0.5 text-[11px] font-mono">
        <span className="flex items-center gap-1 text-emerald-400">
          <span className="h-2 w-2 rounded-full bg-emerald-500" />
          Hạch toán: {allocated.toLocaleString('vi-VN')}
        </span>
        <span className="flex items-center gap-1 text-amber-300">
          <span className="h-2 w-2 rounded-full bg-amber-400" />
          Giữ chỗ: {reserved.toLocaleString('vi-VN')}
        </span>
        <span className={isOverCommitted ? 'font-semibold text-rose-400' : 'text-slate-300'}>
          Còn lại: {available.toLocaleString('vi-VN')}
        </span>
      </div>

      {received !== undefined && (
        <div className="text-[11px] text-slate-400">
          Đã nhập kho (GRN): <span className="font-mono text-slate-200">{received.toLocaleString('vi-VN')}</span> / {ordered.toLocaleString('vi-VN')}
        </div>
      )}
    </div>
  );
}