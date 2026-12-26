'use client';

import { ReactNode } from 'react';
import { Check, TriangleAlert } from 'lucide-react';
import { MatchExceptionDto } from '@/lib/api/exceptions';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { InvoiceDto, InvoiceLineDto } from '@/lib/api/invoices';
import { MatchLineDto, MatchProposalDto } from '@/lib/api/matches';
import { PurchaseOrderDto, PurchaseOrderLineDto } from '@/lib/api/purchaseOrders';
import { formatMoney, formatPercent, formatQty, formatRate, toNumber } from '@/lib/format';
import { exceptionLabel } from '@/lib/labels';
import { usePurchaseOrders } from '@/lib/queries';

interface Row {
  key: string;
  invoiceLine: InvoiceLineDto;
  /** Phần của dòng hóa đơn nằm ở hàng này: số đã ghép, hoặc số còn chưa ghép. */
  qty: number;
  matchLine?: MatchLineDto;
  poLineId: string | null;
}

/** Mỗi dòng ghép một hàng. Phần hóa đơn chưa ghép cũng hiện ra, để không ai bỏ sót. */
function buildRows(invoice: InvoiceDto, match: MatchProposalDto | null): Row[] {
  return (invoice.lines ?? []).flatMap((line) => {
    const matched = (match?.lines ?? []).filter((m) => m.invoice_line_id === line.id);
    const rows: Row[] = matched.map((m) => ({
      key: m.id,
      invoiceLine: line,
      qty: toNumber(m.matched_qty),
      matchLine: m,
      poLineId: m.po_line_id,
    }));
    const rest = toNumber(line.qty) - matched.reduce((sum, m) => sum + toNumber(m.matched_qty), 0);
    if (rest > 0.00005) {
      rows.push({ key: `${line.id}-rest`, invoiceLine: line, qty: rest, poLineId: line.po_line_id });
    }
    return rows;
  });
}

interface Findings {
  price: string | null;
  qty: string | null;
  tax: string | null;
  others: string[];
}

/** Máy chủ trả phần trăm không dấu, chiều lệch nằm ở số chênh lệch. */
function compare(difference: number, pct: number, more: string, less: string): string | null {
  if (Math.abs(difference) < 0.00005) return null;
  return `${difference > 0 ? more : less} ${formatPercent(Math.abs(pct))}`;
}

function findingsOf(
  row: Row,
  poLine: PurchaseOrderLineDto | undefined,
  received: number,
  exceptions: MatchExceptionDto[]
): Findings {
  const { matchLine, invoiceLine } = row;
  const poPrice = toNumber(matchLine?.po_unit_price ?? poLine?.unit_price);
  const priceGap = matchLine || poLine ? toNumber(invoiceLine.unit_price) - poPrice : 0;
  const lineExceptions = exceptions.filter(
    (ex) => ex.invoiceLineId === invoiceLine.id && (!ex.poLineId || !row.poLineId || ex.poLineId === row.poLineId)
  );
  const poRate = poLine ? toNumber(poLine.vat_rate) : null;
  const rate = toNumber(invoiceLine.vat_rate);

  const price = compare(priceGap, poPrice > 0 ? (priceGap / poPrice) * 100 : 100, 'Đơn giá cao hơn đơn đặt', 'Đơn giá thấp hơn đơn đặt');
  const qty = matchLine
    ? compare(
        toNumber(matchLine.qty_variance),
        toNumber(matchLine.qty_variance_pct),
        'Số lượng nhiều hơn đã nhận',
        'Số lượng ít hơn đã nhận'
      )
    : lineExceptions.some((ex) => ex.exceptionType === 'QTY_VARIANCE')
      ? `Hóa đơn ghi ${formatQty(row.qty)}, mới nhận ${formatQty(received)}`
      : null;
  const tax =
    poRate !== null && Math.abs(poRate - rate) > 0.00005
      ? `Thuế suất ${formatRate(rate)}, đơn đặt ${formatRate(poRate)}`
      : null;

  const covered = new Set<string>();
  if (price) covered.add('PRICE_VARIANCE').add('AMOUNT_VARIANCE');
  if (qty) covered.add('QTY_VARIANCE').add('AMOUNT_VARIANCE');
  if (tax) covered.add('TAX_RATE_MISMATCH');
  const others = lineExceptions
    .filter((ex) => !covered.has(ex.exceptionType))
    .map((ex) => exceptionLabel(ex.exceptionType));

  return { price, qty, tax, others: Array.from(new Set(others)) };
}

function Result({ row, findings }: { row: Row; findings: Findings }) {
  const messages = [findings.price, findings.qty, findings.tax, ...findings.others].filter(Boolean) as string[];
  const accepted = row.matchLine?.within_tolerance ?? false;

  if (row.matchLine && messages.length === 0) {
    return (
      <span className="flex items-center gap-1.5 font-semibold text-ok">
        <Check size={18} aria-hidden /> Khớp
      </span>
    );
  }
  if (messages.length === 0) {
    return <span className="text-ink-soft">Chưa ghép</span>;
  }
  return (
    <div className={accepted ? '' : 'font-semibold text-bad'}>
      {messages.map((message) => (
        <p key={message} className="flex items-start gap-1.5">
          {!accepted && <TriangleAlert size={18} aria-hidden className="mt-0.5 flex-none" />}
          {message}
        </p>
      ))}
      {accepted && <p className="text-ink-soft">Được chấp nhận</p>}
    </div>
  );
}

function Missing({ children }: { children: ReactNode }) {
  return <span className="text-ink-soft">{children}</span>;
}

