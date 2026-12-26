'use client';

import Link from 'next/link';
import { useQuery } from '@tanstack/react-query';
import { PageHeader } from '@/components/ui/Page';
import { listExceptions } from '@/lib/api/exceptions';
import { InvoiceStatus, listInvoices } from '@/lib/api/invoices';
import { listMatches } from '@/lib/api/matches';
import { CursorResponse, UserRole } from '@/lib/api/types';
import { useAuth } from '@/lib/auth/AuthContext';

interface Count {
  value: number;
  more: boolean;
}

const LIMIT = 100;

function countOf<T>(page: CursorResponse<T>, keep: (item: T) => boolean = () => true): Count {
  return { value: page.items.filter(keep).length, more: page.has_more };
}

const countInvoices = async (status: InvoiceStatus) => countOf(await listInvoices({ status, limit: LIMIT }));

interface Task {
  key: string;
  roles: UserRole[];
  title: string;
  help: string;
  href: string;
  action: string;
  load: (userId: string) => Promise<Count>;
}

const TASKS: Task[] = [
  {
    key: 'received',
    roles: ['MATCHER', 'ADMIN'],
    title: 'Hóa đơn chưa đối chiếu',
    help: 'Hóa đơn đã nhập nhưng chưa so với đơn đặt hàng và phiếu nhập kho.',
    href: '/matching?view=RECEIVED',
    action: 'Đối chiếu',
    load: () => countInvoices('RECEIVED'),
  },
  {
    key: 'exceptions',
    roles: ['MATCHER', 'APPROVER', 'ADMIN'],
    title: 'Ngoại lệ chưa xử lý',
    help: 'Chỗ lệch hoặc thiếu chứng từ khiến hóa đơn chưa đi tiếp được.',
    href: '/exceptions',
    action: 'Xử lý ngoại lệ',
    load: async () => countOf(await listExceptions({ status: 'OPEN', limit: LIMIT })),
  },
  {
    key: 'rejected',
    roles: ['MATCHER'],
    title: 'Hóa đơn bị từ chối duyệt',
    help: 'Người duyệt đã trả lại. Xem lý do rồi đối chiếu lại.',
    href: '/matching?view=REJECTED',
    action: 'Xem lý do',
    load: () => countInvoices('REJECTED'),
  },
  {
    key: 'approve',
    roles: ['APPROVER', 'ADMIN'],
    title: 'Đối chiếu chờ duyệt',
    help: 'Không tính đối chiếu do chính bạn tạo, vì bạn không được tự duyệt.',
    href: '/approvals?view=PROPOSED',
    action: 'Duyệt',
    load: async (userId) =>
      countOf(await listMatches({ status: 'PROPOSED', limit: LIMIT }), (m) => m.proposed_by !== userId),
  },
  {
    key: 'post',
    roles: ['POSTER', 'ADMIN'],
    title: 'Đối chiếu chờ ghi sổ',
    help: 'Đã duyệt xong, chỉ còn ghi sổ.',
    href: '/approvals?view=APPROVED',
    action: 'Ghi sổ',
    load: async () => countOf(await listMatches({ status: 'APPROVED', limit: LIMIT })),
  },
];

const LINKS: Array<{ roles: UserRole[]; href: string; label: string; help: string }> = [
  {
    roles: ['AUDITOR', 'ADMIN'],
    href: '/audit-logs',
    label: 'Nhật ký kiểm toán',
    help: 'Ai đã làm gì, lúc nào, dữ liệu trước và sau.',
  },
  {
    roles: ['AUDITOR', 'POSTER', 'ADMIN'],
    href: '/reports/vat-input',
    label: 'Thuế GTGT đầu vào',
    help: 'Bảng kê hóa đơn đã ghi sổ theo tháng hoặc quý.',
  },
];

function TaskRow({ task, userId }: { task: Task; userId: string }) {
  const { data, isError } = useQuery({
    queryKey: ['task-count', task.key, userId],
    queryFn: () => task.load(userId),
  });
  const empty = data?.value === 0 && !data.more;

  return (
    <li className="grid grid-cols-[2.75rem_minmax(0,1fr)] items-center gap-x-5 gap-y-3 border-b border-rule py-4 sm:grid-cols-[3.5rem_minmax(0,1fr)_auto]">
      <p
        className={`text-3xl font-bold tabular-nums leading-none [font-stretch:84%] ${empty ? 'text-ink-soft' : ''}`}
      >
        {data ? `${data.value}${data.more ? '+' : ''}` : isError ? '?' : '…'}
      </p>
      <div>
        <h2>{task.title}</h2>
        <p className="text-ink-soft">{isError ? 'Chưa đếm được. Tải lại trang để thử lại.' : empty ? 'Không còn việc nào.' : task.help}</p>
      </div>
      <Link href={task.href} className={`btn col-start-2 w-fit sm:col-start-3 ${empty ? 'btn-row' : ''}`}>
        {empty ? 'Xem danh sách' : task.action}
      </Link>
    </li>
  );
}

export default function TasksPage() {
  const { user, hasAnyRole } = useAuth();
  const canOnlyWatch = !hasAnyRole(['MATCHER', 'APPROVER', 'POSTER']);
  const tasks = TASKS.filter((task) => hasAnyRole(task.roles));
  const links = LINKS.filter((link) => hasAnyRole(link.roles));

  return (
    <>
      <PageHeader
        title="Việc cần làm"
        description={
          tasks.length > 0 && canOnlyWatch
            ? 'Tài khoản quản trị xem được tiến độ, còn đối chiếu, duyệt và ghi sổ do các vai trò khác làm.'
            : undefined
        }
      />
      {tasks.length > 0 && user && (
        <ul className="max-w-[62rem] border-t border-ink">
          {tasks.map((task) => (
            <TaskRow
              key={task.key}
              task={canOnlyWatch ? { ...task, action: 'Xem danh sách' } : task}
              userId={user.id}
            />
          ))}
        </ul>
      )}
      {links.length > 0 && (
        <section className={tasks.length > 0 ? 'mt-10' : ''}>
          <h2 className="mb-3">Tra cứu</h2>
          <ul className="space-y-3">
            {links.map((link) => (
              <li key={link.href}>
                <Link href={link.href} className="font-semibold">
                  {link.label}
                </Link>
                <p className="text-ink-soft">{link.help}</p>
              </li>
            ))}
          </ul>
        </section>
      )}
    </>
  );
}
