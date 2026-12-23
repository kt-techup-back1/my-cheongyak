/** 전환 전에 화면을 열던 문서 주소입니다. 뒤의 값은 해시가 없을 때 보여주던 화면입니다. */
const documents: Record<string, string> = {
  '/': '/',
  '/prototype-layout': '/',
  '/first-integration': '/explore',
};

/**
 * 해시로 화면을 고르던 예전 주소(/#notice/1024)를 새 주소(/notice/1024)로 바꿉니다.
 * 옮길 필요가 없으면 null입니다. 조각을 다시 인코딩해 다른 사이트 주소(//)로 풀리지 않게 합니다.
 */
export function fromLegacyAddress({ pathname, hash }: { pathname: string; hash: string }) {
  const start = Object.hasOwn(documents, pathname) ? documents[pathname] : undefined;
  if (start === undefined) return null;
  const segments = hash.slice(1).split('/').filter(Boolean);
  let target = start;
  if (segments.length && segments[0] !== 'main') {
    target = segments[0] === 'home' ? '/' : `/${segments.map(encodeSegment).join('/')}`;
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
