'use client';

import { useState } from 'react';
import { useInfiniteQuery } from '@tanstack/react-query';
import { ApiErrorAlert } from '@/components/common/ApiErrorAlert';
import { Dialog, DialogActions } from '@/components/ui/Dialog';
import { FilterInput, FilterSelect } from '@/components/ui/Field';
import { EmptyRow, FilterBar, LoadMore, PageHeader } from '@/components/ui/Page';
import { LedgerScroll } from '@/components/ui/LedgerScroll';
import { AuditLogDto, listAuditLogs } from '@/lib/api/audit';
import { invoiceNumber } from '@/lib/api/invoices';
import { auditChanges, auditSubject } from '@/lib/auditDiff';
import { useAuth } from '@/lib/auth/AuthContext';
import { RoleGuard } from '@/lib/auth/RoleGuard';
import { formatDateTime } from '@/lib/format';
import { actorName, auditActionLabel, ENTITY_LABEL } from '@/lib/labels';
import { asProblem } from '@/lib/problem';
import { useInvoicesById } from '@/lib/queries';
import { useSettled } from '@/lib/useSettled';

const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

const instant = (local: string) => (local ? new Date(local).toISOString() : undefined);

export default function AuditLogsPage() {
  return (
    <RoleGuard allowedRoles={['ADMIN', 'AUDITOR']}>
      <AuditLogs />
    </RoleGuard>
  );
}

