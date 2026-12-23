import { screen } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { render } from '@testing-library/react';
import { afterAll, afterEach, beforeAll, expect, it, vi } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import { ErrorPage } from '../pages/ErrorPage';
import { ApiError, errorMessage } from '../shared/api/errors';

const server = setupServer(...handlers);
const requests: string[] = [];
server.events.on('request:start', ({ request }) => {
  requests.push(new URL(request.url).pathname);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
  requests.length = 0;
});
afterAll(() => server.close());

it('서버에 닿지 못한 것과 서버가 실패한 것을 구분한다', () => {
  expect(errorMessage(new TypeError('Failed to fetch'))).toContain('서버에 연결하지 못했습니다');
  expect(errorMessage(new TypeError(), {}, '저장하지 못했습니다.')).toMatch(
    /^저장하지 못했습니다\. 서버에 연결하지 못했습니다/,
  );
  expect(errorMessage(new ApiError(500))).toContain('요청을 완료하지 못했습니다');
});

it('화면이 그려지다 실패하면 내부 오류를 드러내지 않고 다시 시작할 길을 준다', async () => {
  const log = vi.spyOn(console, 'error').mockImplementation(() => undefined);
  const Broken = () => {
    throw new Error('내부 비밀 메시지');
  };
  const router = createMemoryRouter([
    { path: '/', element: <Broken />, errorElement: <ErrorPage /> },
  ]);
  render(<RouterProvider router={router} />);
  await screen.findByRole('heading', { level: 1, name: '화면을 표시하지 못했습니다' });
  expect(screen.getByRole('button', { name: '새로고침' })).toBeVisible();
  expect(screen.getByRole('link', { name: '홈으로 이동' })).toHaveAttribute('href', '/');
  expect(document.body).not.toHaveTextContent('내부 비밀 메시지');
  log.mockRestore();
});

it('신청 안내는 공식 접수처를 새 창으로 열고, 서류는 공고문이 기준이라고 알린다', async () => {
  openScreen('/guide');
  for (const [name, href] of [
    ['청약홈', 'https://www.applyhome.co.kr/'],
    ['LH 청약플러스', 'https://apply.lh.or.kr/'],
    ['SH 인터넷청약시스템', 'https://www.i-sh.co.kr/app/index.do'],
    ['GH 주택청약센터', 'https://apply.gh.or.kr/'],
  ] as const) {
    const link = await screen.findByRole('link', { name: new RegExp(name) });
    expect(link).toHaveAttribute('href', href);
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
  }
  expect(screen.getByText(/마이청약에서는 실제 청약을 신청할 수 없습니다/)).toBeVisible();
  expect(screen.getByText(/공고문에 적힌 서류가 기준/)).toBeVisible();
});

it('회원의 홈은 임시 답변 대신 계정의 청약 정보로 안내한다', async () => {
  await fetch('/api/v1/auth/login', {
    method: 'POST',
    body: JSON.stringify({ email: 'member@example.com', password: 'mock-password' }),
  });
  signInScreen();
  openScreen('/');
  expect(await screen.findByRole('link', { name: '내 청약 정보 보기' })).toHaveAttribute(
    'href',
    '/profile',
  );
  expect(requests).not.toContain('/api/v1/guest/draft');
});

it('내 청약 준비는 연결된 관심 공고로 안내하고, 알림만 준비 중으로 남긴다', async () => {
  openScreen('/dashboard');
  expect(await screen.findByRole('link', { name: '관심 공고 모아보기' })).toHaveAttribute(
    'href',
    '/saved',
  );
  expect(screen.getByText('알림 기능을 준비 중입니다.')).toBeVisible();
  expect(screen.queryByText(/관심 공고 저장 기능을 준비 중/)).toBeNull();
});

it('연결이 끊겨도 공고 화면은 이유와 다시 시도할 길을 남긴다', async () => {
  server.use(http.get('/api/v1/announcements/1024', () => HttpResponse.error()));
  openScreen('/notice/1024');
  expect(await screen.findByRole('alert')).toHaveTextContent('서버에 연결하지 못했습니다');
  expect(screen.getByRole('button', { name: '다시 조회' })).toBeVisible();
});
