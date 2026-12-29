import { useQueryClient } from '@tanstack/react-query';
import {
  createContext,
  use,
  useEffect,
  useMemo,
  useSyncExternalStore,
  type ReactNode,
} from 'react';
import { restoreSession } from '../api/client';
import type { AccessToken } from '../api/types';
import {
  endSession,
  getSessionId,
  getSessionStatus,
  pauseRestore,
  startSession,
  subscribeSession,
  type SessionStatus,
} from './session';

export type { SessionStatus };

interface Auth {
  /** restoring: 새로고침 뒤 로그인을 되살리는 중입니다. */
  status: SessionStatus;
  signedIn: boolean;
  /** 로그인·로그아웃·계정 전환 때 바뀝니다. 화면에 남은 이전 회원의 입력을 버리는 key로 씁니다. */
  session: number;
  signIn: (token: AccessToken) => void;
  signOut: () => void;
}

const AuthContext = createContext<Auth | null>(null);

/** 화면에는 로그인 상태만 알리고 토큰 값은 넘기지 않습니다. */
export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const status = useSyncExternalStore(subscribeSession, getSessionStatus);
  const session = useSyncExternalStore(subscribeSession, getSessionId);

  // 로그인·로그아웃·계정 전환 때 이전 사용자의 응답을 버리고, 열린 화면은 새 상태로 다시 조회합니다.
  // 토큰만 재발급하거나 복원에 실패한 때는 이전 회원의 응답이 없으므로 그대로 둡니다.
  useEffect(() => {
    let previous = { id: getSessionId(), status: getSessionStatus() };
    return subscribeSession(() => {
      const current = { id: getSessionId(), status: getSessionStatus() };
      if (current.id !== previous.id && previous.status !== 'restoring') {
        queryClient.getMutationCache().clear();
        void queryClient.resetQueries();
      }
      previous = current;
    });
  }, [queryClient]);

  useEffect(() => {
    if (getSessionStatus() === 'restoring') restoreSession().catch(pauseRestore);
  }, []);

  const auth = useMemo<Auth>(
    () => ({
      status,
      signedIn: status === 'signedIn',
      session,
      signIn: ({ accessToken }) => startSession(accessToken),
      signOut: endSession,
    }),
    [status, session],
  );
  return <AuthContext value={auth}>{children}</AuthContext>;
}

export function useAuth(): Auth {
  const auth = use(AuthContext);
  if (!auth) throw new Error('AuthProvider 안에서 사용하세요.');
  return auth;
}
