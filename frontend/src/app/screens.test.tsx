import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { connectInspection } from '../shared/inspection/port';
import { Layout } from './Layout';
import { AppProviders } from './providers';
import { pageRoutes } from './routes';

/** 서버 대신 Mock 응답으로 화면 상태를 확인합니다. 실제 서버와의 연동은 tests/의 E2E가 확인합니다. */
const requests: string[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', ({ request }) => {
  requests.push(`${request.method} ${new URL(request.url).pathname}`);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  await fetch('/api/v1/guest/draft', { method: 'DELETE' });
  requests.length = 0;
});
afterEach(() => {
  server.resetHandlers();
  connectInspection(undefined);
  document.documentElement.removeAttribute('data-draft');
});
afterAll(() => server.close());

function open(address: string) {
  const router = createMemoryRouter([{ element: <Layout />, children: pageRoutes }], {
    initialEntries: [address],
  });
  render(
    <AppProviders>
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { router, user: userEvent.setup() };
}
/** 답변 화면은 저장한 답변을 조회하는 동안 입력을 잠급니다. */
const ready = () =>
  waitFor(() => expect(screen.getByRole('button', { name: '저장 후 계속' })).toBeEnabled());
const failWith = (path: string, status: number, code: string, headers?: Record<string, string>) =>
  server.use(http.all(path, () => HttpResponse.json({ code }, { status, headers })));

it('공고 상세의 오류를 알리고 다시 조회할 수 있다', async () => {
  failWith('/api/v1/announcements/1024', 502, 'UPSTREAM_UNAVAILABLE');
  const { user } = open('/notice/1024');
  await screen.findByRole('alert');
  server.resetHandlers();
  await user.click(screen.getByRole('button', { name: '다시 조회' }));
  await screen.findByRole('heading', { level: 1, name: '해링턴 플레이스 문래' });
});

it('화면을 쓰다가 연결이 끊겨도 멈춰 기다리지 않고 조회 실패를 알린다', async () => {
  const { router } = open('/');
  await screen.findByRole('heading', { level: 1 });
  server.use(http.get('/api/v1/announcements/1024', () => HttpResponse.error()));
  window.dispatchEvent(new Event('offline'));
  try {
    await router.navigate('/notice/1024');
    await screen.findByRole('alert');
    expect(screen.getByRole('button', { name: '다시 조회' })).toBeEnabled();
  } finally {
    window.dispatchEvent(new Event('online'));
  }
});

it('요청이 많으면 기다릴 시간을 안내한다', async () => {
  failWith('/api/v1/announcements/1024', 429, 'RATE_LIMITED', { 'Retry-After': '30' });
  open('/notice/1024');
  expect(await screen.findByRole('alert')).toHaveTextContent('30초 뒤');
});

it('목록 API가 미구현이면 예시 공고 대신 미구현이라고 안내한다', async () => {
  failWith('/api/v1/announcements', 501, 'NOT_IMPLEMENTED');
  open('/explore');
  await screen.findByText('공고 목록은 아직 구현되지 않은 기능입니다.');
  expect(screen.queryByText(/창동 리버뷰/)).toBeNull();
  expect(screen.queryByRole('button', { name: '목록 다시 조회' })).toBeNull();
});

it('목록 장애를 예시 공고로 가리지 않는다', async () => {
  failWith('/api/v1/announcements', 502, 'UPSTREAM_UNAVAILABLE');
  open('/explore');
  await screen.findByRole('button', { name: '목록 다시 조회' });
  expect(screen.queryByText(/창동 리버뷰/)).toBeNull();
});

it('목록을 불러오는 중에 지역을 바꿔도 새 지역으로 다시 조회한다', async () => {
  const regions: (string | null)[] = [];
  server.use(
    http.get('/api/v1/announcements', async ({ request }) => {
      const region = new URL(request.url).searchParams.get('region');
      regions.push(region);
      // 처음 조회는 끝나지 않은 채로 둡니다.
      if (!region) await new Promise(() => {});
      return HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 7 });
    }),
  );
  const { user } = open('/explore');
  await waitFor(() => expect(regions).toEqual([null]));
  await user.selectOptions(screen.getByLabelText('지역'), '경기');
  await screen.findByText(/서버 공고 7건/);
  expect(regions).toEqual([null, 'GYEONGGI']);
});

it('화면을 옮기면 본문으로 초점을 옮기고 현재 메뉴를 표시한다', async () => {
  const { user, router } = open('/');
  expect(document.body).toHaveFocus();
  const menu = screen.getByRole('navigation', { name: '주 메뉴' });
  await user.click(within(menu).getByRole('link', { name: '청약 캘린더' }));
  await screen.findByRole('heading', { level: 1, name: '청약 일정' });
  expect(router.state.location.pathname).toBe('/calendar');
  expect(screen.getByRole('main')).toHaveFocus();
  expect(within(menu).getByRole('link', { name: '청약 캘린더' })).toHaveAttribute(
    'aria-current',
    'page',
  );
});

it('예전 해시 주소와 없는 주소를 처리한다', async () => {
  const { router } = open('/#notice/1024');
  await waitFor(() => expect(router.state.location.pathname).toBe('/notice/1024'));
  await router.navigate('/nope');
  await screen.findByRole('heading', { level: 1, name: '페이지를 찾을 수 없습니다' });
});

