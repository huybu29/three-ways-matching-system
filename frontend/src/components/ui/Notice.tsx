'use client';

import { createContext, ReactNode, useCallback, useContext, useMemo, useState } from 'react';
import { usePathname } from 'next/navigation';
import { Check, TriangleAlert, X } from 'lucide-react';

type NoticeTone = 'ok' | 'warn';

interface NoticeContextValue {
  /** Báo việc vừa làm xong. Lời báo ở lại đến khi có việc khác hoặc người dùng chuyển trang. */
  notify: (message: string, tone?: NoticeTone) => void;
}

const NoticeContext = createContext<NoticeContextValue>({ notify: () => {} });

export function useNotice(): NoticeContextValue {
  return useContext(NoticeContext);
}

export function NoticeProvider({ children }: { children: ReactNode }) {
  const pathname = usePathname();
  const [notice, setNotice] = useState<{ text: string; tone: NoticeTone; path: string } | null>(null);

  const notify = useCallback(
    (text: string, tone: NoticeTone = 'ok') => setNotice({ text, tone, path: pathname }),
    [pathname]
  );
  const value = useMemo(() => ({ notify }), [notify]);
  const visible = notice && notice.path === pathname ? notice : null;

  return (
    <NoticeContext.Provider value={value}>
      <div role="status" aria-live="polite" className="no-print sticky top-0 z-20">
        {visible && (
          <div
            className={`note mb-5 flex items-center justify-between gap-4 font-semibold ${
              visible.tone === 'ok' ? 'note-ok text-ok' : 'note-warn text-warn'
            }`}
          >
            <span className="flex items-center gap-2.5">
              {visible.tone === 'ok' ? <Check size={20} aria-hidden /> : <TriangleAlert size={20} aria-hidden />}
              {visible.text}
            </span>
            <button type="button" className="p-1" onClick={() => setNotice(null)} aria-label="Ẩn thông báo">
              <X size={18} aria-hidden />
            </button>
          </div>
        )}
      </div>
      {children}
    </NoticeContext.Provider>
  );
}
