import {
  endSession,
  getAccessToken,
  getSessionId,
  getSessionStatus,
  renewSession,
  startSession,
} from '../auth/session';
import {
  endpoints,
  type BodyOf,
  type EndpointKey,
  type QueryOf,
  type ResponseOf,
} from './endpoints';
import { ApiError, parseRetryAfter } from './errors';
import type { AccessToken } from './types';

const BASE = '/api/v1';

export interface RequestTrace {
  path: string;
  state: '요청 중' | '성공' | '실패' | '취소';
  status?: number;
  ms?: number;
  data?: unknown;
}

type Observer = (key: EndpointKey, trace: RequestTrace) => void;
let observer: Observer | undefined;
const latestRequest = new Map<EndpointKey, symbol>();

/** API 검증 패널이 요청 기록을 받습니다. 같은 API를 겹쳐 부르면 마지막 요청만 알립니다. */
export function observeRequests(next: Observer | undefined) {
  observer = next;
}

export interface RequestOptions<K extends EndpointKey> {
  params?: {
    announcementId?: string;
    supplyId?: string;
    complexId?: string;
    facilityId?: string;
  };
  query?: QueryOf<K>;
  body?: BodyOf<K>;
  /** 같은 요청을 다시 보낼 때 같은 키를 쓰면 서버가 한 번만 처리합니다. */
  idempotencyKey?: string;
  signal?: AbortSignal;
}

function buildPath(
  template: string,
  params: Record<string, string | undefined> = {},
  query?: object,
) {
  const path = template.replace(/\{(\w+)\}/g, (_, name: string) => {
    const value = params[name];
    if (!value || !/^\d+$/.test(value)) throw new Error('주소에 넣을 번호를 확인해 주세요.');
    return value;
  });
  const search = new URLSearchParams();
  for (const [name, value] of Object.entries(query ?? {})) {
    if (value !== undefined && value !== null) search.append(name, String(value));
  }
  return `${BASE}${path}${search.size ? `?${search}` : ''}`;
}

interface RawRequest {
  method: string;
  path: string;
  body?: unknown;
  idempotencyKey?: string;
  signal?: AbortSignal;
}

function send({ method, path, body, idempotencyKey, signal }: RawRequest, token: string | null) {
  const headers = new Headers();
  if (body !== undefined) headers.set('Content-Type', 'application/json');
  if (idempotencyKey) headers.set('Idempotency-Key', idempotencyKey);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  return fetch(path, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    credentials: 'same-origin',
    cache: 'no-store',
    signal,
  });
}

async function readJson(response: Response): Promise<unknown> {
  const text = response.status === 204 ? '' : await response.text();
  if (!text) return undefined;
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}

function toError(response: Response, data: unknown, endpoint?: EndpointKey) {
  const code = (data as { code?: unknown } | null | undefined)?.code;
  return new ApiError(
    response.status,
    typeof code === 'string' ? code : undefined,
    parseRetryAfter(response.headers.get('Retry-After')),
    endpoint,
  );
}

/** Access 토큰의 회원(sub)입니다. 검증은 서버가 하며, 화면은 재발급 전후가 같은 회원인지 비교할 때만 읽습니다. */
function memberOf(token: string): unknown {
  try {
    const payload = token.split('.')[1] ?? '';
    const claims: unknown = JSON.parse(atob(payload.replace(/-/g, '+').replace(/_/g, '/')));
    return (claims as { sub?: unknown } | null)?.sub;
  } catch {
    return undefined;
  }
}

let renewal: { session: number; token: Promise<string | null> } | undefined;

/**
 * Refresh 쿠키로 토큰을 다시 받습니다. 같은 로그인에서 동시에 만료된 요청은 재발급 하나를 함께 기다립니다.
 * 기다리는 사이 로그인·로그아웃으로 세션이 바뀌거나 다른 회원의 토큰을 받으면 null을 돌려줍니다.
 */
function renewToken(session: number): Promise<string | null> {
  if (renewal?.session !== session) {
    const current = { session, token: reissue(session) };
    renewal = current;
    const clear = () => {
      if (renewal === current) renewal = undefined;
    };
    current.token.then(clear, clear);
  }
  return renewal.token;
}

