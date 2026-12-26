// 짧은 smoke 테스트: 공고 목록·상세·맞춤 검색의 정상 응답·핵심 필드와 미지원(501) 동작을 검증합니다.
import http from 'k6/http';
import { check, fail } from 'k6';
import { resolveBaseUrl, extractDraftCookie, SYNTHETIC_GUEST_ANSWERS } from './lib/guard.js';

const BASE_URL = resolveBaseUrl();

export const options = {
  vus: 1,
  iterations: 3,
  thresholds: {
    checks: ['rate==1.0'],
  },
};

export function setup() {
  const listRes = http.get(`${BASE_URL}/api/v1/announcements?page=0&size=20`);
  if (listRes.status !== 200) {
    fail(`목록 조회 실패: status=${listRes.status}`);
  }
  const listBody = listRes.json();
  if (!listBody || !Array.isArray(listBody.items) || listBody.items.length === 0) {
    fail('목록에 공고가 없습니다. seed.sql을 먼저 실행하세요.');
  }

  const draftRes = http.post(
    `${BASE_URL}/api/v1/guest/draft`,
    JSON.stringify(SYNTHETIC_GUEST_ANSWERS),
    {
      headers: {
        'Content-Type': 'application/json',
        Origin: BASE_URL,
      },
    }
  );
  if (draftRes.status !== 201) {
    fail(`비회원 답변 생성 실패: status=${draftRes.status}, body=${draftRes.body}`);
  }
  const cookie = extractDraftCookie(draftRes);
  if (!cookie) {
    fail('Set-Cookie에서 mycheongyak_draft 토큰을 찾지 못했습니다.');
  }

  return {
    sampleIds: listBody.items.slice(0, 5).map((item) => item.id),
    totalElements: listBody.totalElements,
    cookie,
  };
}

export default function (data) {
  // 1) 공고 목록 (전체)
  const listAll = http.get(`${BASE_URL}/api/v1/announcements?page=0&size=20`);
  check(listAll, {
    'list_all status 200': (r) => r.status === 200,
    'list_all items non-empty': (r) => {
      const b = r.json();
      return b && Array.isArray(b.items) && b.items.length > 0 && typeof b.totalElements === 'number' && b.totalElements > 0;
    },
  });

  // 2) 공고 목록 (지역 필터: SEOUL)
  const listSeoul = http.get(`${BASE_URL}/api/v1/announcements?region=SEOUL&page=0&size=20`);
  check(listSeoul, {
    'list_seoul status 200': (r) => r.status === 200,
    'list_seoul all SEOUL': (r) => {
      const b = r.json();
      return b && Array.isArray(b.items) && b.items.length > 0 && b.items.every((i) => i.region === 'SEOUL');
    },
  });

  // 3) 공고 목록 (깊은 페이지)
  const deepPage = Math.max(1, Math.min(25, Math.floor(data.totalElements / 40)));
  const listDeep = http.get(`${BASE_URL}/api/v1/announcements?page=${deepPage}&size=20`);
  check(listDeep, {
    'list_deep status 200': (r) => r.status === 200,
    'list_deep items non-empty': (r) => {
      const b = r.json();
      return b && Array.isArray(b.items) && b.items.length > 0;
    },
  });

  // 4) 공고 상세
  const targetId = data.sampleIds[__ITER % data.sampleIds.length];
  const detail = http.get(`${BASE_URL}/api/v1/announcements/${targetId}`);
  check(detail, {
    'detail status 200': (r) => r.status === 200,
    'detail fields valid': (r) => {
      const b = r.json();
      return (
        b &&
        b.id === targetId &&
        Array.isArray(b.supplies) &&
        b.supplies.length > 0 &&
        Array.isArray(b.complexes) &&
        b.complexes.length > 0 &&
        Array.isArray(b.schedules) &&
        b.schedules.length > 0
      );
    },
  });

  // 5) 맞춤 검색 (비회원 답변 포함, CANDIDATE + SEOUL)
  const rec = http.post(
    `${BASE_URL}/api/v1/recommendations`,
    JSON.stringify({ scope: 'CANDIDATE', region: 'SEOUL', page: 0, size: 20 }),
    {
      headers: {
        'Content-Type': 'application/json',
        Origin: BASE_URL,
        Cookie: data.cookie,
      },
    }
  );
  check(rec, {
    'recommend status 200': (r) => r.status === 200,
    'recommend body valid': (r) => {
      const b = r.json();
      return b && Array.isArray(b.items) && typeof b.totalElements === 'number' && b.totalElements > 0;
    },
  });

  // 6) 미지원 필터(districtCode)는 501 확인 (측정 대상에서 제외)
  const rec501 = http.post(
    `${BASE_URL}/api/v1/recommendations`,
    JSON.stringify({ scope: 'ALL', districtCode: '11560', page: 0, size: 20 }),
    {
      headers: {
        'Content-Type': 'application/json',
        Origin: BASE_URL,
        Cookie: data.cookie,
      },
      responseCallback: http.expectedStatuses(501),
    }
  );
  check(rec501, {
    'recommend districtCode is 501': (r) => r.status === 501,
  });
}
