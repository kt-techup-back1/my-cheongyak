/**
 * Access 토큰을 메모리에만 둡니다. 저장소나 쿠키에 쓰지 않으며, 새로고침하면 사라집니다.
 * 이 모듈은 공통 API 클라이언트와 AuthProvider만 사용합니다(dependency-cruiser로 강제).
 */
let accessToken: string | null = null;
let version = 0;
const listeners = new Set<() => void>();

function update(token: string | null) {
  accessToken = token;
  version += 1;
  for (const listener of listeners) listener();
}

export const getAccessToken = () => accessToken;
/** 재발급을 기다리는 사이 로그인·로그아웃으로 세션이 바뀌었는지 확인할 때 씁니다. */
export const getSessionVersion = () => version;
export const startSession = (token: string) => update(token);
export const endSession = () => {
  if (accessToken !== null) update(null);
  else version += 1;
};

export function subscribeSession(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