/**
 * 다른 탭이 먼저 재발급했다면 첫 401 뒤에 바뀐 쿠키로 한 번만 더 시도합니다(OpenAPI reissue).
 * 401이 아닌 실패는 세션이 끝났다는 뜻이 아니므로 로그아웃하지 않고 오류로 알립니다.
 */
async function reissue(session: number): Promise<string | null> {
  const request: RawRequest = { method: 'POST', path: `${BASE}/auth/reissue` };
  let response = await send(request, null);
  if (response.status === 401) response = await send(request, null);
  if (getSessionId() !== session) return null;
  if (response.status === 401) {
    endSession();
    return null;
  }
  const data = await readJson(response);
  if (!response.ok) throw toError(response, data);
  if (getSessionId() !== session) return null;
  const accessToken = (data as Partial<AccessToken> | null | undefined)?.accessToken;
  if (typeof accessToken !== 'string' || !accessToken) {
    throw new Error('토큰 재발급 응답 형식이 다릅니다.');
  }
  // 다른 탭에서 계정이 바뀌면 쿠키도 바뀝니다. 이전 회원의 요청을 다시 보내지 않도록 새 세션으로 시작합니다.
  const previous = getAccessToken();
  if (previous && memberOf(previous) !== memberOf(accessToken)) {
    startSession(accessToken);
    return null;
  }
  renewSession(accessToken);
  return accessToken;
}

/** 새로고침으로 사라진 로그인을 되살립니다. 세션이 끝났으면 null입니다. */
export const restoreSession = () => renewToken(getSessionId());

async function sendWithSession(raw: RawRequest, auth: 'none' | 'optional' | 'required') {
  if (auth === 'none') return send(raw, null);
  const session = getSessionId();
  let token = getAccessToken();
  let renewed = false;
  // 로그인을 되살리는 중에는 회원 요청이 비회원으로 나가지 않도록 기다립니다.
  if (!token && (auth === 'required' || getSessionStatus() === 'restoring')) {
    token = await renewToken(session);
    raw.signal?.throwIfAborted();
    renewed = true;
  }
  const response = await send(raw, token);
  // 그사이 다른 계정으로 로그인했다면 이전 사용자의 요청을 새 토큰으로 다시 보내지 않습니다.
  if (response.status !== 401 || !token || renewed || getSessionId() !== session) return response;
  // 기다리는 사이 다른 요청이 이미 새 토큰을 받았다면 재발급하지 않고 그 토큰을 씁니다.
  const current = getAccessToken();
  const next = current && current !== token ? current : await renewToken(session);
  raw.signal?.throwIfAborted();
  return next ? send(raw, next) : response;
}

/** 모든 화면은 이 함수로만 서버를 호출합니다. 실패를 다른 데이터로 바꾸지 않고 그대로 던집니다. */
export async function request<K extends EndpointKey>(
  key: K,
  { params, query, body, idempotencyKey, signal }: RequestOptions<K> = {},
): Promise<ResponseOf<K>> {
  const endpoint = endpoints[key];
  const path = buildPath(endpoint.path, params, query as object | undefined);
  const started = performance.now();
  const id = Symbol(key);
  latestRequest.set(key, id);
  const report = (trace: Omit<RequestTrace, 'path'>) => {
    if (latestRequest.get(key) === id) observer?.(key, { path, ...trace });
  };
  report({ state: '요청 중' });

  let status: number | undefined;
  let data: unknown;
  const settle = (state: RequestTrace['state']) =>
    report({
      state,
      status,
      ms: performance.now() - started,
      data: endpoint.private ? undefined : data,
    });
  try {
    const response = await sendWithSession(
      { method: endpoint.method, path, body, idempotencyKey, signal },
      endpoint.auth,
    );
    status = response.status;
    data = await readJson(response);
    if (!response.ok) throw toError(response, data, key);
    settle('성공');
    return data as ResponseOf<K>;
  } catch (error) {
    settle(signal?.aborted ? '취소' : '실패');
    throw error;
  }
}
