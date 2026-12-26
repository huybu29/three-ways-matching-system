import { isProblemDetailError, ProblemDetailError } from './api/types';

/** Đưa mọi lỗi về một dạng để hiện bằng ApiErrorAlert. */
export function asProblem(error: unknown): ProblemDetailError | null {
  if (!error) return null;
  if (isProblemDetailError(error)) return error;
  return {
    status: 0,
    code: 'UNKNOWN',
    title: 'Có lỗi xảy ra',
    detail: error instanceof Error ? error.message : '',
  };
}
