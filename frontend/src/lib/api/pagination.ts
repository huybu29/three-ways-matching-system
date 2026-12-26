import { CursorResponse } from './types';

const PAGE_SIZE = 100;
const MAX_PAGES = 50;

/** Đọc hết các trang của một danh sách phân trang theo con trỏ. */
export async function fetchAllPages<T>(
  fetchPage: (page: { limit: number; cursor?: string }) => Promise<CursorResponse<T>>
): Promise<T[]> {
  const all: T[] = [];
  let cursor: string | undefined;

  for (let page = 0; page < MAX_PAGES; page += 1) {
    const res = await fetchPage({ limit: PAGE_SIZE, cursor });
    all.push(...res.items);
    if (!res.next_cursor) break;
    cursor = res.next_cursor;
  }
  return all;
}
