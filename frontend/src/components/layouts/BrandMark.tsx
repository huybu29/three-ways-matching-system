/** Ba liên giấy xếp chồng: đơn đặt hàng, phiếu nhập kho, hóa đơn. */
export function BrandMark({ size = 34 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 34 34" aria-hidden className="flex-none">
      <g stroke="#18222d" strokeWidth="1.5">
        <rect x="1.5" y="1.5" width="19" height="23" fill="#dfeaf6" />
        <rect x="7" y="5.5" width="19" height="23" fill="#dcefe2" />
        <rect x="12.5" y="9.5" width="19" height="23" fill="#fae1e5" />
      </g>
      <path d="m17 21.5 3.5 3.5 6.5-7.5" fill="none" stroke="#14487f" strokeWidth="2.5" />
    </svg>
  );
}
