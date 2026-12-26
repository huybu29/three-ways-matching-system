'use client';

import { Suspense, useState } from 'react';
import Link from 'next/link';
import { useRouter, useSearchParams } from 'next/navigation';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { ReasonDialog } from '@/components/documents/ReasonDialog';
import { InvoiceSummary } from '@/components/matching/InvoiceSummary';
import { ManualMatchBuilder } from '@/components/matching/ManualMatchBuilder';
import { QueueLayout } from '@/components/matching/QueueLayout';
import { ThreeWayTable } from '@/components/matching/ThreeWayTable';
import { FilterInput, FilterSelect } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { PageHeader } from '@/components/ui/Page';
import { Status } from '@/components/ui/Status';
import { getInvoice, invoiceNumber, InvoiceStatus, listInvoices } from '@/lib/api/invoices';
import { cancelMatch, listMatches, MatchProposalDto, runAutoMatch } from '@/lib/api/matches';
import { fetchAllPages } from '@/lib/api/pagination';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatMoney, formatPercent, toNumber } from '@/lib/format';
import { exceptionLabel, exceptionMessage, INVOICE_STATUS, MATCH_STATUS } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useOpenExceptions, useSuppliers } from '@/lib/queries';

const VIEWS: Record<string, { label: string; statuses: Array<InvoiceStatus | undefined> }> = {
  TODO: { label: 'Cần xử lý', statuses: ['RECEIVED', 'EXCEPTION', 'REJECTED'] },
  RECEIVED: { label: INVOICE_STATUS.RECEIVED.text, statuses: ['RECEIVED'] },
  EXCEPTION: { label: INVOICE_STATUS.EXCEPTION.text, statuses: ['EXCEPTION'] },
  REJECTED: { label: INVOICE_STATUS.REJECTED.text, statuses: ['REJECTED'] },
  MATCHED: { label: INVOICE_STATUS.MATCHED.text, statuses: ['MATCHED'] },
  APPROVED: { label: INVOICE_STATUS.APPROVED.text, statuses: ['APPROVED'] },
  POSTED: { label: INVOICE_STATUS.POSTED.text, statuses: ['POSTED'] },
  ALL: { label: 'Tất cả hóa đơn', statuses: [undefined] },
};

const ACTIVE = ['PROPOSED', 'APPROVED', 'POSTED'];

export default function MatchingPage() {
  return (
    <Suspense fallback={<p className="text-ink-soft">Đang tải…</p>}>
      <Matching />
    </Suspense>
  );
}

