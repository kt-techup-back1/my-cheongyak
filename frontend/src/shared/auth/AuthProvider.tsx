import { useQueryClient } from '@tanstack/react-query';
import {
  createContext,
  use,
  useEffect,
  useMemo,
  useSyncExternalStore,
  type ReactNode,
} from 'react';
import type { AccessToken } from '../api/types';
import { endSession, getAccessToken, startSession, subscribeSession } from './session';

interface Auth {
  signedIn: boolean;
  signIn: (token: AccessToken) => void;
  signOut: () => void;
}

const AuthContext = createContext<Auth | null>(null);

/** 화면에는 로그인 여부만 알리고 토큰 값은 넘기지 않습니다. */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const signedIn = useSyncExternalStore(subscribeSession, () => getAccessToken() !== null);

  // 로그인 상태가 바뀌면 이전 사용자의 응답을 화면에 남기지 않습니다.
  useEffect(() => {
    let previous = getAccessToken() !== null;
    return subscribeSession(() => {
      const current = getAccessToken() !== null;
      if (current !== previous) queryClient.clear();
      previous = current;
    });
  }, [queryClient]);

  const auth = useMemo<Auth>(
    () => ({
      signedIn,
      signIn: ({ accessToken }) => startSession(accessToken),
      signOut: endSession,
    }),
    [signedIn],
  );
  return <AuthContext value={auth}>{children}</AuthContext>;
}

export function useAuth(): Auth {
  const auth = use(AuthContext);
  if (!auth) throw new Error('AuthProvider 안에서 사용하세요.');
  return auth;
}
