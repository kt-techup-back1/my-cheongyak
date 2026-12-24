import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { endSession, getAccessToken, getSessionId, startSession } from '../auth/session';
import { observeRequests, request, type RequestTrace } from './client';
import { ApiError, commonErrorMessage } from './errors';

type Call = [method: string, path: string, token: string | null];
let calls: Call[];
let traces: RequestTrace[];

/** 요청마다 순서대로 응답을 돌려줍니다. 준비하지 않은 요청은 실패시킵니다. */
function respond(...responses: Response[]) {
  vi.stubGlobal(
    'fetch',
    vi.fn((path: string, options: RequestInit) => {
      const headers = new Headers(options.headers);
      calls.push([options.method ?? '', path, headers.get('Authorization')]);
      const response = responses.shift();
      return response ? Promise.resolve(response) : Promise.reject(new Error('준비하지 않은 요청'));
    }),
  );
}
const fail = (status: number, code = 'ERROR', headers?: HeadersInit) =>
  Response.json({ code }, { status, headers });
const eligibility = () =>
  request('eligibility', { params: { announcementId: '1024', supplyId: '2050' } });
const ELIGIBILITY = '/api/v1/announcements/1024/supplies/2050/eligibility';
const REISSUE = '/api/v1/auth/reissue';

beforeEach(() => {
  calls = [];
  traces = [];
  endSession();
  observeRequests((_, trace) => traces.push(trace));
});
afterEach(() => {
  observeRequests(undefined);
  vi.unstubAllGlobals();
});

describe('요청과 검증 기록', () => {
  it('초안 요청과 응답의 개인정보를 검증 기록에 넣지 않는다', async () => {
    respond(
      Response.json({ answers: { birthDate: '1999-04-20' }, expiresAt: 'x' }, { status: 201 }),
    );
    const draft = await request('save', { body: { birthDate: '1999-04-20' } });
    expect(draft.answers.birthDate).toBe('1999-04-20');
    expect(traces.at(-1)).toMatchObject({ state: '성공', status: 201 });
    expect(JSON.stringify(traces)).not.toContain('1999-04-20');
  });

  it('API 오류를 다른 데이터로 바꾸지 않는다', async () => {
    respond(fail(404, 'RESOURCE_NOT_FOUND'));
    await expect(request('detail', { params: { announcementId: '9999' } })).rejects.toMatchObject({
      status: 404,
      code: 'RESOURCE_NOT_FOUND',
    });
    expect(traces.at(-1)).toMatchObject({ state: '실패', data: { code: 'RESOURCE_NOT_FOUND' } });
  });

  it('숫자가 아닌 번호로는 요청하지 않는다', async () => {
    respond();
    await expect(
      request('detail', { params: { announcementId: '../guest/draft' } }),
    ).rejects.toThrow('번호');
    await expect(
      request('eligibility', { params: { announcementId: '1024', supplyId: '../draft' } }),
    ).rejects.toThrow('번호');
    expect(calls).toEqual([]);
  });

  it('목록·분석·수정·삭제를 계약의 메서드와 주소로 보낸다', async () => {
    respond(
      Response.json({ items: [], page: 0, size: 20, totalElements: 0 }),
      Response.json({ priorityGroup: 'LOCAL' }),
      Response.json({ answers: {}, expiresAt: 'x' }),
      new Response(null, { status: 204 }),
    );
    await request('list', { query: { region: 'SEOUL', page: 0, size: 20 } });
    await request('eligibility', {
      params: { announcementId: '1024', supplyId: '2050' },
      query: { housingModelId: '3101' },
    });
    await request('replace', { body: {} });
    expect(await request('remove')).toBeUndefined();
    expect(calls.map(([method, path]) => `${method} ${path}`)).toEqual([
      'GET /api/v1/announcements?region=SEOUL&page=0&size=20',
      `POST ${ELIGIBILITY}?housingModelId=3101`,
      'PUT /api/v1/guest/draft',
      'DELETE /api/v1/guest/draft',
    ]);
    expect(traces.at(-1)).toMatchObject({ state: '성공', status: 204 });
    expect(JSON.stringify(traces)).not.toContain('LOCAL');
  });

  it('계약에 없는 요청은 타입 검사에서 막는다', () => {
    const invalid = () => {
      // @ts-expect-error 계약에 없는 API
      void request('unknown');
      // @ts-expect-error 계약에 없는 지역
      void request('list', { query: { region: 'BUSAN' } });
      // @ts-expect-error 계약에 없는 답변 형식
      void request('save', { body: { birthDate: 19990420 } });
    };
    expect(invalid).toBeTypeOf('function');
  });
});