function Matching() {
  const router = useRouter();
  const params = useSearchParams();
  const view = VIEWS[params.get('view') ?? ''] ? (params.get('view') as string) : 'TODO';
  const { nameOf } = useSuppliers();
  const [search, setSearch] = useState('');

  const query = useQuery({
    queryKey: ['invoices', 'queue', view],
    queryFn: async () => {
      const lists = await Promise.all(
        VIEWS[view].statuses.map((status) => fetchAllPages((page) => listInvoices({ status, ...page })))
      );
      return lists.flat().sort((a, b) => b.created_at.localeCompare(a.created_at));
    },
  });

  const needle = search.trim().toLowerCase();
  const invoices = (query.data ?? []).filter(
    (inv) => !needle || `${invoiceNumber(inv)} ${nameOf(inv.supplier_id)}`.toLowerCase().includes(needle)
  );
  const selectedId = params.get('invoice') ?? invoices[0]?.id ?? null;
  const hrefFor = (invoiceId: string) => `/matching?view=${view}&invoice=${invoiceId}`;

  return (
    <>
      <PageHeader title="Đối chiếu" />
      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />
      <QueueLayout
        listLabel="Danh sách hóa đơn"
        loading={query.isLoading}
        empty={needle ? 'Không có hóa đơn nào khớp.' : 'Không có hóa đơn nào ở mục này.'}
        selectedId={selectedId}
        filters={
          <>
            <FilterSelect
              label="Hiện hóa đơn"
              value={view}
              onChange={(e) => router.replace(`/matching?view=${e.target.value}`, { scroll: false })}
            >
              {Object.entries(VIEWS).map(([value, { label }]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </FilterSelect>
            <FilterInput
              label="Tìm theo số hoặc nhà cung cấp"
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
          </>
        }
        items={invoices.map((inv) => ({
          id: inv.id,
          href: hrefFor(inv.id),
          title: invoiceNumber(inv),
          subtitle: nameOf(inv.supplier_id),
          amount: formatMoney(inv.total, inv.currency),
          // Danh sách chỉ có một trạng thái thì không cần lặp lại trên từng dòng
          footer:
            VIEWS[view].statuses.length > 1 || view === 'ALL' ? (
              <Status label={INVOICE_STATUS[inv.status]} fallback={inv.status} />
            ) : undefined,
        }))}
      >
        {selectedId ? (
          <InvoiceDetail key={selectedId} invoiceId={selectedId} />
        ) : (
          !query.isLoading && <p className="text-ink-soft">Chọn một hóa đơn trong danh sách để xem.</p>
        )}
      </QueueLayout>
    </>
  );
}

function InvoiceDetail({ invoiceId }: { invoiceId: string }) {
  const { hasAnyRole } = useAuth();
  const canMatch = hasAnyRole(['MATCHER']);
  const canCancel = hasAnyRole(['MATCHER', 'APPROVER']);
  const queryClient = useQueryClient();
  const { notify } = useNotice();
  const [manual, setManual] = useState(false);
  const [cancelling, setCancelling] = useState<MatchProposalDto | null>(null);
  const { ofInvoice } = useOpenExceptions();

  const invoiceQuery = useQuery({ queryKey: ['invoice', invoiceId], queryFn: () => getInvoice(invoiceId) });
  const matchesQuery = useQuery({
    queryKey: ['matches', 'of-invoice', invoiceId],
    queryFn: () => fetchAllPages((page) => listMatches({ invoice_id: invoiceId, ...page })),
  });

  const autoMatch = useMutation({
    mutationFn: () => runAutoMatch(invoiceId),
    onSuccess: async (result) => {
      await queryClient.invalidateQueries();
      if (result.exceptions.length > 0) {
        notify(`Đối chiếu xong, có ${result.exceptions.length} chỗ cần xử lý`, 'warn');
      } else {
        notify('Hóa đơn khớp, đã chuyển sang chờ duyệt');
      }
    },
  });
  const cancel = useMutation({
    mutationFn: ({ match, reason }: { match: MatchProposalDto; reason: string }) =>
      cancelMatch(match.id, reason, match.version),
    onSuccess: async () => {
      await queryClient.invalidateQueries();
      setCancelling(null);
      notify('Đã hủy đối chiếu, số lượng đang giữ đã trả lại cho đơn đặt hàng');
    },
  });

  if (invoiceQuery.error) {
    return <ApiErrorAlert error={asProblem(invoiceQuery.error)} onReloadResource={() => invoiceQuery.refetch()} />;
  }
  const invoice = invoiceQuery.data;
  if (!invoice || !matchesQuery.data) {
    return matchesQuery.error ? (
      <ApiErrorAlert error={asProblem(matchesQuery.error)} onReloadResource={() => matchesQuery.refetch()} />
    ) : (
      <p className="text-ink-soft">Đang tải…</p>
    );
  }

  const matches = matchesQuery.data;
  const match = matches.find((m) => ACTIVE.includes(m.status)) ?? null;
  const history = matches.filter((m) => m !== match);
  const exceptions = ofInvoice(invoiceId);
  const finished = invoice.status === 'POSTED' || invoice.status === 'VOID';
  const canStart = canMatch && !match && !finished;

  return (
    <article>
      <InvoiceSummary
        invoice={invoice}
        readyForApproval={match?.status === 'PROPOSED' && exceptions.length === 0}
        actions={
          <>
            {canStart && (
              <>
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={autoMatch.isPending}
                  onClick={() => autoMatch.mutate()}
                >
                  {autoMatch.isPending ? 'Đang đối chiếu…' : 'Đối chiếu tự động'}
                </button>
                <button type="button" className="btn" aria-expanded={manual} onClick={() => setManual((v) => !v)}>
                  Ghép tay
                </button>
              </>
            )}
            {match && canCancel && match.status !== 'POSTED' && (
              <button
                type="button"
                className="btn btn-danger"
                onClick={() => {
                  cancel.reset();
                  setCancelling(match);
                }}
              >
                Hủy đối chiếu
              </button>
            )}
          </>
        }
      />

      <ApiErrorAlert
        error={asProblem(autoMatch.error)}
        onReloadResource={() => queryClient.invalidateQueries()}
        onRetryRequest={() => autoMatch.mutate()}
      />

      {invoice.status_reason && (invoice.status === 'REJECTED' || invoice.status === 'VOID') && (
        <p className="note mb-6">
          <strong>Lý do:</strong> {invoice.status_reason}
        </p>
      )}

      {exceptions.length > 0 && (
        <section
          aria-label="Chỗ cần xử lý"
          className="note note-warn mb-6 flex flex-wrap items-center justify-between gap-x-6 gap-y-2"
        >
          <ul className="min-w-0 flex-1 basis-80 space-y-1">
            {exceptions.map((ex) => (
              <li key={ex.id}>
                <strong>{exceptionLabel(ex.exceptionType)}.</strong> {exceptionMessage(ex)}
              </li>
            ))}
          </ul>
          <Link href={`/exceptions?invoice=${invoiceId}`} className="btn btn-small">
            {canCancel ? 'Xử lý ngoại lệ' : 'Xem ngoại lệ'}
          </Link>
        </section>
      )}

      {manual && canStart ? (
        <ManualMatchBuilder
          invoice={invoice}
          onClose={() => setManual(false)}
          onCreated={async () => {
            await queryClient.invalidateQueries();
            setManual(false);
            notify('Đã ghép xong');
          }}
        />
      ) : (
        <ThreeWayTable invoice={invoice} match={match} exceptions={exceptions} />
      )}

      {match && (
        <p className="mt-3 text-ink-soft">
          {match.source === 'MANUAL' ? 'Ghép tay' : 'Ghép tự động'}
          {match.overall_confidence !== null &&
            `, độ tin cậy ${formatPercent(toNumber(match.overall_confidence) * 100)}`}
          .{match.status === 'PROPOSED' && exceptions.length > 0 && ' Bước tiếp theo: xử lý ngoại lệ ở trên.'}
          {match.status === 'PROPOSED' && exceptions.length === 0 && ' Bước tiếp theo: một người có vai trò Duyệt xem và duyệt.'}
          {match.status === 'APPROVED' && ' Bước tiếp theo: một người có vai trò Ghi sổ ghi sổ.'}
        </p>
      )}

      {history.length > 0 && (
        <details className="mt-8">
          <summary className="font-semibold text-pen">Các lần đối chiếu trước ({history.length})</summary>
          <ul className="mt-2 border-t border-rule">
            {history.map((m) => (
              <li key={m.id} className="flex flex-wrap gap-x-6 gap-y-1 border-b border-rule py-2">
                <Status label={MATCH_STATUS[m.status]} fallback={m.status} />
                <span>{m.source === 'MANUAL' ? 'Ghép tay' : 'Ghép tự động'}</span>
                <span className="tabular-nums">{formatMoney(m.total_matched_amount, invoice.currency)}</span>
                {m.summary_reason && <span className="text-ink-soft">{m.summary_reason}</span>}
              </li>
            ))}
          </ul>
        </details>
      )}

      {cancelling && (
        <ReasonDialog
          title="Hủy đối chiếu này?"
          reasonLabel="Lý do hủy"
          reasonRequired
          confirmLabel="Hủy đối chiếu"
          danger
          pending={cancel.isPending}
          error={asProblem(cancel.error)}
          onConfirm={(reason) => cancel.mutate({ match: cancelling, reason })}
          onClose={() => setCancelling(null)}
          onReload={async () => {
            await queryClient.invalidateQueries();
            setCancelling(null);
          }}
        >
          <p>
            Số lượng đang giữ được trả lại cho đơn đặt hàng. Hóa đơn {invoiceNumber(invoice)} quay về trạng thái chưa
            đối chiếu.
          </p>
        </ReasonDialog>
      )}
    </article>
  );
}