/**
 * Bảng ba liên: đơn đặt hàng, phiếu nhập kho và hóa đơn của cùng một mặt hàng nằm cạnh nhau
 * trên ba nền giấy khác màu, dưới tên hàng nói thẳng chỗ nào lệch.
 */
export function ThreeWayTable({
  invoice,
  match,
  exceptions,
}: {
  invoice: InvoiceDto;
  match: MatchProposalDto | null;
  exceptions: MatchExceptionDto[];
}) {
  const rows = buildRows(invoice, match);
  const orderIds = [invoice.purchase_order_id ?? '', ...(match?.lines ?? []).map((m) => m.po_id)];
  const { orders, receipts, isLoading } = usePurchaseOrders(orderIds);

  const poLines = new Map<string, { order: PurchaseOrderDto; line: PurchaseOrderLineDto }>();
  for (const order of orders) for (const line of order.lines ?? []) poLines.set(line.id, { order, line });

  /** Phiếu nhập kho của đúng dòng đã ghép, hoặc mọi phiếu của dòng đơn đặt hàng khi chưa ghép. */
  const receiptsFor = (row: Row) => {
    const grnLineId = row.matchLine?.grn_line_id;
    return receipts.flatMap((receipt) =>
      (receipt.lines ?? [])
        .filter((line) => (grnLineId ? line.id === grnLineId : Boolean(row.poLineId) && line.po_line_id === row.poLineId))
        .map((line) => ({ key: line.id, number: receipt.grn_number, qty: toNumber(line.received_qty) }))
    );
  };

  return (
    <LedgerScroll label="Bảng so sánh ba chứng từ">
      <table className="ledger ledger-three border-t border-ink" aria-busy={isLoading}>
        <caption className="sr-only">
          So sánh đơn đặt hàng, phiếu nhập kho và hóa đơn theo từng mặt hàng
        </caption>
        <colgroup>
          <col />
        </colgroup>
        <colgroup span={2} />
        <colgroup span={1} />
        <colgroup span={2} />
        <thead>
          <tr>
            <td className="!pb-0" />
            <th colSpan={2} scope="colgroup" className="slip-po !border-b-0 !pb-0 !text-base !font-semibold !text-ink">
              Đơn đặt hàng
            </th>
            <th scope="colgroup" className="slip-grn !border-b-0 !pb-0 !text-base !font-semibold !text-ink">
              Nhập kho
            </th>
            <th colSpan={2} scope="colgroup" className="slip-inv !border-b-0 !pb-0 !text-base !font-semibold !text-ink">
              Hóa đơn
            </th>
          </tr>
          <tr>
            <th scope="col" className="w-2/5 min-w-48">
              Mặt hàng và kết quả
            </th>
            <th scope="col" className="slip-po num !font-normal">
              Số lượng
            </th>
            <th scope="col" className="slip-po num !font-normal">
              Đơn giá
            </th>
            <th scope="col" className="slip-grn num !font-normal">
              Số lượng
            </th>
            <th scope="col" className="slip-inv num !font-normal">
              Số lượng
            </th>
            <th scope="col" className="slip-inv num !font-normal">
              Đơn giá
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => {
            const po = row.poLineId ? poLines.get(row.poLineId) : undefined;
            const grns = receiptsFor(row);
            const received = grns.reduce((sum, g) => sum + g.qty, 0);
            const findings = findingsOf(row, po?.line, received, exceptions);
            const off = (flag: string | null) =>
              flag && !row.matchLine?.within_tolerance ? 'font-bold text-bad' : '';
            return (
              <tr key={row.key}>
                <th scope="row">
                  {row.invoiceLine.item_code}
                  {row.invoiceLine.description && (
                    <div className="font-normal text-ink-soft">{row.invoiceLine.description}</div>
                  )}
                  <div className="mt-1 font-normal">
                    <Result row={row} findings={findings} />
                  </div>
                </th>
                {po ? (
                  <>
                    <td className="slip-po num">
                      {formatQty(po.line.ordered_qty)}
                      <div className="text-sm">{po.order.po_number}</div>
                    </td>
                    <td className="slip-po num">{formatMoney(po.line.unit_price)}</td>
                    <td className="slip-grn num">
                      {grns.length > 0 ? (
                        <>
                          <span className={off(findings.qty)}>{formatQty(received)}</span>
                          {grns.map((g) => (
                            <div key={g.key} className="text-sm">
                              {g.number}
                            </div>
                          ))}
                        </>
                      ) : (
                        <Missing>{isLoading ? '…' : 'Chưa nhập kho'}</Missing>
                      )}
                    </td>
                  </>
                ) : (
                  <>
                    <td className="slip-po" colSpan={2}>
                      <Missing>{isLoading ? 'Đang tải…' : 'Chưa ghép với đơn nào'}</Missing>
                    </td>
                    <td className="slip-grn" />
                  </>
                )}
                <td className={`slip-inv num ${off(findings.qty)}`}>{formatQty(row.qty)}</td>
                <td className={`slip-inv num ${off(findings.price)}`}>{formatMoney(row.invoiceLine.unit_price)}</td>
              </tr>
            );
          })}
        </tbody>
        {match && (
          <tfoot>
            <tr>
              <th scope="row" colSpan={5}>
                Tiền hàng đã ghép, chưa thuế
              </th>
              <td className="num">{formatMoney(match.total_matched_amount)}</td>
            </tr>
          </tfoot>
        )}
      </table>
    </LedgerScroll>
  );
}