describe('공통 오류', () => {
  it('429는 Retry-After 초를 안내한다', async () => {
    respond(fail(429, 'RATE_LIMITED', { 'Retry-After': '17' }));
    const error: unknown = await request('draft').catch((cause: unknown) => cause);
    expect(error).toBeInstanceOf(ApiError);
    expect(commonErrorMessage(error)).toBe('요청이 많습니다. 17초 뒤 다시 시도해 주세요.');
    expect(calls).toHaveLength(1);
  });

  it('Retry-After가 없거나 초가 아니면 시간을 지어내지 않는다', () => {
    expect(commonErrorMessage(new ApiError(429))).toBe(
      '요청이 많습니다. 잠시 뒤 다시 시도해 주세요.',
    );
  });

  it('501은 미구현으로 안내하고, 뜻이 화면마다 다른 오류는 맡긴다', () => {
    expect(commonErrorMessage(new ApiError(501, 'NOT_IMPLEMENTED'))).toContain('구현되지 않은');
    expect(commonErrorMessage(new ApiError(404))).toBeUndefined();
  });

  it('JSON이 아닌 오류 응답도 상태 코드를 유지한다', async () => {
    respond(new Response('<html>', { status: 502 }));
    await expect(request('draft')).rejects.toMatchObject({ status: 502, code: undefined });
  });
});

