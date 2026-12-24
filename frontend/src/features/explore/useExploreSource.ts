import { useQuery, type QueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { request } from '../../shared/api/client';
import { isNotImplemented, statusOf } from '../../shared/api/errors';
import { useAuth, type SessionStatus } from '../../shared/auth/AuthProvider';
import { isDraftEnabled } from '../../shared/config/runtime';
import { useNoticeSearch } from './search';

/** 공개 목록을 보여주는 이유입니다. */
export type PublicReason =
  | 'no-answers'
  /** 방금 저장했는데도 쿠키가 남지 않은 접속 환경입니다. */
  | 'cookie-blocked'
  | 'expired'
  | 'signed-out'
  | 'unchecked'
  | 'restricted'
  | 'unimplemented';
export type ExploreSource = 'checking' | 'personal' | PublicReason;

const sourceKey = (status: SessionStatus) => ['explore-source', status] as const;

/** 회원이거나 저장한 답변이 있으면 맞춤 추천을, 아니면 공개 목록을 씁니다. 답변을 새로 만들지 않습니다. */
export function useExploreSource() {
  const { status } = useAuth();
  const { takeDraftSaved } = useNoticeSearch();
  const [wasSignedIn, setWasSignedIn] = useState(false);
  if (status === 'signedIn' && !wasSignedIn) setWasSignedIn(true);

  const { data } = useQuery({
    queryKey: sourceKey(status),
    enabled: status !== 'restoring' && isDraftEnabled(),
    queryFn: async ({ signal }): Promise<ExploreSource> => {
      if (status === 'signedIn') return 'personal';
      try {
        // 답변은 화면에 남기지 않고, 추천 요청 한도를 쓰지 않으려고 있는지만 확인합니다.
        await request('draft', { signal });
        takeDraftSaved();
        return 'personal';
      } catch (error) {
        signal.throwIfAborted();
        const justSaved = takeDraftSaved();
        if (statusOf(error) === 404) return justSaved ? 'cookie-blocked' : 'no-answers';
        return statusOf(error) === 403 ? 'restricted' : 'unchecked';
      }
    },
  });
  const source: ExploreSource = isDraftEnabled() ? (data ?? 'checking') : 'no-answers';
  return {
    status,
    source: source === 'no-answers' && wasSignedIn ? ('signed-out' as const) : source,
  };
}

/**
 * 추천을 쓸 수 없다는 응답이면 공개 목록으로 바꿉니다. 화면을 다시 열 때까지 추천을 또 부르지 않습니다.
 * 그 밖의 실패는 공개 목록으로 가리지 않습니다.
 */
export function leavePersonal(client: QueryClient, status: SessionStatus, error: unknown) {
  const code = statusOf(error);
  const reason: PublicReason | undefined = isNotImplemented(error)
    ? 'unimplemented'
    : code === 403
      ? 'restricted'
      : status !== 'signedIn' && (code === 401 || code === 404)
        ? 'expired'
        : undefined;
  if (reason) client.setQueryData<ExploreSource>(sourceKey(status), reason);
}