function AuditLogs() {
  const { user } = useAuth();
  const [entityType, setEntityType] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [actor, setActor] = useState('');
  const [entityId, setEntityId] = useState('');
  const [selected, setSelected] = useState<AuditLogDto | null>(null);

  // Người dùng còn đang gõ thì chưa hỏi máy chủ
  const actorText = useSettled(actor.trim());
  const entityText = useSettled(entityId.trim());
  const entityIdWrong = entityText !== '' && !UUID.test(entityText);
  const filtered = Boolean(entityType || from || to || actor || entityId);
  const filters = {
    entity_type: entityType || undefined,
    entity_id: entityText || undefined,
    actor_id: UUID.test(actorText) ? actorText : undefined,
    actor_username: actorText && !UUID.test(actorText) ? actorText : undefined,
    from: instant(from),
    to: instant(to),
  };
  const query = useInfiniteQuery({
    queryKey: ['audit-logs', filters],
    queryFn: ({ pageParam }) => listAuditLogs({ ...filters, limit: 50, cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
    enabled: !entityIdWrong,
  });

  const logs = entityIdWrong ? [] : (query.data?.pages ?? []).flatMap((page) => page.items);
  const usernames = Array.from(new Set(logs.map((log) => log.actor_username ?? '').filter(Boolean))).sort();
  const invoices = useInvoicesById(logs.map((log) => auditSubject(log).invoiceId ?? ''));

  const subjectOf = (log: AuditLogDto): string => {
    const { text, invoiceId } = auditSubject(log);
    const invoice = invoiceId ? invoices.get(invoiceId) : undefined;
    if (text || !invoice) return text;
    return log.entity_type === 'INVOICE' ? invoiceNumber(invoice) : `hóa đơn ${invoiceNumber(invoice)}`;
  };
  const clear = () => {
    setEntityType('');
    setActor('');
    setEntityId('');
    setFrom('');
    setTo('');
  };

  return (
    <>
      <PageHeader
        title="Nhật ký kiểm toán"
      />

      <FilterBar>
        <FilterSelect label="Loại chứng từ" value={entityType} onChange={(e) => setEntityType(e.target.value)}>
          <option value="">Tất cả</option>
          {Object.entries(ENTITY_LABEL).map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </FilterSelect>
        <FilterInput
          label="Người thực hiện"
          placeholder="Tên đăng nhập"
          type="search"
          list="nguoi-thuc-hien"
          autoComplete="off"
          spellCheck={false}
          value={actor}
          onChange={(e) => setActor(e.target.value)}
        />
        <datalist id="nguoi-thuc-hien">
          {usernames.map((name) => (
            <option key={name} value={name} />
          ))}
        </datalist>
        <FilterInput
          label="Mã chứng từ"
          placeholder="Dán nguyên cả mã"
          type="search"
          autoComplete="off"
          spellCheck={false}
          value={entityId}
          onChange={(e) => setEntityId(e.target.value)}
          error={entityIdWrong ? 'Mã gồm 36 ký tự, dán nguyên cả mã' : null}
        />
        <FilterInput label="Từ lúc" type="datetime-local" value={from} onChange={(e) => setFrom(e.target.value)} />
        <FilterInput label="Đến lúc" type="datetime-local" value={to} onChange={(e) => setTo(e.target.value)} />
        {filtered && (
          <button type="button" className="btn" onClick={clear}>
            Bỏ lọc
          </button>
        )}
      </FilterBar>

      <ApiErrorAlert error={asProblem(query.error)} onReloadResource={() => query.refetch()} />

      <LedgerScroll label="Bảng nhật ký">
        <table className="ledger">
          <caption className="sr-only">Nhật ký kiểm toán, mới nhất ở trên</caption>
          <thead>
            <tr>
              <th scope="col">Thời điểm</th>
              <th scope="col">Người thực hiện</th>
              <th scope="col">Việc đã làm</th>
              <th scope="col">Chứng từ</th>
              <th scope="col">
                <span className="sr-only">Thao tác</span>
              </th>
            </tr>
          </thead>
          <tbody>
            {logs.length === 0 && (
              <EmptyRow columns={5} loading={query.isLoading} failed={query.isError}>
                Không có thay đổi nào khớp bộ lọc.
              </EmptyRow>
            )}
            {logs.map((log) => (
              <tr key={log.id}>
                <td className="date">{formatDateTime(log.occurred_at)}</td>
                <td className="whitespace-nowrap">
                  <Actor log={log} mine={log.actor_id === user?.id} />
                </td>
                <th scope="row" className="whitespace-nowrap">
                  {auditActionLabel(log.action)}
                </th>
                <td>
                  {ENTITY_LABEL[log.entity_type] ?? log.entity_type} {subjectOf(log)}
                </td>
                <td className="text-right">
                  <button
                    type="button"
                    className="btn btn-row"
                    aria-label={`Xem thay đổi: ${auditActionLabel(log.action)} ${subjectOf(log)}`}
                    onClick={() => setSelected(log)}
                  >
                    Xem thay đổi
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </LedgerScroll>

      <LoadMore
        hasMore={query.hasNextPage}
        loading={query.isFetchingNextPage}
        onLoad={() => query.fetchNextPage()}
        label="Xem thêm nhật ký"
      />

      {selected && (
        <ChangeDialog
          log={selected}
          subject={subjectOf(selected)}
          mine={selected.actor_id === user?.id}
          onClose={() => setSelected(null)}
          onShowActor={(who) => {
            setSelected(null);
            clear();
            setActor(who);
          }}
          onShowEntity={(id) => {
            setSelected(null);
            clear();
            setEntityId(id);
          }}
        />
      )}
    </>
  );
}

function Actor({ log, mine }: { log: AuditLogDto; mine: boolean }) {
  if (!log.actor_id) return <>Hệ thống</>;
  const role = actorName(log.actor_roles ?? []);
  if (!log.actor_username) return <>{role}</>;
  return (
    <>
      {log.actor_username}
      <span className="text-ink-soft">{mine ? ', là bạn' : `, ${role.toLowerCase()}`}</span>
    </>
  );
}

function ChangeDialog({
  log,
  subject,
  mine,
  onClose,
  onShowActor,
  onShowEntity,
}: {
  log: AuditLogDto;
  subject: string;
  mine: boolean;
  onClose: () => void;
  onShowActor: (usernameOrId: string) => void;
  onShowEntity: (id: string) => void;
}) {
  const changes = auditChanges(log);
  const created = !log.before_data;
  const entity = `${ENTITY_LABEL[log.entity_type] ?? log.entity_type} ${subject}`.trim();
  const actorId = log.actor_id;

  return (
    <Dialog title={`${auditActionLabel(log.action)}: ${entity}`} onClose={onClose} width="48rem">
      <dl className="mb-5 grid gap-x-8 gap-y-3 sm:grid-cols-[auto_1fr]">
        <div>
          <dt className="text-sm text-ink-soft">Người thực hiện</dt>
          <dd>
            <Actor log={log} mine={mine} />
          </dd>
        </div>
        <div>
          <dt className="text-sm text-ink-soft">Thời điểm</dt>
          <dd className="tabular-nums">{formatDateTime(log.occurred_at)}</dd>
        </div>
      </dl>

      {changes.length === 0 ? (
        <p className="text-ink-soft">Không có trường nào đổi giá trị. Xem dữ liệu gốc bên dưới.</p>
      ) : (
        <LedgerScroll label="Bảng thay đổi">
          <table className="ledger">
            <thead>
              <tr>
                <th scope="col">Trường</th>
                {!created && <th scope="col">Trước</th>}
                <th scope="col">{created ? 'Giá trị' : 'Sau'}</th>
              </tr>
            </thead>
            <tbody>
              {changes.map((change) => (
                <tr key={change.field}>
                  <th scope="row">{change.label}</th>
                  {!created && <td className="text-ink-soft">{change.before || 'Trống'}</td>}
                  <td>{change.after || 'Trống'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </LedgerScroll>
      )}

      <details className="mt-5">
        <summary className="font-semibold text-pen">Dữ liệu gốc và mã tra cứu</summary>
        <dl className="mt-3 grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 text-sm [&_dd]:break-all">
          <dt className="text-ink-soft">Mã chứng từ</dt>
          <dd>{log.entity_id}</dd>
          <dt className="text-ink-soft">Mã người dùng</dt>
          <dd>{actorId ?? 'Hệ thống'}</dd>
          <dt className="text-ink-soft">Mã yêu cầu</dt>
          <dd>{log.request_id ?? 'Không có'}</dd>
          <dt className="text-ink-soft">Địa chỉ IP</dt>
          <dd>{log.ip_address ?? 'Không có'}</dd>
        </dl>
        <div className="mt-3 grid gap-4 sm:grid-cols-2">
          {[
            ['Trước', log.before_data],
            ['Sau', log.after_data],
          ].map(([title, data]) => (
            <div key={title as string} className="min-w-0">
              <h3 className="mb-1 text-base">{title as string}</h3>
              <pre className="max-h-72 overflow-auto border border-rule bg-desk p-3 text-sm" tabIndex={0}>
                {data ? JSON.stringify(data, null, 2) : 'Không có'}
              </pre>
            </div>
          ))}
        </div>
      </details>

      <DialogActions>
        {actorId && (
          <button type="button" className="btn" onClick={() => onShowActor(log.actor_username ?? actorId)}>
            Mọi thao tác của người này
          </button>
        )}
        <button type="button" className="btn" onClick={() => onShowEntity(log.entity_id)}>
          Lịch sử chứng từ này
        </button>
      </DialogActions>
    </Dialog>
  );
}
