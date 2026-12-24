import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query';
import { act, render, renderHook, screen } from '@testing-library/react';
import { useState } from 'react';
import { MemoryRouter } from 'react-router';
import { afterEach, expect, it } from 'vitest';
import { AuthProvider, useAuth } from './AuthProvider';
import { MemberOnly } from './MemberOnly';
import { endSession, getSessionId, renewSession, startSession } from './session';

afterEach(() => act(() => endSession()));

it('로그아웃하거나 계정을 바꾸면 이전 사용자의 응답을 버리고, 토큰만 재발급하면 유지한다', () => {
  // 저절로 사라진 것과 구분하려고 오래 남는 응답으로 확인합니다.
  const client = new QueryClient({ defaultOptions: { queries: { gcTime: Infinity } } });
  const { result } = renderHook(() => useAuth(), {
    wrapper: ({ children }) => (
      <QueryClientProvider client={client}>
        <AuthProvider>{children}</AuthProvider>
      </QueryClientProvider>
    ),
  });
  const key = ['eligibility'];
  const signIn = (accessToken: string) =>
    act(() => result.current.signIn({ accessToken, tokenType: 'Bearer', expiresInSeconds: 900 }));

  signIn('first');
  client.setQueryData(key, '첫 사용자');
  act(() => renewSession('first-renewed'));
  expect(client.getQueryData(key)).toBe('첫 사용자');
  signIn('second');
  expect(client.getQueryData(key)).toBeUndefined();
  client.setQueryData(key, '둘째 사용자');
  act(() => result.current.signOut());
  expect(client.getQueryData(key)).toBeUndefined();
});

function PublicData() {
  const { data } = useQuery({ queryKey: ['public'], queryFn: () => Promise.resolve('공개 정보') });
  return <p>{data ?? '불러오는 중'}</p>;
}
const show = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <AuthProvider>
        <MemoryRouter initialEntries={['/saved']}>
          <PublicData />
          <MemberOnly title="관심 공고">회원 정보</MemberOnly>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );

it('비회원에게는 로그인 안내를, 회원에게는 내용을 보여준다', () => {
  show();
  expect(screen.getByRole('link', { name: '로그인' })).toBeVisible();
  expect(screen.queryByText('회원 정보')).toBeNull();
  act(() => startSession('token'));
  expect(screen.getByText('회원 정보')).toBeVisible();
});

it('로그인이 끝나도 화면에 남은 공개 정보는 다시 불러온다', async () => {
  startSession('token');
  show();
  await screen.findByText('공개 정보');
  act(() => endSession());
  expect(screen.queryByText('회원 정보')).toBeNull();
  await screen.findByText('공개 정보');
});

function Draft() {
  const [value] = useState(() => getSessionId());
  return <p>세션 {value}에서 연 화면</p>;
}

it('계정이 바뀌면 회원 화면에 남은 입력과 비교 결과를 버린다', () => {
  startSession('first');
  render(
    <QueryClientProvider client={new QueryClient()}>
      <AuthProvider>
        <MemoryRouter>
          <MemberOnly title="가져오기">
            <Draft />
          </MemberOnly>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
  expect(screen.getByText(`세션 ${getSessionId()}에서 연 화면`)).toBeVisible();
  act(() => startSession('second'));
  expect(screen.getByText(`세션 ${getSessionId()}에서 연 화면`)).toBeVisible();
});
