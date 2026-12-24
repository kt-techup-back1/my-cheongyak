import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { mockTokens, resetMember } from '../mocks/member-handlers';
import { openScreen, signOutScreen } from '../mocks/open-screen';

/** 회원 화면을 Mock 응답으로 확인합니다. 실제 서버와의 연동은 tests/server의 E2E가 확인합니다. */
const requests: { name: string; body: unknown; token: string | null }[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', async ({ request }) => {
  const copy = request.clone();
  const entry = {
    name: `${request.method} ${new URL(request.url).pathname.replace('/api/v1', '')}`,
    token: request.headers.get('Authorization'),
    body: undefined as unknown,
  };
  requests.push(entry);
  const text = await copy.text();
  entry.body = text ? JSON.parse(text) : undefined;
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  resetMember();
  requests.length = 0;
  document.documentElement.dataset.email = 'on';
});
afterEach(() => {
  signOutScreen();
  server.resetHandlers();
});
afterAll(() => server.close());

const sent = (name: string) => requests.filter((request) => request.name === name);
type User = ReturnType<typeof openScreen>['user'];
async function fillLogin(user: User, email = 'member@example.com', password = 'mock-password') {
  await user.type(await screen.findByLabelText('이메일'), email);
  await user.type(screen.getByLabelText('비밀번호'), password);
}
const submit = (user: User, name: string) => user.click(screen.getByRole('button', { name }));

it('로그인하면 보던 화면으로 돌아가고 헤더가 바뀐다', async () => {
  const { user, router } = openScreen('/calendar');
  const header = screen.getAllByRole('banner')[0]!;
  await user.click(within(header).getByRole('link', { name: '로그인' }));
  await fillLogin(user);
  await submit(user, '로그인');
  await waitFor(() => expect(router.state.location.pathname).toBe('/calendar'));
  expect(within(header).getByRole('link', { name: '내 계정' })).toBeVisible();
  expect(JSON.stringify({ ...localStorage })).not.toContain('mock-access');
});

it('로그인에 실패하면 입력을 남기고 계정이 있는지는 알리지 않는다', async () => {
  const { user } = openScreen('/account');
  await fillLogin(user, 'nobody@example.com');
  await submit(user, '로그인');
  expect(await screen.findByRole('alert')).toHaveTextContent(
    '이메일 또는 비밀번호가 맞지 않습니다.',
  );
  expect(screen.getByLabelText('이메일')).toHaveValue('nobody@example.com');
});

it('빈 칸이나 잘못된 이메일은 입력 칸 옆에서 알리고 요청하지 않는다', async () => {
  const { user } = openScreen('/account');
  await user.type(await screen.findByLabelText('이메일'), 'member');
  await submit(user, '로그인');
  await waitFor(() =>
    expect(screen.getByLabelText('이메일')).toHaveAccessibleDescription(/이메일 형식/),
  );
  expect(screen.getByLabelText('이메일')).toHaveFocus();
  expect(screen.getByLabelText('비밀번호')).toBeInvalid();
  expect(sent('POST /auth/login')).toHaveLength(0);
});

it('가입할 때 알림 수신을 직접 고르고, 가입하면 바로 로그인한다', async () => {
  const { user, router } = openScreen('/signup');
  await fillLogin(user, ' new@example.com');
  const choices = screen.getAllByRole('radio');
  expect(choices).toHaveLength(4);
  for (const choice of choices) expect(choice).not.toBeChecked();
  await submit(user, '가입하기');
  expect(await screen.findAllByText('받을지 골라 주세요.')).toHaveLength(2);
  expect(sent('POST /auth/signup')).toHaveLength(0);

  await user.click(
    within(screen.getByRole('radiogroup', { name: '화면 안 알림' })).getByLabelText('받을게요'),
  );
  await user.click(
    within(screen.getByRole('radiogroup', { name: '이메일 알림' })).getByLabelText('받지 않을게요'),
  );
  await submit(user, '가입하기');
  await screen.findByText(/가입을 마쳤습니다/);
  expect(router.state.location.pathname).toBe('/account');
  expect(sent('POST /auth/signup')[0]?.body).toEqual({
    email: 'new@example.com',
    password: 'mock-password',
    notificationChoice: { inApp: true, email: false },
  });
});

