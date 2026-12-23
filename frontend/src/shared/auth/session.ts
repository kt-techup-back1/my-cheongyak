/**
 * Access 토큰을 메모리에만 둡니다. 저장소나 쿠키에 쓰지 않으며, 새로고침하면 사라집니다.
 * 이 모듈은 공통 API 클라이언트와 AuthProvider만 사용합니다(dependency-cruiser로 강제).
 */
let accessToken: string | null = null;
let session = 0;
const listeners = new Set<() => void>();

function update(token: string | null) {
  accessToken = token;
  for (const listener of listeners) listener();
}

export const getAccessToken = () => accessToken;
/** 로그인·로그아웃할 때마다 바뀝니다. 같은 로그인의 토큰 재발급에는 그대로입니다. */
export const getSessionId = () => session;
export const startSession = (token: string) => {
  session += 1;
  update(token);
};
export const renewSession = (token: string) => update(token);
export const endSession = () => {
  session += 1;
  if (accessToken !== null) update(null);
};

export function subscribeSession(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
