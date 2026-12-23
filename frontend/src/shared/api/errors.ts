export class ApiError extends Error {
  override readonly name = 'ApiError';
  readonly status: number;
  readonly code: string | undefined;
  readonly retryAfterSeconds: number | undefined;

  constructor(status: number, code?: string, retryAfterSeconds?: number) {
    super('서버가 요청을 처리하지 못했습니다.');
    this.status = status;
    this.code = code;
    this.retryAfterSeconds = retryAfterSeconds;
  }
}

/** Retry-After는 계약에서 초 단위 정수입니다. 그 밖의 형식은 안내에 쓰지 않습니다. */
export function parseRetryAfter(value: string | null): number | undefined {
  return value && /^\d+$/.test(value) ? Number(value) : undefined;
}

export const isNotImplemented = (error: unknown) =>
  error instanceof ApiError && error.status === 501 && error.code === 'NOT_IMPLEMENTED';

export const isMissingDraft = (error: unknown) =>
  error instanceof ApiError && error.status === 404 && error.code === 'GUEST_DRAFT_NOT_FOUND';

export const statusOf = (error: unknown) => (error instanceof ApiError ? error.status : undefined);

/** 어느 화면에서나 뜻이 같은 오류의 안내입니다. 화면별로 뜻이 다른 상태는 undefined를 돌려줍니다. */
export function commonErrorMessage(error: unknown): string | undefined {
  if (!(error instanceof ApiError)) return undefined;
  if (error.status === 429) {
    return error.retryAfterSeconds
      ? `요청이 많습니다. ${error.retryAfterSeconds}초 뒤 다시 시도해 주세요.`
      : '요청이 많습니다. 잠시 뒤 다시 시도해 주세요.';
  }
  if (isNotImplemented(error)) return '아직 구현되지 않은 기능입니다.';
  return undefined;
}
