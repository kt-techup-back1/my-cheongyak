import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { AuthProvider, useAuth } from './AuthProvider';
import { endSession, renewSession } from './session';

afterEach(() => endSession());

it('로그아웃하거나 계정을 바꾸면 이전 사용자의 응답을 버리고, 토큰만 재발급하면 유지한다', () => {
  // 저절로 사라진 것과 구분하려고 오래 남는 응답으로 확인합니다.
  const client = new QueryClient({ defaultOptions: { queries: { gcTime: Infinity } } });
  let auth!: ReturnType<typeof useAuth>;
  function Probe() {
    auth = useAuth();
    return null;
  }
  render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <Probe />
      </AuthProvider>
    </QueryClientProvider>,
  );
  const key = ['eligibility'];
  const signIn = (accessToken: string) =>
    act(() => auth.signIn({ accessToken } as Parameters<typeof auth.signIn>[0]));

  signIn('first');
  client.setQueryData(key, '첫 사용자');
  act(() => renewSession('first-renewed'));
  expect(client.getQueryData(key)).toBe('첫 사용자');
  signIn('second');
  expect(client.getQueryData(key)).toBeUndefined();
  client.setQueryData(key, '둘째 사용자');
  act(() => auth.signOut());
  expect(client.getQueryData(key)).toBeUndefined();
});
