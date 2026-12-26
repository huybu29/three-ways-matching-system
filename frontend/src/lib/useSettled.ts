import { useEffect, useState } from 'react';

/** Trả giá trị sau khi người dùng ngừng gõ một nhịp, để không hỏi máy chủ theo từng phím. */
export function useSettled(value: string): string {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = window.setTimeout(() => setSettled(value), 350);
    return () => window.clearTimeout(timer);
  }, [value]);
  return settled;
}