describe('회원 토큰과 재발급', () => {
  const token = (accessToken: string) => Response.json({ accessToken });

  it('비로그인이면 토큰 없이 보내고 재발급하지 않는다', async () => {
    respond(fail(401));
    await expect(eligibility()).rejects.toMatchObject({ status: 401 });
    expect(calls).toEqual([['POST', ELIGIBILITY, null]]);
  });

  it('비회원 API에는 로그인했어도 토큰을 붙이지 않는다', async () => {
    startSession('old');
    respond(Response.json({}));
    await request('draft');
    expect(calls).toEqual([['GET', '/api/v1/guest/draft', null]]);
  });

  it('만료되면 한 번 재발급하고 원래 요청을 다시 보낸다', async () => {
    startSession('old');
    respond(fail(401), token('new'), Response.json({ checks: [] }));
    await eligibility();
    expect(calls).toEqual([
      ['POST', ELIGIBILITY, 'Bearer old'],
      ['POST', REISSUE, null],
      ['POST', ELIGIBILITY, 'Bearer new'],
    ]);
    expect(getAccessToken()).toBe('new');
  });

  it('새 토큰도 거절되면 다시 재발급하지 않고 오류를 알린다', async () => {
    startSession('old');
    respond(fail(401), token('new'), fail(401));
    await expect(eligibility()).rejects.toMatchObject({ status: 401 });
    expect(calls).toHaveLength(3);
  });

  it('동시에 만료된 요청은 재발급을 한 번만 한다', async () => {
    startSession('old');
    respond(fail(401), fail(401), token('new'), Response.json({}), Response.json({}));
    await Promise.all([eligibility(), eligibility()]);
    expect(calls.filter(([, path]) => path === REISSUE)).toHaveLength(1);
  });

  it('재발급이 두 번 거절되면 로그아웃한다', async () => {
    startSession('old');
    respond(fail(401), fail(401), fail(401));
    await expect(eligibility()).rejects.toMatchObject({ status: 401 });
    expect(calls.filter(([, path]) => path === REISSUE)).toHaveLength(2);
    expect(getAccessToken()).toBeNull();
  });

  it('재발급이 장애로 실패하면 로그아웃하지 않는다', async () => {
    startSession('old');
    respond(fail(401), fail(503));
    await expect(eligibility()).rejects.toMatchObject({ status: 503 });
    expect(getAccessToken()).toBe('old');
  });

  it('재발급을 기다리는 사이 로그아웃하면 새 토큰을 저장하지 않는다', async () => {
    startSession('old');
    let finish: (response: Response) => void = () => {};
    const reissue = new Promise<Response>((resolve) => {
      finish = resolve;
    });
    vi.stubGlobal(
      'fetch',
      vi.fn((path: string) => (path === REISSUE ? reissue : Promise.resolve(fail(401)))),
    );
    const pending = eligibility();
    await vi.waitFor(() => expect(fetch).toHaveBeenCalledTimes(2));
    endSession();
    finish(token('late'));
    await expect(pending).rejects.toMatchObject({ status: 401 });
    expect(getAccessToken()).toBeNull();
  });

  it('기다리는 사이 다른 계정으로 로그인하면 이전 요청을 새 토큰으로 보내지 않는다', async () => {
    startSession('first');
    const answers: ((response: Response) => void)[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn((path: string, options: RequestInit) => {
        calls.push([options.method ?? '', path, new Headers(options.headers).get('Authorization')]);
        return new Promise<Response>((resolve) => answers.push(resolve));
      }),
    );
    // 첫 응답을 기다리는 사이에 바뀐 경우
    const beforeRenewal = eligibility();
    startSession('second');
    answers[0]?.(fail(401));
    await expect(beforeRenewal).rejects.toMatchObject({ status: 401 });
    expect(calls).toEqual([['POST', ELIGIBILITY, 'Bearer first']]);

    // 재발급을 기다리는 사이에 바뀐 경우. 새 사용자의 요청은 이전 재발급을 함께 기다리지 않습니다.
    const duringRenewal = eligibility();
    answers[1]?.(fail(401));
    await vi.waitFor(() => expect(calls).toHaveLength(3));
    startSession('third');
    const next = eligibility();
    answers[3]?.(fail(401));
    await vi.waitFor(() => expect(calls).toHaveLength(5));
    answers[2]?.(token('late'));
    await expect(duringRenewal).rejects.toMatchObject({ status: 401 });
    expect(getAccessToken()).toBe('third');
    answers[4]?.(token('third-renewed'));
    await vi.waitFor(() => expect(calls).toHaveLength(6));
    answers[5]?.(Response.json({}));
    await next;
    expect(calls.slice(1)).toEqual([
      ['POST', ELIGIBILITY, 'Bearer second'],
      ['POST', REISSUE, null],
      ['POST', ELIGIBILITY, 'Bearer third'],
      ['POST', REISSUE, null],
      ['POST', ELIGIBILITY, 'Bearer third-renewed'],
    ]);
  });

  it('재발급을 기다리는 사이 화면을 떠나면 원래 요청을 다시 보내지 않는다', async () => {
    startSession('old');
    const controller = new AbortController();
    vi.stubGlobal(
      'fetch',
      vi.fn((path: string) => {
        if (path !== REISSUE) return Promise.resolve(fail(401));
        controller.abort();
        return Promise.resolve(token('new'));
      }),
    );
    const pending = request('eligibility', {
      params: { announcementId: '1024', supplyId: '2050' },
      signal: controller.signal,
    });
    await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(getAccessToken()).toBe('new');
  });

  it('재발급 응답에 토큰이 없으면 저장하지 않고 오류를 알린다', async () => {
    startSession('old');
    respond(fail(401), Response.json({}));
    await expect(eligibility()).rejects.toThrow('재발급 응답 형식');
    expect(getAccessToken()).toBe('old');
  });

  it('토큰을 브라우저 저장소와 검증 기록에 남기지 않는다', async () => {
    startSession('secret-token');
    respond(Response.json({}));
    await eligibility();
    expect(JSON.stringify({ ...localStorage, ...sessionStorage })).not.toContain('secret-token');
    expect(document.cookie).not.toContain('secret-token');
    expect(JSON.stringify(traces)).not.toContain('secret-token');
  });
});

