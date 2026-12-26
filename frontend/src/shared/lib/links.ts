/** 서버가 준 주소는 http·https만 링크로 씁니다. */
export function safeExternalUrl(url: string | null | undefined): string | null {
  if (!url) return null;
  try {
    const parsed = new URL(url);
    return ['http:', 'https:'].includes(parsed.protocol) ? parsed.href : null;
  } catch {
    return null;
  }
}

export const kakaoMapSearchUrl = (query: string) =>
  `https://map.kakao.com/link/search/${encodeURIComponent(query)}`;
