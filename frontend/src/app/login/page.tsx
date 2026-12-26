'use client';

import { FormEvent, useEffect, useState } from 'react';
import { useAuth } from '@/lib/auth/AuthContext';
import { isProblemDetailError } from '@/lib/api/types';
import { BrandMark } from '@/components/layouts/BrandMark';
import { TextField } from '@/components/ui/Field';

const DEMO_PASSWORD = 'Password@123';
const DEMO_ACCOUNTS = [
  { username: 'matcher', does: 'Nhập chứng từ, đối chiếu' },
  { username: 'approver', does: 'Duyệt đối chiếu' },
  { username: 'poster', does: 'Ghi sổ' },
  { username: 'auditor', does: 'Xem nhật ký, báo cáo thuế' },
  { username: 'admin', does: 'Quản lý danh mục' },
];

export default function LoginPage() {
  const { login } = useAuth();
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'Đăng nhập | Đối chiếu ba chiều';
  }, []);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setErrorMessage(null);
    setSubmitting(true);
    try {
      await login({ username: username.trim(), password });
    } catch (err) {
      if (isProblemDetailError(err) && err.status === 401) {
        setErrorMessage('Tên đăng nhập hoặc mật khẩu không đúng.');
      } else if (isProblemDetailError(err) && err.status !== 0) {
        setErrorMessage(err.detail);
      } else {
        setErrorMessage('Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <main className="mx-auto grid min-h-screen max-w-5xl content-center gap-x-20 gap-y-10 px-5 py-10 md:grid-cols-[minmax(0,1fr)_22rem]">
      <section className="self-center">
        <BrandMark size={64} />
        <h1 className="mt-6 text-4xl">Đối chiếu ba chiều</h1>
        <p className="mt-3 max-w-[44ch] text-lg text-ink-soft">
          So đơn đặt hàng, phiếu nhập kho và hóa đơn trước khi ghi sổ, để chỉ trả tiền cho hàng đã đặt và đã nhận.
        </p>

        <details className="mt-8 max-w-md">
          <summary className="font-semibold text-pen">Tài khoản dùng thử</summary>
          <p className="mt-2 text-ink-soft">Chọn một tài khoản để điền sẵn. Chỉ có trên hệ thống trình diễn.</p>
          <ul className="mt-2 border-t border-rule">
            {DEMO_ACCOUNTS.map((account) => (
              <li key={account.username} className="border-b border-rule">
                <button
                  type="button"
                  className="flex w-full items-baseline gap-4 px-1 py-2 text-left hover:bg-pen-wash"
                  onClick={() => {
                    setUsername(account.username);
                    setPassword(DEMO_PASSWORD);
                    setErrorMessage(null);
                  }}
                >
                  <span className="w-24 flex-none font-semibold text-pen">{account.username}</span>
                  <span>{account.does}</span>
                </button>
              </li>
            ))}
          </ul>
        </details>
      </section>

      <form onSubmit={handleSubmit} className="self-center border-t-4 border-ink pt-6">
        <h2 className="mb-5">Đăng nhập</h2>
        {errorMessage && (
          <p role="alert" className="note note-bad mb-5 font-semibold text-bad">
            {errorMessage}
          </p>
        )}
        <div className="space-y-4">
          <TextField
            label="Tên đăng nhập"
            required
            autoComplete="username"
            autoCapitalize="none"
            value={username}
            onChange={(e) => setUsername(e.target.value)}
          />
          <TextField
            label="Mật khẩu"
            type="password"
            required
            autoComplete="current-password"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
          <button type="submit" disabled={submitting} className="btn btn-primary w-full">
            {submitting ? 'Đang đăng nhập…' : 'Đăng nhập'}
          </button>
        </div>
      </form>
    </main>
  );
}
