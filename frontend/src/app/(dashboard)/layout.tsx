import { RoleGuard } from '@/lib/auth/RoleGuard';
import { DashboardShell } from '@/components/layouts/DashboardShell';

export default function DashboardLayout({ children }: { children: React.ReactNode }) {
  return (
    <RoleGuard>
      <DashboardShell>{children}</DashboardShell>
    </RoleGuard>
  );
}