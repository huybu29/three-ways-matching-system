'use client';

import { ReactNode } from 'react';
import { InvoiceDto, invoiceNumber } from '@/lib/api/invoices';
import { Status } from '@/components/ui/Status';
import { formatDate, formatMoney } from '@/lib/format';
import { INVOICE_STATUS } from '@/lib/labels';
import { useSuppliers } from '@/lib/queries';

export function InvoiceSummary({
  invoice,
  readyForApproval,
  actions,
}: {
  invoice: InvoiceDto;
  /** Ngoại lệ đã xử lý hết và đang có đối chiếu chờ duyệt, dù hóa đơn vẫn mang trạng thái ngoại lệ. */
  readyForApproval: boolean;
  actions?: ReactNode;
}) {
  const { byId } = useSuppliers();
  const supplier = byId.get(invoice.supplier_id);

  return (
    <header className="mb-6">
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h2 className="text-2xl">Hóa đơn {invoiceNumber(invoice)}</h2>
          <p className="mt-1">
            <Status
              label={
                invoice.status === 'EXCEPTION' && readyForApproval
                  ? { text: 'Ngoại lệ đã xử lý, chờ duyệt', tone: 'active' }
                  : INVOICE_STATUS[invoice.status]
              }
              fallback={invoice.status}
            />
          </p>
        </div>
        {actions && <div className="flex flex-wrap gap-3">{actions}</div>}
      </div>
      <dl className="mt-4 grid grid-cols-2 gap-x-8 gap-y-3 sm:grid-cols-[minmax(0,2fr)_repeat(3,auto)]">
        <div className="col-span-2 sm:col-span-1">
          <dt className="text-sm text-ink-soft">Nhà cung cấp</dt>
          <dd className="font-semibold">{supplier?.name}</dd>
          {supplier && <dd className="text-sm">MST {supplier.tax_code}</dd>}
        </div>
        <div>
          <dt className="text-sm text-ink-soft">Ngày hóa đơn</dt>
          <dd className="font-semibold tabular-nums">{formatDate(invoice.issue_date)}</dd>
        </div>
        <div className="sm:text-right">
          <dt className="text-sm text-ink-soft">Thuế GTGT</dt>
          <dd className="font-semibold tabular-nums">{formatMoney(invoice.vat_amount, invoice.currency)}</dd>
        </div>
        <div className="sm:text-right">
          <dt className="text-sm text-ink-soft">Tổng thanh toán</dt>
          <dd className="text-lg font-bold tabular-nums">{formatMoney(invoice.total, invoice.currency)}</dd>
        </div>
      </dl>
    </header>
  );
}
