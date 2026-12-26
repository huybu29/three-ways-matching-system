import { StatusLabel, Tone } from '@/lib/labels';

const COLOR: Record<Tone, string> = {
  waiting: 'text-ink',
  active: 'text-pen',
  done: 'text-ok',
  problem: 'text-bad',
  closed: 'text-ink-soft',
};

/** Vòng rỗng: chưa làm. Nửa đầy: đang đi. Đầy: xong. Tam giác: cần xử lý. Gạch: đã đóng. */
function Mark({ tone }: { tone: Tone }) {
  return (
    <svg width="12" height="12" viewBox="0 0 12 12" aria-hidden>
      {tone === 'problem' && <path d="M6 1 11.4 11H.6Z" fill="currentColor" />}
      {tone === 'closed' && <path d="M1 6h10" stroke="currentColor" strokeWidth="2" />}
      {(tone === 'waiting' || tone === 'active' || tone === 'done') && (
        <circle cx="6" cy="6" r="4.75" fill={tone === 'done' ? 'currentColor' : 'none'} stroke="currentColor" strokeWidth="1.5" />
      )}
      {tone === 'active' && <path d="M6 1.25a4.75 4.75 0 0 1 0 9.5Z" fill="currentColor" />}
    </svg>
  );
}

export function Status({ label, fallback }: { label?: StatusLabel; fallback?: string }) {
  const tone = label?.tone ?? 'waiting';
  return (
    <span className={`status ${COLOR[tone]}`}>
      <Mark tone={tone} />
      {label?.text ?? fallback ?? ''}
    </span>
  );
}
