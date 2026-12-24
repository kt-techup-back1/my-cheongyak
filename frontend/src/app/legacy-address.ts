/** 전환 전에 화면을 열던 문서 주소입니다. 뒤의 값은 해시가 없을 때 보여주던 화면입니다. */
const documents: Record<string, string> = {
  '/': '/',
  '/prototype-layout': '/',
  '/first-integration': '/explore',
};

/** 전환 전에 해시로 열던 화면입니다. */
const screens = new Set([
  'explore',
  'calendar',
  'notice',
  'example',
  'analysis',
  'profile',
  'guide',
  'dashboard',
  'account',
  'signup',
  'saved',
]);

interface Address {
  pathname: string;
  hash: string;
}

/**
 * 서버가 메일로 보내는 링크(/#reset-password/{token}, /#verify-email/{token})입니다. 토큰을 경로로 옮기면
 * 서버 접속 기록에 남고 지우면 쓸 수 없으므로, 주소를 바꾸지 않고 MailLinkPage가 해시를 직접 읽습니다.
 */
export const isMailLink = ({ pathname, hash }: Address) =>
  pathname === '/' && /^#(reset-password|verify-email)\//.test(hash);

/**
 * 해시로 화면을 고르던 예전 주소(/#notice/1024)를 새 주소(/notice/1024)로 바꿉니다.
 * 목록에 없는 해시는 값을 버리고 "찾을 수 없음" 화면으로 보냅니다. 옮길 필요가 없으면 null입니다. 조각을 다시 인코딩해 다른 사이트 주소(//)로 풀리지 않게 합니다.
 */
export function fromLegacyAddress({ pathname, hash }: Address) {
  if (isMailLink({ pathname, hash })) return null;
  const start = Object.hasOwn(documents, pathname) ? documents[pathname] : undefined;
  if (start === undefined) return null;
  const segments = hash.slice(1).split('/').filter(Boolean);
  let target = start;
  if (segments.length && segments[0] !== 'main') {
    if (segments[0] === 'home') target = '/';
    else if (screens.has(segments[0] ?? '')) target = `/${segments.map(encodeSegment).join('/')}`;
    else target = '/not-found';
  }
  return target === pathname && !segments.length ? null : target;
}

function encodeSegment(segment: string) {
  try {
    return encodeURIComponent(decodeURIComponent(segment));
  } catch {
    return encodeURIComponent(segment);
  }
}
