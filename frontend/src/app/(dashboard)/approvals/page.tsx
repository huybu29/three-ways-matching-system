'use client';

import { FormEvent, Suspense, useState } from 'react';
import Link from 'next/link';
import { useRouter, useSearchParams } from 'next/navigation';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { ReasonDialog } from '@/components/documents/ReasonDialog';
import { InvoiceSummary } from '@/components/matching/InvoiceSummary';
import { QueueLayout } from '@/components/matching/QueueLayout';
import { ThreeWayTable } from '@/components/matching/ThreeWayTable';
import { FilterSelect, TextAreaField } from '@/components/ui/Field';
import { useNotice } from '@/components/ui/Notice';
import { PageHeader } from '@/components/ui/Page';
import { getInvoice, InvoiceDto, invoiceNumber, InvoiceStatus, listInvoices } from '@/lib/api/invoices';
import { decideMatch, listMatches, MatchProposalDto } from '@/lib/api/matches';
import { fetchAllPages } from '@/lib/api/pagination';
import { useAuth } from '@/lib/auth/AuthContext';
import { formatMoney } from '@/lib/format';
import { asProblem } from '@/lib/problem';
import { useOpenExceptions, useSuppliers } from '@/lib/queries';

type View = 'PROPOSED' | 'APPROVED';
type Decision = 'approve' | 'reject' | 'post';

const VIEW_LABEL: Record<View, string> = { PROPOSED: 'Chờ duyệt', APPROVED: 'Chờ ghi sổ' };
const INVOICE_STATUSES: Record<View, InvoiceStatus[]> = {
  PROPOSED: ['MATCHED', 'EXCEPTION'],
  APPROVED: ['APPROVED'],
};

export default function ApprovalsPage() {
  return (
    <Suspense fallback={<p className="text-ink-soft">Đang tải…</p>}>
      <Approvals />
    </Suspense>
  );
}

function Approvals() {
  const router = useRouter();
  const params = useSearchParams();
  const { hasAnyRole } = useAuth();
  const { nameOf } = useSuppliers();
  const { ofInvoice } = useOpenExceptions();
  const preferred: View = hasAnyRole(['POSTER']) && !hasAnyRole(['APPROVER']) ? 'APPROVED' : 'PROPOSED';
  const asked = params.get('view');
  const view: View = asked === 'PROPOSED' || asked === 'APPROVED' ? asked : preferred;

  const query = useQuery({
    queryKey: ['matches', 'queue', view],
    queryFn: async () => {
      const [matches, ...invoiceLists] = await Promise.all([
        fetchAllPages((page) => listMatches({ status: view, ...page })),
        ...INVOICE_STATUSES[view].map((status) => fetchAllPages((page) => listInvoices({ status, ...page }))),
      ]);
      const invoices = new Map(invoiceLists.flat().map((inv) => [inv.id, inv]));
      return matches.map((match) => ({ match, invoice: invoices.get(match.invoice_id) }));
    },
  });

  const entries = query.data ?? [];
  const selectedId = params.get('match') ?? entries[0]?.match.id ?? null;
  const selected = entries.find(({ match }) => match.id === selectedId)?.match;

  const note = (match: MatchProposalDto, invoice?: InvoiceDto) => {
    const open = ofInvoice(match.invoice_id).length;
    if (open > 0) return <span className="font-semibold text-bad">Còn {open} ngoại lệ</span>;
    if (match.has_variance_exception || invoice?.status === 'EXCEPTION') {
      return <span className="text-warn">Ngoại lệ đã xử lý</span>;
    }
    return <span className="text-ok">Không có ngoại lệ</span>;
  };

  return (
    <>
      <PageHeader title="Duyệt và ghi sổ" />
      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />
      <QueueLayout
        listLabel="Danh sách đối chiếu"
        loading={query.isLoading}
        empty={view === 'PROPOSED' ? 'Không còn đối chiếu nào chờ duyệt.' : 'Không còn đối chiếu nào chờ ghi sổ.'}
        selectedId={selectedId}
        filters={
          <FilterSelect
            label="Hiện đối chiếu"
            value={view}
            onChange={(e) => router.replace(`/approvals?view=${e.target.value}`, { scroll: false })}
          >
            {(Object.keys(VIEW_LABEL) as View[]).map((value) => (
              <option key={value} value={value}>
                {VIEW_LABEL[value]}
              </option>
            ))}
          </FilterSelect>
        }
        items={entries.map(({ match, invoice }) => ({
          id: match.id,
          href: `/approvals?view=${view}&match=${match.id}`,
          title: invoice ? invoiceNumber(invoice) : 'Hóa đơn',
          subtitle: invoice ? nameOf(invoice.supplier_id) : '',
          amount: invoice ? formatMoney(invoice.total, invoice.currency) : '',
          footer: note(match, invoice),
        }))}
      >
        {selected ? (
          <Decide
            key={selected.id}
            match={selected}
            onDone={() => router.replace(`/approvals?view=${view}`, { scroll: false })}
          />
        ) : (
          !query.isLoading &&
          entries.length > 0 && <p className="text-ink-soft">Đối chiếu này không còn trong danh sách. Chọn mục khác.</p>
        )}
      </QueueLayout>
    </>
  );
}