it('이미 가입한 이메일이면 로그인을 안내한다', async () => {
  const { user } = openScreen('/signup');
  await fillLogin(user);
  for (const choice of screen.getAllByLabelText('받을게요')) await user.click(choice);
  await submit(user, '가입하기');
  expect(await screen.findByRole('alert')).toHaveTextContent('이미 가입된 이메일입니다.');
});

it('가입은 됐는데 로그인이 실패하면 가입을 다시 하지 않게 안내한다', async () => {
  server.use(http.post('/api/v1/auth/login', () => HttpResponse.error()));
  const { user, router } = openScreen('/signup');
  await fillLogin(user, 'new@example.com');
  for (const choice of screen.getAllByLabelText('받을게요')) await user.click(choice);
  await submit(user, '가입하기');
  await screen.findByText('가입을 마쳤습니다. 로그인해 주세요.');
  expect(router.state.location.pathname).toBe('/account');
});

it('로그아웃하면 서버 세션을 끝내고, 실패하면 로그인 상태를 유지한다', async () => {
  const { user } = openScreen('/account');
  await fillLogin(user);
  await submit(user, '로그인');
  await screen.findByRole('heading', { level: 1, name: '내 계정' });

  server.use(http.post('/api/v1/auth/logout', () => HttpResponse.error()));
  await submit(user, '로그아웃');
  expect(await screen.findByRole('alert')).toHaveTextContent('로그아웃하지 못했습니다');
  server.resetHandlers();
  await submit(user, '로그아웃');
  await screen.findByRole('heading', { level: 1, name: '로그인' });
  expect(sent('POST /auth/logout')).toHaveLength(2);
});

it('로그인한 채로 가입 화면을 열면 내 계정을 보여준다', async () => {
  const { user, router } = openScreen('/account');
  await fillLogin(user);
  await submit(user, '로그인');
  await screen.findByRole('heading', { level: 1, name: '내 계정' });
  await router.navigate('/signup');
  await waitFor(() => expect(router.state.location.pathname).toBe('/account'));
});

it('메일의 재설정 링크로 비밀번호를 바꾸고, 새 비밀번호로 로그인한다', async () => {
  const { user, router } = openScreen(`/#reset-password/${mockTokens.reset}`);
  expect(document.body.textContent).not.toContain(mockTokens.reset);
  await user.type(await screen.findByLabelText('새 비밀번호'), 'changed');
  await submit(user, '비밀번호 바꾸기');
  await screen.findByText(/비밀번호를 바꿨습니다/);
  expect(router.state.location).toMatchObject({ pathname: '/account', hash: '' });
  expect(sent('POST /auth/password-reset/confirm')[0]?.body).toEqual({
    token: mockTokens.reset,
    newPassword: 'changed',
  });
  await fillLogin(user, 'member@example.com', 'changed');
  await submit(user, '로그인');
  await screen.findByRole('heading', { level: 1, name: '내 계정' });
});

it('쓸 수 없는 재설정 링크면 새 메일을 받도록 안내한다', async () => {
  const { user, router } = openScreen(`/#reset-password/${'x'.repeat(43)}`);
  await user.type(await screen.findByLabelText('새 비밀번호'), 'changed');
  await submit(user, '비밀번호 바꾸기');
  expect(await screen.findByRole('alert')).toHaveTextContent('만료됐거나 이미 사용한 링크');
  await user.click(screen.getByRole('link', { name: '재설정 메일 다시 받기' }));
  await user.type(await screen.findByLabelText('이메일'), 'nobody@example.com');
  await submit(user, '재설정 메일 받기');
  // 가입 여부를 알리지 않습니다.
  expect(await screen.findByRole('status')).toHaveTextContent('가입된 이메일이면');
  expect(router.state.location.pathname).toBe('/account/password');
});

it('형식이 다른 링크는 서버로 보내지 않는다', async () => {
  openScreen('/#verify-email/short');
  await screen.findByText(/링크가 올바르지 않습니다/);
  expect(requests).toHaveLength(0);
});

it('메일의 확인 링크는 사용자가 누를 때만 쓴다', async () => {
  const { user, router } = openScreen(`/#verify-email/${mockTokens.verify}`);
  await screen.findByRole('heading', { level: 1, name: '이메일 확인' });
  expect(requests).toHaveLength(0);
  await submit(user, '이메일 확인하기');
  await screen.findByText(/이메일을 확인했습니다/);
  expect(router.state.location).toMatchObject({ pathname: '/account', hash: '' });
});

