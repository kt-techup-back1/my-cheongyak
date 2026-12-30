import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import type { InterestPage } from '../shared/api/types';

const server = setupServer(...handlers);
const requests: string[] = [];
const bodies: unknown[] = [];
server.events.on('request:start', async ({ request }) => {
  requests.push(`${request.method} ${new URL(request.url).pathname.replace('/api/v1', '')}`);
  if (request.method === 'PUT') bodies.push(await request.clone().json());
});
const api = (path: string, method: string, body?: object) =>
  fetch(`/api/v1${path}`, { method, body: body && JSON.stringify(body) });
const list = async (view: string) =>
  ((await (await fetch(`/api/v1/interests?view=${view}`)).json()) as InterestPage).items;

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  await api('/auth/login', 'POST', { email: 'member@example.com', password: 'mock-password' });
});
afterEach(() => {
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
  requests.length = bodies.length = 0;
});
afterAll(() => server.close());

it('비회원에게는 관심 API를 부르지 않고 로그인하고 돌아오는 길을 준다', async () => {
  const { user, router } = openScreen('/notice/1024');
  await user.click(await screen.findByRole('link', { name: '로그인하고 즐겨찾기' }));
  expect(router.state.location.state).toEqual({ returnTo: '/notice/1024' });
  expect(requests.filter((path) => path.includes('/interests'))).toEqual([]);
});

it('즐겨찾기를 켜고 꺼도 신청 기록은 그대로 둔다', async () => {
  signInScreen();
  const { user } = openScreen('/notice/1024');
  const bookmark = await screen.findByRole('button', { name: '즐겨찾기' });
  expect(bookmark).toHaveAttribute('aria-pressed', 'false');
  await user.click(bookmark);
  await waitFor(() => expect(bookmark).toHaveAttribute('aria-pressed', 'true'));
  await user.selectOptions(screen.getByLabelText('내 신청 기록'), '신청함');
  await screen.findByText('신청 기록을 저장했습니다.');
  // 서버는 계약에 없는 필드가 있으면 거절합니다.
  expect(bodies).toEqual([
    { status: 'INTERESTED', bookmarked: true },
    { status: 'APPLIED', bookmarked: true },
  ]);
  expect(await list('BOOKMARKED')).toMatchObject([{ status: 'APPLIED', bookmarked: true }]);
  await user.click(bookmark);
  await waitFor(() => expect(bookmark).toHaveAttribute('aria-pressed', 'false'));
  expect(screen.getByLabelText('내 신청 기록')).toHaveValue('APPLIED');
  expect(await list('BOOKMARKED')).toEqual([]);
  expect(await list('APPLICATIONS')).toMatchObject([{ status: 'APPLIED', bookmarked: false }]);
});

it('저장에 실패하면 바뀐 것처럼 보이지 않고 이유를 알린다', async () => {
  signInScreen();
  server.use(http.put('/api/v1/interests/1024', () => new HttpResponse(null, { status: 500 })));
  const { user } = openScreen('/notice/1024');
  const bookmark = await screen.findByRole('button', { name: '즐겨찾기' });
  await user.click(bookmark);
  await screen.findByRole('alert');
  expect(bookmark).toHaveAttribute('aria-pressed', 'false');
});

it('즐겨찾기와 신청 기록을 나눠 보여주고 목록에서 해제한다', async () => {
  await api('/interests/1024', 'PUT', { status: 'PLANNED', bookmarked: true });
  signInScreen();
  const { user, router } = openScreen('/saved');
  const row = within(await screen.findByRole('listitem'));
  expect(await row.findByRole('link', { name: '해링턴 플레이스 문래' })).toHaveAttribute(
    'href',
    '/notice/1024',
  );
  expect(row.getByText('신청 예정')).toBeVisible();
  await user.click(row.getByRole('button', { name: /즐겨찾기 해제/ }));
  await screen.findByText('즐겨찾기한 공고가 없습니다.');
  await user.click(screen.getByRole('link', { name: '신청 기록' }));
  expect(router.state.location.search).toBe('?view=applications');
  await screen.findByRole('link', { name: '해링턴 플레이스 문래' });
});

it('공고 정보를 못 불러와도 저장한 기록은 보여준다', async () => {
  await api('/interests/1024', 'PUT', { status: 'WON', bookmarked: true });
  server.use(http.get('/api/v1/announcements/1024', () => new HttpResponse(null, { status: 500 })));
  signInScreen();
  openScreen('/saved');
  await screen.findByText('공고 이름을 불러오지 못했습니다.');
  expect(screen.getByText('당첨')).toBeVisible();
});

it('비어 있음과 조회 실패를 구분한다', async () => {
  signInScreen();
  server.use(http.get('/api/v1/interests', () => new HttpResponse(null, { status: 500 })));
  const { user } = openScreen('/saved');
  await screen.findByRole('alert');
  expect(screen.queryByText('즐겨찾기한 공고가 없습니다.')).toBeNull();
  server.resetHandlers();
  await user.click(screen.getByRole('button', { name: '다시 조회' }));
  await screen.findByText('즐겨찾기한 공고가 없습니다.');
});

it('범위를 넘은 쪽을 열면 마지막 쪽으로 한 번에 옮기고 방문 기록을 남기지 않는다', async () => {
  for (let id = 1; id <= 12; id += 1) {
    await api(`/interests/${id}`, 'PUT', { status: 'INTERESTED', bookmarked: true });
  }
  signInScreen();
  const { router } = openScreen('/account');
  await screen.findByRole('heading', { level: 1, name: '내 계정' });
  await router.navigate('/saved?page=9');
  await screen.findByText('2 / 2');
  expect(router.state.location.search).toBe('?page=2');
  expect(requests.filter((path) => path === 'GET /interests')).toHaveLength(2);
  await router.navigate(-1);
  expect(router.state.location.pathname).toBe('/account');
});

it('로그인하면 보던 조건까지 그대로 돌아온다', async () => {
  const { user, router } = openScreen('/saved?view=applications');
  const main = within(screen.getByRole('main'));
  await user.click(await main.findByRole('link', { name: '로그인' }));
  expect(router.state.location.state).toEqual({ returnTo: '/saved?view=applications' });
});

it('관심 공고 저장 요청 중에는 신청 기록 선택도 잠시 잠근다', async () => {
  let release!: () => void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  server.use(
    http.put('/api/v1/interests/1024', async () => {
      await gate;
      return HttpResponse.json({
        announcementId: '1024',
        status: 'INTERESTED',
        bookmarked: true,
        updatedAt: '2026-12-31T00:00:00Z',
      });
    }),
  );
  signInScreen();
  const { user } = openScreen('/notice/1024');
  const bookmark = await screen.findByRole('button', { name: '즐겨찾기' });
  const select = screen.getByLabelText('내 신청 기록');
  await user.click(bookmark);
  try {
    expect(select).toBeDisabled();
  } finally {
    release();
  }
  await waitFor(() => expect(select).toBeEnabled());
});