it('답변을 입력해 저장하고, 고치면 수정으로 보낸다', async () => {
  const { user, router } = open('/profile');
  await ready();
  await user.type(screen.getByLabelText('생년월일 년'), '1999');
  await user.type(screen.getByLabelText('생년월일 월'), '04');
  await user.type(screen.getByLabelText('생년월일 일'), '20');
  const next = () => user.click(screen.getByRole('button', { name: '저장 후 계속' }));
  await next();
  await user.click(screen.getByRole('radio', { name: '경기도' }));
  await user.click(screen.getByRole('button', { name: /뒤로/ }));
  expect(screen.getByLabelText('생년월일 년')).toHaveValue('1999');
  for (let step = 0; step < 6; step += 1) await next();
  await user.type(screen.getByLabelText(/인정 금액/), '300');
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect(requests).toContain('POST /api/v1/guest/draft');

  await router.navigate('/profile/restore');
  await screen.findByText(/복원했습니다/);
  expect(screen.getByLabelText('생년월일 일')).toHaveValue('20');
  for (let step = 0; step < 6; step += 1) await next();
  expect(screen.getByLabelText(/인정 금액/)).toHaveValue(300);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(requests).toContain('PUT /api/v1/guest/draft'));
});

/** 생년월일만 채우고 마지막 질문으로 갑니다. */
async function fillAnswers(user: ReturnType<typeof userEvent.setup>) {
  await ready();
  await user.type(screen.getByLabelText('생년월일 년'), '1999');
  await user.type(screen.getByLabelText('생년월일 월'), '04');
  await user.type(screen.getByLabelText('생년월일 일'), '20');
  while (!screen.queryByRole('button', { name: '임시 저장' })) {
    await user.click(screen.getByRole('button', { name: '저장 후 계속' }));
  }
}
const sent = (method: string) =>
  requests.filter((request) => request === `${method} /api/v1/guest/draft`).length;

it('저장을 연달아 눌러도 한 번만 보낸다', async () => {
  const { user, router } = open('/profile');
  await fillAnswers(user);
  const form = screen.getByRole('button', { name: '임시 저장' }).closest('form')!;
  fireEvent.submit(form);
  fireEvent.submit(form);
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect(sent('POST')).toBe(1);
});

it('고치는 사이 저장한 답변이 사라졌으면 다음에는 새로 저장한다', async () => {
  await fetch('/api/v1/guest/draft', { method: 'POST', body: '{}' });
  const { user, router } = open('/profile/restore');
  await screen.findByText(/복원했습니다/);
  await fillAnswers(user);
  await fetch('/api/v1/guest/draft', { method: 'DELETE' });
  requests.length = 0;
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText(/답변이 삭제됐습니다/);
  expect([sent('PUT'), sent('POST')]).toEqual([1, 0]);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect([sent('PUT'), sent('POST')]).toEqual([1, 1]);
});

it('검증 패널을 연 동안에는 답변을 저장하거나 삭제하지 않는다', async () => {
  const ignore = () => {};
  connectInspection({ select: ignore, result: ignore, context: ignore, isOpen: () => true });
  const { user } = open('/profile');
  await fillAnswers(user);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText(/저장 기능은 서비스 모드에 있습니다/);
  await user.click(screen.getByRole('button', { name: '저장 답변 삭제' }));
  await screen.findByText(/삭제 기능은 서비스 모드에 있습니다/);
  expect([sent('POST'), sent('DELETE')]).toEqual([0, 0]);
});

it('빈 답변은 서버로 보내지 않는다', async () => {
  const { user } = open('/profile');
  await ready();
  for (let step = 0; step < 5; step += 1) {
    await user.click(screen.getByRole('button', { name: '저장 후 계속' }));
  }
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText('항목을 하나 이상 입력해 주세요.');
  expect(requests).not.toContain('POST /api/v1/guest/draft');
});

it('답변 없이 분석하면 입력을 안내하고, 선택을 바꾸면 이전 결과를 지운다', async () => {
  const { user } = open('/analysis/1024/2050/3101');
  await screen.findByText('저장한 답변이 없거나 만료됐습니다.');
  await fetch('/api/v1/guest/draft', { method: 'POST', body: '{}' });
  await user.click(screen.getByRole('button', { name: '자격 분석하기' }));
  await screen.findByText('추가 확인 필요');
  await user.selectOptions(screen.getByLabelText('주택형'), '');
  expect(screen.queryByText('추가 확인 필요')).toBeNull();
});

it('답변을 열지 않는 환경에서는 개인 API를 부르지 않는다', async () => {
  document.documentElement.dataset.draft = 'off';
  const { router } = open('/analysis/1024/2050/3101');
  await screen.findByText('이 환경에서는 자격 분석을 사용할 수 없습니다.');
  await router.navigate('/profile');
  await screen.findByText(/저장하거나 복원할 수 없습니다/);
  await router.navigate('/explore');
  await screen.findByText(/서버 공고/);
  expect(requests.filter((request) => /guest|eligibility/.test(request))).toEqual([]);
});
