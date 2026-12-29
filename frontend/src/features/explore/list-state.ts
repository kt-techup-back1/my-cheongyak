import { errorMessage, isNotImplemented, statusOf } from '../../shared/api/errors';

export type ListState<T> =
  | { source: 'loading' | 'unimplemented' | 'restricted' }
  | { source: 'error'; message: string; error: unknown }
  | { source: 'backend'; notices: T };

/** 서버 목록의 상태입니다. 미구현(501)이나 장애를 예시 공고로 대신하지 않습니다. */
export function listState<T>(data: T | undefined, error: unknown): ListState<T> {
  if (data) return { source: 'backend', notices: data };
  if (!error) return { source: 'loading' };
  if (isNotImplemented(error)) return { source: 'unimplemented' };
  if (statusOf(error) === 403) return { source: 'restricted' };
  return { source: 'error', message: errorMessage(error), error };
}
