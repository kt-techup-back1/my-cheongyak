import { screen, waitFor, within } from '@testing-library/react';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signOutScreen } from '../mocks/open-screen';

/** 가입·로그인을 닫은 환경(SIGN_IN_ENABLED=false)의 화면입니다. 켠 환경의 동작은 다른 화면 테스트가 확인합니다. */
const requests: string[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', ({ request }) => {
  requests.push(`${request.method} ${new URL(request.url).pathname.replace('/api/v1', '')}`);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  resetMember();
  requests.length = 0;
  document.documentElement.dataset.signIn = 'off';
});
afterEach(() => {
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

/** 로그인·가입·회원 전용 화면으로 가는 링크와 권유 문구입니다. */
function expectNoSignInPath() {
  for (const link of screen.queryAllByRole('link')) {
    expect(link.getAttribute('href')).not.toMatch(/^\/(account|signup|saved)/);
  }
  expect(document.body.textContent).not.toMatch(/로그인|회원가입/);
}

it.each([undefined, 'off', 'true'])(
  '값(data-sign-in=%s)이 on이 아니면 머리글에 로그인 링크를 두지 않는다',
  async (value) => {
    if (value === undefined) delete document.documentElement.dataset.signIn;
    else document.documentElement.dataset.signIn = value;
    openScreen('/calendar');
    await screen.findByRole('heading', { level: 1 });
    const header = screen.getAllByRole('banner')[0]!;
    expect(within(header).queryByRole('link', { name: /로그인|내 계정/ })).toBeNull();
    expect(within(header).getByRole('link', { name: '내 청약 준비' })).toBeVisible();
  },
);

it('대시보드는 로그인 권유와 회원 전용 관심 공고를 보여 주지 않는다', async () => {
  openScreen('/dashboard');
  expect(await screen.findByRole('link', { name: '내 청약 정보' })).toBeVisible();
  expect(screen.queryByRole('heading', { name: '관심 공고' })).toBeNull();
  expectNoSignInPath();
});

it('공고 상세는 즐겨찾기 영역 없이 그대로 열린다', async () => {
  openScreen('/notice/1024');
  await screen.findByRole('heading', { level: 1, name: /문래/ });
  expect(screen.queryByRole('region', { name: '관심 공고' })).toBeNull();
  expectNoSignInPath();
  expect(requests.filter((path) => /auth|interests/.test(path))).toEqual([]);
});

it.each([
  ['/account', '로그인'],
  ['/signup', '회원가입'],
  ['/account/password', '비밀번호 재설정'],
  ['/saved', '관심 공고'],
  ['/profile/edit/preferences', '선호'],
  ['/profile/import', '저장한 답변 가져오기'],
])(
  '%s로 직접 들어오면 아직 열지 않았다고 안내하고 공고 탐색으로 보낸다',
  async (address, title) => {
    const { user, router } = openScreen(address);
    expect(await screen.findByRole('heading', { level: 1, name: title })).toBeVisible();
    expect(screen.getByText('아직 열지 않은 기능입니다.')).toBeVisible();
    expect(screen.queryByLabelText(/이메일|비밀번호/)).toBeNull();
    expect(screen.queryByRole('link', { name: /로그인|회원가입/ })).toBeNull();
    await user.click(screen.getByRole('link', { name: '공고 탐색하기' }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
    expect(requests.filter((path) => path.includes('/auth'))).toEqual([]);
  },
);

it('형식이 틀린 메일 링크는 계정 화면 대신 공고 탐색으로 안내한다', async () => {
  openScreen('/#reset-password/short');
  await screen.findByText(/링크가 올바르지 않습니다/);
  expect(screen.getByRole('link', { name: '공고 탐색하기' })).toBeVisible();
  expectNoSignInPath();
});

it('남아 있는 로그인 표시는 복원하지 않고 비회원 화면을 연다', async () => {
  localStorage.setItem('mycheongyak-signed-in', 'yes');
  // 로그인 상태는 모듈을 처음 불러올 때 정해지므로 새로고침처럼 다시 불러옵니다.
  vi.resetModules();
  const fresh = await import('../mocks/open-screen');
  fresh.openScreen('/notice/1024');
  await screen.findByRole('heading', { level: 1, name: /문래/ });
  expectNoSignInPath();
  expect(requests.filter((path) => path.includes('/auth'))).toEqual([]);
  // 다시 열면 이어서 로그인할 수 있도록 표시는 지우지 않습니다.
  expect(localStorage.getItem('mycheongyak-signed-in')).toBe('yes');
});

it('로그인을 연 환경의 대시보드는 로그인 권유와 관심 공고 링크를 그대로 둔다', async () => {
  document.documentElement.dataset.signIn = 'on';
  openScreen('/dashboard');
  expect(await screen.findByText(/로그인하면 공고를 즐겨찾기하고/)).toBeVisible();
  expect(screen.getByRole('link', { name: '관심 공고 모아보기' })).toBeVisible();
});