function Decide({ match, onDone }: { match: MatchProposalDto; onDone: () => void }) {
  const { ofInvoice } = useOpenExceptions();
  const exceptions = ofInvoice(match.invoice_id);
  const invoiceQuery = useQuery({
    queryKey: ['invoice', match.invoice_id],
    queryFn: () => getInvoice(match.invoice_id),
  });
  const invoice = invoiceQuery.data;

  if (!invoice) {
    return invoiceQuery.error ? (
      <ApiErrorAlert error={asProblem(invoiceQuery.error)} onReloadResource={() => invoiceQuery.refetch()} />
    ) : (
      <p className="text-ink-soft">Đang tải…</p>
    );
  }

  return (
    <article>
      <InvoiceSummary invoice={invoice} readyForApproval={match.status === 'PROPOSED' && exceptions.length === 0} />
      <ThreeWayTable invoice={invoice} match={match} exceptions={exceptions} />
      <DecisionPanel match={match} invoice={invoice} openExceptions={exceptions.length} onDone={onDone} />
    </article>
  );
}

function DecisionPanel({
  match,
  invoice,
  openExceptions,
  onDone,
}: {
  match: MatchProposalDto;
  invoice: InvoiceDto;
  openExceptions: number;
  onDone: () => void;
}) {
  const { user, hasAnyRole } = useAuth();
  const queryClient = useQueryClient();
  const { notify } = useNotice();
  const [note, setNote] = useState('');
  const [noteError, setNoteError] = useState<string | null>(null);
  const [confirmPost, setConfirmPost] = useState(false);
  const number = invoiceNumber(invoice);

  const decide = useMutation({
    mutationFn: (action: Decision) => decideMatch(match, action, note),
    onSuccess: async (_, action) => {
      await queryClient.invalidateQueries();
      notify(
        action === 'approve'
          ? `Đã duyệt hóa đơn ${number}, chuyển sang chờ ghi sổ`
          : action === 'reject'
            ? `Đã từ chối hóa đơn ${number}`
            : `Đã ghi sổ hóa đơn ${number}`
      );
      onDone();
    },
  });
  const reload = async () => {
    decide.reset();
    setConfirmPost(false);
    await queryClient.invalidateQueries();
  };

  const mine = match.proposed_by === user?.id;
  const approvedByMe = match.approved_by === user?.id;
  const forApproval = match.status === 'PROPOSED';

  const blocked = forApproval
    ? !hasAnyRole(['APPROVER'])
      ? 'Chờ người có vai trò Duyệt.'
      : mine
        ? 'Bạn là người tạo đối chiếu này nên không được tự duyệt. Cần một người duyệt khác.'
        : null
    : !hasAnyRole(['POSTER'])
      ? 'Chờ người có vai trò Ghi sổ.'
      : mine || approvedByMe
        ? `Bạn là người ${mine ? 'tạo' : 'duyệt'} đối chiếu này nên không được ghi sổ. Cần một người ghi sổ khác.`
        : null;

  if (blocked) return <p className="note mt-6">{blocked}</p>;

  if (!forApproval) {
    return (
      <div className="mt-6">
        <button type="button" className="btn btn-primary" onClick={() => setConfirmPost(true)}>
          Ghi sổ
        </button>
        {confirmPost && (
          <ReasonDialog
            title={`Ghi sổ hóa đơn ${number}?`}
            confirmLabel="Ghi sổ"
            pending={decide.isPending}
            error={asProblem(decide.error)}
            onConfirm={() => decide.mutate('post')}
            onClose={() => {
              decide.reset();
              setConfirmPost(false);
            }}
            onReload={reload}
          >
            <p>
              Ghi nhận công nợ <strong>{formatMoney(invoice.total, invoice.currency)}</strong>. Sau khi ghi sổ, hóa đơn
              không sửa hay hủy được nữa.
            </p>
          </ReasonDialog>
        )}
      </div>
    );
  }

  // Hóa đơn từng có ngoại lệ thì máy chủ luôn đòi căn cứ, kể cả khi ngoại lệ đã xử lý xong
  const noteNeeded = match.has_variance_exception || invoice.status === 'EXCEPTION';
  const act = (action: 'approve' | 'reject') => {
    if (!note.trim() && action === 'reject') return setNoteError('Nhập lý do từ chối để người đối chiếu biết phải sửa gì.');
    if (!note.trim() && noteNeeded) return setNoteError('Hóa đơn này từng có ngoại lệ, cần ghi căn cứ trước khi duyệt.');
    setNoteError(null);
    decide.mutate(action);
  };

  return (
    <form
      className="mt-6 max-w-[40rem]"
      onSubmit={(e: FormEvent) => {
        e.preventDefault();
        act('approve');
      }}
    >
      {openExceptions > 0 && (
        <p className="note note-warn mb-5">
          Hóa đơn còn {openExceptions} ngoại lệ chưa xử lý nên chưa duyệt được.{' '}
          <Link href={`/exceptions?invoice=${invoice.id}`} className="font-semibold">
            Xử lý ngoại lệ
          </Link>
        </p>
      )}
      <ApiErrorAlert error={asProblem(decide.error)} onReloadResource={reload} />
      <TextAreaField
        label="Ghi chú duyệt hoặc lý do từ chối"
        required={noteNeeded}
        aria-required={noteNeeded}
        hint={
          noteError
            ? undefined
            : noteNeeded
              ? 'Hóa đơn này từng có ngoại lệ, cần ghi căn cứ duyệt.'
              : 'Bắt buộc khi từ chối.'
        }
        error={noteError}
        maxLength={500}
        value={note}
        onChange={(e) => {
          setNote(e.target.value);
          setNoteError(null);
        }}
      />
      <div className="mt-4 flex flex-wrap gap-3">
        <button type="submit" className="btn btn-primary" formNoValidate disabled={decide.isPending || openExceptions > 0}>
          Duyệt
        </button>
        <button type="button" className="btn btn-danger" disabled={decide.isPending} onClick={() => act('reject')}>
          Từ chối
        </button>
      </div>
    </form>
  );
}
