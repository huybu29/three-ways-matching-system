'use client';

import { FormEvent, Suspense, useState } from 'react';
import Link from 'next/link';
import { useSearchParams } from 'next/navigation';
import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterSelect, TextAreaField } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { Status } from '@/components/ui/Status';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { listExceptions, MatchExceptionDto, resolveException } from '@/lib/api/exceptions';
import { InvoiceDto, invoiceNumber } from '@/lib/api/invoices';
import { useAuth } from '@/lib/auth/AuthContext';
import { EXCEPTION, EXCEPTION_STATUS, exceptionLabel, exceptionMessage, RESOLUTION, ResolutionAction, resolutionNoteText } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useInvoicesById, useOpenExceptions, useSuppliers } from '@/lib/queries';

export default function ExceptionsPage() {
  return (
    <Suspense fallback={<p className="text-ink-soft">Đang tải…</p>}>
      <Exceptions />
    </Suspense>
  );
}

function grnArrived(ex: MatchExceptionDto): boolean {
  return ex.status === 'OPEN' && ex.details?.rematch_recommended === true;
}

function Exceptions() {
  const { hasAnyRole } = useAuth();
  const canResolve = hasAnyRole(['MATCHER', 'APPROVER']);
  const onlyInvoice = useSearchParams().get('invoice');
  const { nameOf } = useSuppliers();
  const { ofInvoice } = useOpenExceptions();
  const [status, setStatus] = useState('OPEN');
  const [type, setType] = useState('');
  const [resolving, setResolving] = useState<MatchExceptionDto | null>(null);

  const query = useInfiniteQuery({
    queryKey: ['exceptions', 'list', status, type],
    queryFn: ({ pageParam }) =>
      listExceptions({ status: status || undefined, type: type || undefined, limit: 50, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
    enabled: !onlyInvoice,
  });

  const rows = onlyInvoice ? ofInvoice(onlyInvoice) : (query.data?.pages ?? []).flatMap((page) => page.items);
  const invoices = useInvoicesById(onlyInvoice ? [onlyInvoice] : rows.map((ex) => ex.invoiceId));
  // Đã lọc theo một trạng thái thì cột trạng thái chỉ lặp lại bộ lọc
  const showStatus = !onlyInvoice && status === '';
  const focused = onlyInvoice ? invoices.get(onlyInvoice) : undefined;

  return (
    <>
      <PageHeader title="Ngoại lệ" />

      {onlyInvoice ? (
        <p className="mb-5">
          Đang xem ngoại lệ của hóa đơn <strong>{focused ? invoiceNumber(focused) : '…'}</strong>.{' '}
          <Link href="/exceptions" className="font-semibold">
            Xem tất cả
          </Link>
        </p>
      ) : (
        <FilterBar>
          <FilterSelect label="Trạng thái" value={status} onChange={(e) => setStatus(e.target.value)}>
            {Object.entries(EXCEPTION_STATUS).map(([value, { text }]) => (
              <option key={value} value={value}>
                {text}
              </option>
            ))}
            <option value="">Tất cả</option>
          </FilterSelect>
          <FilterSelect label="Loại ngoại lệ" value={type} onChange={(e) => setType(e.target.value)}>
            <option value="">Mọi loại</option>
            {Object.entries(EXCEPTION).map(([value, { label }]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </FilterSelect>
        </FilterBar>
      )}

      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng ngoại lệ">
        <table className="ledger">
          <caption className="sr-only">Danh sách ngoại lệ</caption>
          <thead>
            <tr>
              <th scope="col">Loại</th>
              <th scope="col">Hóa đơn</th>
              <th scope="col">Chi tiết</th>
              {showStatus && <th scope="col">Trạng thái</th>}
              {canResolve && (
                <th scope="col">
                  <span className="sr-only">Thao tác</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {rows.length === 0 && (
              <EmptyRow columns={3 + (showStatus ? 1 : 0) + (canResolve ? 1 : 0)} loading={query.isLoading && !onlyInvoice} failed={query.isError}>
                {onlyInvoice || (status === 'OPEN' && !type)
                  ? 'Không còn ngoại lệ nào cần xử lý.'
                  : 'Không có ngoại lệ nào khớp bộ lọc.'}
              </EmptyRow>
            )}
            {rows.map((ex) => {
              const invoice = invoices.get(ex.invoiceId);
              return (
                <tr key={ex.id}>
                  <th scope="row" className="whitespace-nowrap">
                    {exceptionLabel(ex.exceptionType)}
                  </th>
                  <td>
                    <Link href={`/matching?view=ALL&invoice=${ex.invoiceId}`} className="whitespace-nowrap font-semibold">
                      {invoice ? invoiceNumber(invoice) : 'Mở hóa đơn'}
                    </Link>
                    {invoice && <div className="w-72 truncate text-ink-soft" title={nameOf(invoice.supplier_id)}>
                        {nameOf(invoice.supplier_id)}
                      </div>}
                  </td>
                  <td className="w-full">
                    {exceptionMessage(ex)}
                    {grnArrived(ex) && (
                      <p className="mt-1 font-semibold text-ok">Đã có phiếu nhập kho mới, nên đối chiếu lại.</p>
                    )}
                    {ex.resolutionNote && ex.status !== 'OPEN' && (
                      <p className="mt-1 text-ink-soft">Ghi chú: {resolutionNoteText(ex.resolutionNote)}</p>
                    )}
                  </td>
                  {showStatus && (
                    <td>
                      <Status label={EXCEPTION_STATUS[ex.status]} fallback={ex.status} />
                    </td>
                  )}
                  {canResolve && (
                    <td className="text-right">
                      {ex.status === 'OPEN' && (
                        <button
                          type="button"
                          className="btn btn-row"
                          aria-label={`Xử lý ${exceptionLabel(ex.exceptionType)}, hóa đơn ${invoice ? invoiceNumber(invoice) : ''}`}
                          onClick={() => setResolving(ex)}
                        >
                          Xử lý
                        </button>
                      )}
                    </td>
                  )}
                </tr>
              );
            })}
          </tbody>
        </table>
      </LedgerScroll>

      {!onlyInvoice && (
        <LoadMore
          hasMore={query.hasNextPage}
          loading={query.isFetchingNextPage}
          onLoad={() => query.fetchNextPage()}
          label="Xem thêm ngoại lệ"
        />
      )}

      {resolving && (
        <ResolveDialog
          exception={resolving}
          invoice={invoices.get(resolving.invoiceId)}
          onClose={() => setResolving(null)}
        />
      )}
    </>
  );
}

function ResolveDialog({
  exception,
  invoice,
  onClose,
}: {
  exception: MatchExceptionDto;
  invoice?: InvoiceDto;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const { notify } = useNotice();
  const guide = EXCEPTION[exception.exceptionType];
  const possible = (guide?.actions ?? (Object.keys(RESOLUTION) as ResolutionAction[])).filter(
    (action) => action !== 'OVERRIDE_TOLERANCE' || exception.matchId
  );
  const suggested: ResolutionAction = grnArrived(exception) ? 'REMATCH' : possible[0];
  const [action, setAction] = useState<ResolutionAction>(suggested);
  const [comment, setComment] = useState('');

  const resolve = useMutation({
    mutationFn: () => resolveException(exception, action, comment),
    onSuccess: async () => {
      await queryClient.invalidateQueries();
      onClose();
      notify(RESOLUTION[action].done);
    },
  });

  return (
    <Dialog
      title={`${exceptionLabel(exception.exceptionType)}${invoice ? `, hóa đơn ${invoiceNumber(invoice)}` : ''}`}
      onClose={onClose}
    >
      <ApiErrorAlert
        error={asProblem(resolve.error)}
        onReloadResource={async () => {
          await queryClient.invalidateQueries();
          onClose();
        }}
      />
      <p>{exceptionMessage(exception)}</p>
      {guide && <p className="mt-2 text-ink-soft">{guide.advice}</p>}

      <form
        className="mt-5"
        onSubmit={(e: FormEvent) => {
          e.preventDefault();
          resolve.mutate();
        }}
      >
        <fieldset>
          <legend className="mb-1 font-bold">Cách xử lý</legend>
          {possible.map((value) => (
            <label
              key={value}
              className="flex cursor-pointer gap-3 border-t border-rule py-3 first-of-type:border-t-0 has-checked:bg-pen-wash"
            >
              <input
                type="radio"
                name="action"
                value={value}
                checked={action === value}
                onChange={() => setAction(value)}
                className="mt-1 ml-2 size-4.5 flex-none accent-pen"
              />
              <span>
                <span className="block font-semibold">{RESOLUTION[value].label}</span>
                <span className="block text-ink-soft">{RESOLUTION[value].effect}</span>
              </span>
            </label>
          ))}
        </fieldset>
        <TextAreaField
          key={RESOLUTION[action].needsReason ? 'reason' : 'note'}
          className="mt-4"
          label={RESOLUTION[action].needsReason ? 'Lý do' : 'Ghi chú'}
          required={RESOLUTION[action].needsReason}
          maxLength={500}
          value={comment}
          onChange={(e) => setComment(e.target.value)}
        />
        <DialogActions>
          <button type="button" className="btn" onClick={onClose}>
            Thôi
          </button>
          <button type="submit" className="btn btn-primary" disabled={resolve.isPending}>
            {resolve.isPending ? 'Đang xử lý…' : RESOLUTION[action].label}
          </button>
        </DialogActions>
      </form>
    </Dialog>
  );
}
