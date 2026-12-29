import { isSignInEnabled } from '../config/runtime';
import { readPreference, removePreference, writePreference } from '../lib/preferences';

/**
 * Access 토큰을 메모리에만 둡니다. 저장소나 쿠키에 쓰지 않으며, 새로고침하면 사라집니다.
 * Refresh 쿠키는 화면에서 읽을 수 없으므로 "로그인한 적 있음" 표시만 저장해, 비회원이 화면을 열 때마다
 * 재발급을 요청하지 않게 합니다. 이 모듈은 공통 API 클라이언트와 AuthProvider만 사용합니다(dependency-cruiser로 강제).
 */
export type SessionStatus = 'signedOut' | 'restoring' | 'signedIn';

const SIGNED_IN = 'mycheongyak-signed-in';
let accessToken: string | null = null;
let session = 0;
// 가입·로그인을 닫으면 재발급도 막히므로 복원하지 않습니다. 표시는 남겨 다시 열면 이어서 로그인합니다.
let status: SessionStatus =
  isSignInEnabled() && readPreference(SIGNED_IN) ? 'restoring' : 'signedOut';
const listeners = new Set<() => void>();

function update(token: string | null) {
  const next = token === null ? 'signedOut' : 'signedIn';
  const changed = accessToken !== token || status !== next;
  accessToken = token;
  status = next;
  if (changed) for (const listener of listeners) listener();
}

export const getAccessToken = () => accessToken;
export const getSessionStatus = () => status;
/** 로그인·로그아웃할 때마다 바뀝니다. 같은 로그인의 토큰 재발급에는 그대로입니다. */
export const getSessionId = () => session;
export const startSession = (token: string) => {
  session += 1;
  writePreference(SIGNED_IN, 'yes');
  update(token);
};
export const renewSession = (token: string) => {
  writePreference(SIGNED_IN, 'yes');
  update(token);
};
export const endSession = () => {
  session += 1;
  removePreference(SIGNED_IN);
  update(null);
};
/** 서버 장애로 복원하지 못했습니다. 세션이 끝난 것은 아니므로 다음에 열 때 다시 시도합니다. */
export const pauseRestore = () => {
  if (status === 'restoring') update(null);
};

export function subscribeSession(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
