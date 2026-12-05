'use client';

import { FormEvent, useState } from 'react';
import { Lock, LogIn, User } from 'lucide-react';
import { useAuth } from '@/lib/auth/AuthContext';
import { isProblemDetailError } from '@/lib/api/types';

const DEMO_ACCOUNTS = [
  { username: 'admin', label: 'ADMIN (Toàn quyền)' },
  { username: 'buyer', label: 'BUYER (Tạo PO/GRN/NCC)' },
  { username: 'accountant', label: 'ACCOUNTANT (Hóa đơn/Ghi sổ)' },
  { username: 'approver', label: 'APPROVER (Phê duyệt SoD)' },
  { username: 'matcher', label: 'MATCHER (Đối chiếu 3 chiều)' },
];

export default function LoginPage() {
  const { login } = useAuth();
  const [username, setUsername] = useState('admin');
  const [password, setPassword] = useState('admin123');
  const [submitting, setSubmitting] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setErrorMessage(null);
    setSubmitting(true);

    try {
      await login({ username, password });
    } catch (err) {
      if (isProblemDetailError(err)) {
        setErrorMessage(`${err.title}: ${err.detail}`);
      } else {
        setErrorMessage('Đăng nhập thất bại. Vui lòng thử lại.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-950 px-4">
      <div className="w-full max-w-md rounded-2xl border border-slate-800 bg-slate-900/80 p-8 shadow-2xl">
        <div className="mb-6">
          <span className="rounded-md bg-indigo-500/15 px-2.5 py-1 text-xs font-semibold text-indigo-300">
            ERP / AP Automation
          </span>
          <h1 className="mt-3 text-2xl font-bold text-white">Three-Way Matching</h1>
          <p className="mt-1 text-sm text-slate-400">
            Đăng nhập để quản lý chứng từ PO, GRN, Hóa đơn và đối chiếu tự động.
          </p>
        </div>

        {errorMessage && (
          <div className="mb-4 rounded-lg border border-rose-500/40 bg-rose-950/30 px-3.5 py-2.5 text-sm text-rose-300">
            {errorMessage}
          </div>
        )}

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">
              Tên đăng nhập
            </label>
            <div className="relative">
              <User className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-500" />
              <input
                type="text"
                required
                value={username}
                onChange={(e) => setUsername(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-950 py-2 pl-9 pr-3 text-sm text-white outline-none focus:border-indigo-500"
                placeholder="Nhập username"
              />
            </div>
          </div>

          <div>
            <label className="mb-1.5 block text-xs font-medium text-slate-300">Mật khẩu</label>
            <div className="relative">
              <Lock className="pointer-events-none absolute left-3 top-2.5 h-4 w-4 text-slate-500" />
              <input
                type="password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-slate-950 py-2 pl-9 pr-3 text-sm text-white outline-none focus:border-indigo-500"
                placeholder="••••••••"
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="flex w-full items-center justify-center gap-2 rounded-lg bg-indigo-600 px-4 py-2.5 text-sm font-semibold text-white transition hover:bg-indigo-500 disabled:opacity-50"
          >
            <LogIn className="h-4 w-4" />
            {submitting ? 'Đang xác thực...' : 'Đăng nhập'}
          </button>
        </form>

        <div className="mt-6 border-t border-slate-800 pt-4">
          <div className="mb-2 text-xs font-medium text-slate-400">
            Chọn nhanh tài khoản theo vai trò (Mock / Dev):
          </div>
          <div className="flex flex-wrap gap-1.5">
            {DEMO_ACCOUNTS.map((acc) => (
              <button
                key={acc.username}
                type="button"
                onClick={() => {
                  setUsername(acc.username);
                  setPassword(`${acc.username}123`);
                }}
                className="rounded border border-slate-700 bg-slate-800/60 px-2 py-1 text-xs text-slate-300 transition hover:border-indigo-500/50 hover:text-white"
              >
                {acc.label}
              </button>
            ))}
          </div>
        </div>
      </div>
    </div>
  );
}