// k6 대상 주소 안전 가드: localhost / 127.0.0.1 만 허용하며, 공개 서비스 포트(24180)는 차단합니다.

const FORBIDDEN_PORTS = new Set(['24180']);
const ALLOWED_HOSTS = new Set(['127.0.0.1', 'localhost']);

export function resolveBaseUrl() {
  const raw = (__ENV.BASE_URL || 'http://127.0.0.1:24280').replace(/\/+$/, '');
  const match = raw.match(/^http:\/\/([^:/]+):(\d+)$/);
  if (!match) {
    throw new Error(
      `[guard] 허용되지 않은 BASE_URL 형식입니다: ${raw} (http://127.0.0.1:<port> 또는 http://localhost:<port>만 허용)`
    );
  }
  const host = match[1].toLowerCase();
  const port = match[2];
  if (!ALLOWED_HOSTS.has(host)) {
    throw new Error(`[guard] 원격·공개 주소에는 부하를 줄 수 없습니다: ${raw}`);
  }
  if (FORBIDDEN_PORTS.has(port)) {
    throw new Error(`[guard] 공개 서비스 포트(${port})에는 부하를 줄 수 없습니다: ${raw}`);
  }
  return raw;
}

export function extractDraftCookie(res) {
  const setCookie = res.headers['Set-Cookie'] || res.headers['set-cookie'];
  const list = Array.isArray(setCookie) ? setCookie : setCookie ? [setCookie] : [];
  for (const header of list) {
    const m = header.match(/mycheongyak_draft=([^;]+)/);
    if (m && m[1]) {
      return `mycheongyak_draft=${m[1]}`;
    }
  }
  return null;
}

// fixtures/s03.json의 seoulAtBoundary와 동일한 합성 비회원 답변 (실제 개인정보 없음)
export const SYNTHETIC_GUEST_ANSWERS = {
  birthDate: '1990-01-01',
  residence: {
    current: { sidoCode: '11', sigunguCode: '11560' },
    overseasStayExceeded: 'NO',
    continuousSince: [{ level: 'SIDO', regionCode: '11', since: '2024-11-13' }],
  },
  subscriptionAccount: {
    hasAccount: true,
    type: 'HOUSING_SUBSCRIPTION_SAVINGS',
    qualifyingJoinedOn: '2020-01-01',
    depositWon: 3000000,
  },
  factConfirmationDates: {
    subscriptionConfirmedOn: '2026-11-13',
  },
};