describe('새로고침 뒤 로그인 복원', () => {
  /** 새로고침처럼 모듈을 새로 불러옵니다. */
  async function reload() {
    vi.resetModules();
    return {
      session: await import('../auth/session'),
      client: await import('./client'),
    };
  }
  afterEach(() => localStorage.clear());

  it('로그인한 적이 없으면 복원하지 않고, 있으면 토큰 없이 복원 대기 상태로 시작한다', async () => {
    expect((await reload()).session.getSessionStatus()).toBe('signedOut');
    startSession('secret-token');
    expect(JSON.stringify({ ...localStorage })).not.toContain('secret-token');
    expect((await reload()).session.getSessionStatus()).toBe('restoring');
    endSession();
    expect((await reload()).session.getSessionStatus()).toBe('signedOut');
  });

  it('복원하는 동안 보낸 선택 인증 요청은 회원으로 보낸다', async () => {
    startSession('old');
    const { client, session } = await reload();
    respond(Response.json({ accessToken: 'restored' }), Response.json({ checks: [] }));
    await client.request('eligibility', { params: { announcementId: '1024', supplyId: '2050' } });
    expect(calls).toEqual([
      ['POST', REISSUE, null],
      ['POST', ELIGIBILITY, 'Bearer restored'],
    ]);
    expect(session.getSessionStatus()).toBe('signedIn');
  });

  it('세션이 끝났으면 비회원으로 돌아간다', async () => {
    startSession('old');
    const { client, session } = await reload();
    respond(fail(401), fail(401));
    await expect(client.restoreSession()).resolves.toBeNull();
    expect(session.getSessionStatus()).toBe('signedOut');
    expect(localStorage).toHaveLength(0);
  });

  it('서버 장애로 복원하지 못하면 로그인 기록을 남겨 다음에 다시 시도한다', async () => {
    startSession('old');
    const { client, session } = await reload();
    respond(fail(503));
    await expect(client.restoreSession()).rejects.toMatchObject({ status: 503 });
    session.pauseRestore();
    expect(session.getSessionStatus()).toBe('signedOut');
    expect((await reload()).session.getSessionStatus()).toBe('restoring');
  });
});

describe('다른 탭에서 계정이 바뀐 뒤의 재발급', () => {
  const token = (sub: string, issued = 1) => `header.${btoa(JSON.stringify({ sub, issued }))}.sig`;
  const reissued = (accessToken: string) => Response.json({ accessToken });
  const bookmark = () =>
    request('saveInterest', {
      params: { announcementId: '1024' },
      body: { status: 'INTERESTED', bookmarked: true },
    });
  const INTEREST = '/api/v1/interests/1024';

  it('재발급한 토큰의 회원이 다르면 원래 요청을 다시 보내지 않고 새 세션으로 시작한다', async () => {
    startSession(token('1'));
    const before = getSessionId();
    respond(fail(401), fail(401), reissued(token('2')));
    await expect(Promise.all([bookmark(), bookmark()])).rejects.toMatchObject({ status: 401 });
    expect(calls.filter(([method]) => method === 'PUT').map(([, , sent]) => sent)).toEqual([
      `Bearer ${token('1')}`,
      `Bearer ${token('1')}`,
    ]);
    expect(getSessionId()).not.toBe(before);
    expect(getAccessToken()).toBe(token('2'));
  });

  it('같은 회원의 새 토큰이면 원래 요청을 한 번 다시 보낸다', async () => {
    startSession(token('1'));
    const before = getSessionId();
    respond(fail(401), reissued(token('1', 2)), Response.json({ bookmarked: true }));
    await bookmark();
    expect(calls).toEqual([
      ['PUT', INTEREST, `Bearer ${token('1')}`],
      ['POST', REISSUE, null],
      ['PUT', INTEREST, `Bearer ${token('1', 2)}`],
    ]);
    expect(getSessionId()).toBe(before);
  });
});

it('닫힌 메일과 자격 분석 요청은 각각 서버가 보내는 거절 코드로 구분한다', async () => {
  respond(fail(403, 'ACCESS_DENIED'), fail(403, 'FORBIDDEN'), fail(403, 'ACCESS_DENIED'));
  const closed = '이 환경에서는 사용할 수 없는 기능입니다.';
  expect(
    await request('requestPasswordReset', { body: { email: 'member@example.com' } }).catch(
      commonErrorMessage,
    ),
  ).toBe(closed);
  expect(await eligibility().catch(commonErrorMessage)).toBe(closed);
  expect(
    await request('detail', { params: { announcementId: '1024' } }).catch(commonErrorMessage),
  ).toBe('이 요청을 처리할 권한이 없습니다.');
});