it('내 계정에서 이메일 확인 메일을 받는다', async () => {
  const { user } = openScreen('/account');
  await fillLogin(user);
  await submit(user, '로그인');
  await user.click(await screen.findByRole('button', { name: '확인 메일 받기' }));
  await screen.findByText(/24시간 안에/);
  expect(sent('POST /auth/email-verification/request')[0]?.token).toBe('Bearer mock-access');
});

/** 메일을 열지 않는 환경(demo·운영)입니다. 값이 없거나 이상해도 같게 다룹니다. */
it.each([undefined, 'off', 'true'])(
  '메일이 꺼진 환경(data-email=%s)에서는 메일 요청 버튼과 링크를 보여 주지 않는다',
  async (value) => {
    if (value === undefined) delete document.documentElement.dataset.email;
    else document.documentElement.dataset.email = value;
    const { user } = openScreen('/account');
    await screen.findByLabelText('이메일');
    expect(screen.queryByRole('link', { name: '비밀번호를 잊었어요' })).toBeNull();
    await fillLogin(user);
    await submit(user, '로그인');
    await screen.findByRole('heading', { level: 1, name: '내 계정' });
    expect(screen.queryByRole('button', { name: '확인 메일 받기' })).toBeNull();
    expect(screen.queryByRole('heading', { name: '이메일 확인' })).toBeNull();
    expect(screen.queryByRole('link', { name: '비밀번호 바꾸기' })).toBeNull();
  },
);

it('메일이 꺼진 환경에서 재설정 주소로 들어오면 요청 폼 대신 안내와 돌아갈 길을 보여 준다', async () => {
  document.documentElement.dataset.email = 'off';
  const { user, router } = openScreen('/account/password');
  await screen.findByText(/지금은 재설정 메일을 보낼 수 없습니다/);
  expect(screen.queryByRole('button', { name: '재설정 메일 받기' })).toBeNull();
  await user.click(screen.getByRole('link', { name: '로그인으로 돌아가기' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/account'));
});

it('메일이 꺼진 환경에서 받은 재설정 링크는 열리고, 다시 받으라고 안내하지 않는다', async () => {
  document.documentElement.dataset.email = 'off';
  server.use(
    http.post('/api/v1/auth/password-reset/confirm', () =>
      HttpResponse.json({ code: 'ACCESS_DENIED' }, { status: 403 }),
    ),
  );
  const { user } = openScreen(`/#reset-password/${mockTokens.reset}`);
  await user.type(await screen.findByLabelText('새 비밀번호'), 'changed');
  await submit(user, '비밀번호 바꾸기');
  expect(await screen.findByRole('alert')).toHaveTextContent('사용할 수 없는 기능');
  expect(screen.queryByRole('link', { name: '재설정 메일 다시 받기' })).toBeNull();
});

it.each([
  ['reset-password', '비밀번호 바꾸기'],
  ['verify-email', '이메일 확인하기'],
])('메일이 꺼진 환경에서 쓸 수 없는 %s 링크는 새 메일을 권하지 않는다', async (kind, button) => {
  document.documentElement.dataset.email = 'off';
  const { user } = openScreen(`/#${kind}/${'x'.repeat(43)}`);
  if (kind === 'reset-password') {
    await user.type(await screen.findByLabelText('새 비밀번호'), 'changed');
  }
  await user.click(await screen.findByRole('button', { name: button }));
  expect(await screen.findByRole('alert')).toHaveTextContent('만료됐거나 이미 사용한 링크');
  expect(document.body.textContent).not.toContain('다시 받');
});

it.each(['reset-password', 'verify-email'])(
  '메일이 꺼진 환경에서 형식이 다른 %s 링크는 로그인·내 계정으로 안내한다',
  async (kind) => {
    document.documentElement.dataset.email = 'off';
    openScreen(`/#${kind}/short`);
    await screen.findByText(/링크가 올바르지 않습니다/);
    expect(screen.getByRole('link', { name: '내 계정으로 가기' })).toBeVisible();
    expect(document.body.textContent).not.toContain('다시 받');
  },
);
