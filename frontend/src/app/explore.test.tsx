import { act, screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { endMemberSession, openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import { matchItem, matchPage } from '../mocks/recommendations';
import type { DiscoveryPage, DiscoveryQuery } from '../shared/api/types';

const requests: string[] = [];
const queries: DiscoveryQuery[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', async ({ request }) => {
  const path = new URL(request.url).pathname.replace('/api/v1', '');
  requests.push(`${request.method} ${path}`);
  if (path === '/recommendations') queries.push((await request.clone().json()) as DiscoveryQuery);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  await fetch('/api/v1/guest/draft', { method: 'DELETE' });
  requests.length = queries.length = 0;
});
afterEach(() => {
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const API = '/api/v1/recommendations';
const sent = (request: string) => requests.filter((item) => item === request).length;
const reply = (page: (query: DiscoveryQuery) => DiscoveryPage) =>
  server.use(
    http.post(API, async ({ request }) =>
      HttpResponse.json(page((await request.json()) as DiscoveryQuery)),
    ),
  );
const fail = (status: number, code: string, headers?: Record<string, string>) =>
  server.use(http.post(API, () => HttpResponse.json({ code }, { status, headers })));
async function openAsGuest() {
  await fetch('/api/v1/guest/draft', { method: 'POST', body: '{"birthDate":"1990-01-01"}' });
  requests.length = 0;
  return openScreen('/explore');
}
async function openAsMember() {
  await fetch('/api/v1/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email: 'member@example.com', password: 'mock-password' }),
  });
  signInScreen();
  requests.length = 0;
  return openScreen('/explore');
}
const row = (name: RegExp) => screen.findByRole('link', { name });

it('답변도 로그인도 없으면 공개 목록을 보여주고 추천을 부르거나 답변을 만들지 않는다', async () => {
  openScreen('/explore');
  expect(await row(/해링턴 플레이스 문래/)).toHaveAttribute('href', '/notice/1024');
  expect(screen.queryByRole('button', { name: '후보' })).toBeNull();
  expect(requests.filter((item) => !item.startsWith('GET'))).toEqual([]);
});

it('비회원 답변이 있으면 추천 한 번으로 분류하고 공고별 분석을 부르지 않는다', async () => {
  await openAsGuest();
  const item = await row(/해링턴 플레이스 문래/);
  expect(item).toHaveAttribute('href', '/analysis/1024/2050/3101');
  expect(within(item).getByText('추가 정보 필요')).toBeVisible();
  expect(item).toHaveTextContent('내 청약 정보에 답하지 않은 항목이 있습니다.');
  expect(item).not.toHaveTextContent('미충족');
  expect(queries).toEqual([{ scope: 'ALL', page: 0, size: 20 }]);
  expect(requests.filter((path) => /eligibility|announcements\/1024/.test(path))).toEqual([]);
});

it('회원은 임시 답변을 확인하지 않고 추천을 부른다', async () => {
  await openAsMember();
  await row(/해링턴 플레이스 문래/);
  expect(requests).toEqual(['POST /recommendations']);
});

it('상태별로 다르게 표시하고 추정·예상·마감을 함께 알린다', async () => {
  const [basis] = matchItem().candidateBases!;
  reply(() =>
    matchPage([
      matchItem({
        id: '1',
        title: '충족 공고',
        analysisState: 'ELIGIBLE',
        eligibilityStatus: 'MET',
        deferralCauses: [],
        confirmationItems: [],
        candidateBases: [{ ...basis!, assumedCurrentStateGroups: ['HOUSING'] }],
      }),
      matchItem({
        id: '2',
        title: '예상 공고',
        analysisState: 'NOTICE_RULE_CHECK_NEEDED',
        evaluationBasis: 'PROJECTED_FUTURE',
        deferralCauses: ['NOTICE_DATA_MISSING', 'FUTURE_REFERENCE_DATE'],
      }),
      matchItem({ id: '3', title: '미지원 공고', analysisState: 'UNSUPPORTED' }),
      matchItem({
        id: '4',
        title: '제외 공고',
        analysisState: 'INELIGIBLE',
        eligibilityStatus: 'NOT_MET',
        deferralCauses: [],
        candidateBases: [],
        noticeLifecycleStatus: 'CLOSED',
      }),
    ]),
  );
  await openAsGuest();
  const eligible = await row(/충족 공고/);
  expect(eligible).toHaveTextContent('자격 충족');
  expect(eligible).toHaveTextContent('현재 정보 기준');
  const projected = await row(/예상 공고/);
  expect(projected).toHaveTextContent('공고·규칙 확인 필요');
  expect(projected).toHaveTextContent('공고일 전 예상');
  expect(projected).toHaveTextContent('공고에서 확인하지 못한 정보가 있습니다.');
  expect(await row(/미지원 공고/)).toHaveTextContent('분석 미지원');
  const excluded = await row(/제외 공고/);
  expect(excluded).toHaveTextContent('자격 미충족');
  expect(excluded).toHaveTextContent('접수 마감');
});

it('확인할 항목을 같은 안내끼리 묶어 펼쳐 보여준다', async () => {
  const [ask] = matchItem().confirmationItems;
  reply(() =>
    matchPage([
      matchItem({
        confirmationItems: [
          ask!,
          { ...ask!, supplyId: '2051' },
          { ...ask!, action: 'OFFICIAL_NOTICE', message: '공고문의 공급 수량을 확인하세요.' },
        ],
      }),
    ]),
  );
  const { user } = await openAsGuest();
  await user.click(await screen.findByText('확인할 항목 2건'));
  expect(screen.getByText(/세대주 여부를 입력해 주세요/)).toBeVisible();
  expect(screen.getByText(/공고문의 공급 수량을 확인하세요/)).toBeVisible();
});

it('시설을 확인하지 못한 공고를 시설이 없다고 하지 않는다', async () => {
  reply(() =>
    matchPage([matchItem()], {
      walkingEvaluation: { evaluatedAnnouncementCount: 0, truncated: true },
    }),
  );
  await openAsMember();
  expect(await row(/해링턴/)).toHaveTextContent('생활시설 확인 전');
  expect(screen.getByText(/일부 공고만 도보 거리를 확인/)).toBeVisible();
  expect(document.querySelector('#results')).not.toHaveTextContent(/시설.*없/);
});

it('탭·필터·쪽 번호를 서버로 보내고, 조건이 바뀌면 첫 쪽부터 찾는다', async () => {
  reply(({ page = 0 }) => matchPage([matchItem()], { page, totalElements: 45 }));
  const { user } = await openAsGuest();
  await row(/해링턴/);
  await user.click(screen.getByRole('button', { name: '다음' }));
  await screen.findByText('2 / 3');
  await user.click(screen.getByRole('button', { name: '후보' }));
  await screen.findByText('1 / 3');
  await user.selectOptions(screen.getByLabelText('지역'), '경기');
  await user.selectOptions(screen.getByLabelText('공급 방식'), '신혼부부');
  await user.click(screen.getByRole('button', { name: '마감' }));
  await waitFor(() => expect(queries).toHaveLength(6));
  expect(queries.map(({ page }) => page)).toEqual([0, 1, 0, 0, 0, 0]);
  expect(queries[5]).toEqual({
    scope: 'CLOSED',
    region: 'GYEONGGI',
    supplyType: 'NEWLYWED',
    page: 0,
    size: 20,
  });
});

it('검색어는 입력을 멈춘 뒤 한 번만 보내고, Enter를 누르면 바로 보낸다', async () => {
  const { user } = await openAsGuest();
  await row(/해링턴/);
  const input = screen.getByRole('searchbox');
  await user.type(input, '문래동');
  expect(queries).toHaveLength(1);
  await waitFor(() => expect(queries).toHaveLength(2), { timeout: 2000 });
  expect(queries[1]).toMatchObject({ keyword: '문래동', page: 0 });
  await screen.findByText(/조건에 맞는 공고가 없습니다/);
  await user.clear(input);
  await user.type(input, '문래{Enter}');
  await row(/해링턴/);
  expect(queries.map(({ keyword }) => keyword)).toEqual([undefined, '문래동', '문래']);
  // 검색어를 고치던 중에 초기화해도 요청은 한 번입니다.
  await user.type(input, '가');
  await user.click(screen.getByRole('button', { name: '조건 초기화' }));
  await waitFor(() => expect(queries).toHaveLength(4));
  await new Promise((resolve) => setTimeout(resolve, 800));
  expect(queries).toHaveLength(4);
});

it('요청 제한이면 기다릴 시간을 알리고, 그동안 다시 조회를 막으며 스스로 재시도하지 않는다', async () => {
  fail(429, 'RATE_LIMITED', { 'Retry-After': '1' });
  const { user } = await openAsGuest();
  await screen.findByText(/1초 뒤 다시 시도해 주세요/);
  const retry = screen.getByRole('button', { name: '목록 다시 조회' });
  expect(retry).toBeDisabled();
  await waitFor(() => expect(retry).toBeEnabled(), { timeout: 2000 });
  expect(sent('POST /recommendations')).toBe(1);
  server.resetHandlers();
  await user.click(retry);
  await row(/해링턴/);
  expect(sent('GET /announcements')).toBeLessThanOrEqual(1);
});

it.each([
  [401, 'AUTHENTICATION_REQUIRED', /저장한 답변이 없거나 만료/],
  [404, 'GUEST_DRAFT_NOT_FOUND', /저장한 답변이 없거나 만료/],
  [403, 'ACCESS_DENIED', /이 환경에서는 맞춤 추천을 사용할 수 없어/],
  [501, 'NOT_IMPLEMENTED', /맞춤 추천은 아직 구현되지 않은 기능/],
])('추천이 %i이면 이유를 알리고 공개 목록을 보여준다', async (status, code, message) => {
  fail(status, code);
  const { user } = await openAsGuest();
  expect(await screen.findByText(message)).toBeVisible();
  expect(await row(/해링턴/)).toHaveAttribute('href', '/notice/1024');
  expect(screen.queryByRole('button', { name: '후보' })).toBeNull();
  await user.selectOptions(screen.getByLabelText('지역'), '경기');
  await screen.findByText(/조회된 공고 0건/);
  expect(sent('POST /recommendations')).toBe(1);
});

it('추천 장애를 공개 목록으로 가리지 않는다', async () => {
  fail(500, 'INTERNAL_ERROR');
  await openAsGuest();
  await screen.findByText('맞춤 공고를 불러오지 못했습니다.');
  expect(screen.getByRole('button', { name: '목록 다시 조회' })).toBeEnabled();
  expect(document.querySelector('.notice-row')).toBeNull();
});

it('답변을 확인하지 못하면 이유를 알리고 공개 목록을 보여준다', async () => {
  server.use(http.get('/api/v1/guest/draft', () => new HttpResponse(null, { status: 500 })));
  openScreen('/explore');
  await row(/해링턴/);
  expect(screen.getByText(/저장한 답변을 확인하지 못해/)).toBeVisible();
});

it('계정을 바꾸거나 로그아웃하면 이전 사용자의 결과를 바로 지운다', async () => {
  let owner = '첫 회원';
  let hold = Promise.resolve();
  server.use(
    http.post(API, async () => {
      const title = `${owner}의 결과`;
      await hold;
      return HttpResponse.json(matchPage([matchItem({ title })]));
    }),
  );
  await openAsMember();
  await row(/첫 회원의 결과/);
  let release = () => {};
  hold = new Promise((resolve) => {
    release = resolve;
  });
  owner = '다음 회원';
  signInScreen('other-access');
  await waitFor(() => expect(screen.queryByText(/첫 회원의 결과/)).toBeNull());
  release();
  await row(/다음 회원의 결과/);
  endMemberSession();
  await waitFor(() => expect(screen.queryByText(/회원의 결과/)).toBeNull());
  await row(/해링턴/);
  expect(screen.getByText(/로그인이 끝나/)).toBeVisible();
  expect(JSON.stringify([{ ...localStorage }, { ...sessionStorage }])).not.toMatch(/회원의 결과/);
});

it('답변을 고치고 돌아오면 다시 조회한다', async () => {
  const { router } = await openAsGuest();
  await row(/해링턴/);
  await act(() => router.navigate('/profile'));
  reply(() => matchPage([matchItem({ title: '새 답변의 결과' })]));
  await act(() => router.navigate('/explore'));
  await row(/새 답변의 결과/);
  expect(screen.queryByText(/해링턴/)).toBeNull();
});

it('공개 목록 2쪽에서 조건 초기화를 누르면 첫 쪽으로 돌아간다', async () => {
  const pages: number[] = [];
  server.use(
    http.get('/api/v1/announcements', ({ request }) => {
      const page = Number(new URL(request.url).searchParams.get('page') ?? 0);
      pages.push(page);
      return HttpResponse.json({
        items: [
          {
            id: String(page + 1),
            title: `공고 ${page + 1}`,
            region: 'SEOUL',
            supplyTypes: ['GENERAL'],
            noticeDate: null,
          },
        ],
        page,
        size: 20,
        totalElements: 40,
      });
    }),
  );
  const { user } = openScreen('/explore');
  await screen.findByText('1 / 2');
  await user.click(screen.getByRole('button', { name: '다음' }));
  await screen.findByText('2 / 2');
  await user.click(screen.getByRole('button', { name: '조건 초기화' }));
  await screen.findByText('1 / 2');
  expect(pages).toEqual([0, 1, 0]);
});

it('공고 번호 조회는 앞뒤 공백을 허용하고 다듬어 이동한다', async () => {
  const { user, router } = openScreen('/explore');
  const input = await screen.findByLabelText('공고 번호');
  await user.type(input, ' 1024 ');
  await user.click(screen.getByRole('button', { name: '상세 조회' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/notice/1024'));
});
