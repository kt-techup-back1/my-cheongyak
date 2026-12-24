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
  // 응답을 받지 못하면 fetch가 TypeError로 실패합니다.
  if (error instanceof TypeError) {
    return '서버에 연결하지 못했습니다. 인터넷 연결을 확인하고 다시 시도해 주세요.';
  }
  if (!(error instanceof ApiError)) return undefined;
  if (error.status === 429) {
    return error.retryAfterSeconds
      ? `요청이 많습니다. ${error.retryAfterSeconds}초 뒤 다시 시도해 주세요.`
      : '요청이 많습니다. 잠시 뒤 다시 시도해 주세요.';
  }
  if (isNotImplemented(error)) return '아직 구현되지 않은 기능입니다.';
  // 닫힌 경로의 403입니다. 접속 주소가 다른 403(REQUEST_ORIGIN_REJECTED)은 화면별 안내를 그대로 씁니다.
  if (error.status === 403 && (error.code === 'ACCESS_DENIED' || error.code === 'FORBIDDEN')) {
    return '이 환경에서는 사용할 수 없는 기능입니다.';
  }
  return undefined;
}

/** 화면별 안내가 없는 오류까지 우리말로 바꿉니다. 화면은 뜻이 다른 상태만 messages로 넘깁니다. */
export function errorMessage(
  error: unknown,
  messages: Partial<Record<number, string>> = {},
  fallback?: string,
): string {
  const status = statusOf(error);
  const specific = status === undefined ? undefined : messages[status];
  if (specific) return specific;
  const common = commonErrorMessage(error);
  // 연결이 끊긴 때는 무엇이 실패했는지도 함께 알립니다.
  if (common) return status === undefined && fallback ? `${fallback} ${common}` : common;
  switch (status) {
    case 400:
      return '입력값을 확인해 주세요.';
    case 401:
      return '로그인이 끝났습니다. 다시 로그인해 주세요.';
    case 403:
      return '서버가 현재 주소의 요청을 허용하지 않습니다.';
    default:
      return fallback ?? '요청을 완료하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
  }
}
