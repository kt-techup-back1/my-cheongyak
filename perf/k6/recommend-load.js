// 맞춤 검색(POST /api/v1/recommendations) 부하 테스트 스크립트.
// 동시 처리 상한(max-concurrent-analyses, 기본 3)에 의한 429 응답을 서버 오류(5xx)와 분리해 집계합니다.
// 환경변수:
//   BASE_URL     기본 http://127.0.0.1:24280
//   VUS          동시 가상 사용자 수 (기본 3: 상한 내 측정 / 6 등: 상한 초과 측정)
//   DURATION     측정 시간 (기본 60s)
//   QUERY_MODE   mixed(기본: ALL+CANDIDATE+지역 혼합) | candidate_seoul | all_unfiltered
//   SUMMARY_PATH 요약 JSON 저장 경로 (선택)
import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend, Counter, Rate } from 'k6/metrics';
import { resolveBaseUrl, extractDraftCookie, SYNTHETIC_GUEST_ANSWERS } from './lib/guard.js';

const BASE_URL = resolveBaseUrl();
const VUS = Number(__ENV.VUS || 3);
const DURATION = __ENV.DURATION || '60s';
const QUERY_MODE = __ENV.QUERY_MODE || 'mixed';
const SUMMARY_PATH = __ENV.SUMMARY_PATH || '';

// 200과 429(동시 처리 상한)는 예상 가능한 응답으로 두고, 아래 전용 카운터로 명확히 분리 집계합니다.
http.setResponseCallback(http.expectedStatuses(200, 429));

const okDuration = new Trend('recommend_ok_duration', true);
const throttledDuration = new Trend('recommend_throttled_duration', true);
const okCount = new Counter('recommend_ok_200');
const throttledCount = new Counter('recommend_throttled_429');
const serverErrorCount = new Counter('recommend_server_error_5xx');
const otherErrorCount = new Counter('recommend_other_error');
const bodyCheckPassed = new Rate('recommend_body_check_passed');

export const options = {
  scenarios: {
    recommend: {
      executor: 'constant-vus',
      vus: VUS,
      duration: DURATION,
    },
  },
  thresholds: {
    recommend_server_error_5xx: ['count==0'],
    recommend_other_error: ['count==0'],
  },
};

export function setup() {
  const res = http.post(
    `${BASE_URL}/api/v1/guest/draft`,
    JSON.stringify(SYNTHETIC_GUEST_ANSWERS),
    {
      headers: {
        'Content-Type': 'application/json',
        Origin: BASE_URL,
      },
      responseCallback: http.expectedStatuses(201),
    }
  );
  if (res.status !== 201) {
    fail(`비회원 답변 생성 실패: status=${res.status}, body=${res.body}`);
  }
  const cookie = extractDraftCookie(res);
  if (!cookie) {
    fail('mycheongyak_draft 쿠키를 추출하지 못했습니다.');
  }
  return { cookie };
}

function buildPayload(iter, vu) {
  if (QUERY_MODE === 'candidate_seoul') {
    return { scope: 'CANDIDATE', region: 'SEOUL', page: 0, size: 20 };
  }
  if (QUERY_MODE === 'all_unfiltered') {
    return { scope: 'ALL', page: 0, size: 20 };
  }
  const slot = (vu + iter) % 4;
  if (slot === 0) return { scope: 'CANDIDATE', region: 'SEOUL', page: 0, size: 20 };
  if (slot === 1) return { scope: 'CANDIDATE', region: 'GYEONGGI', page: 0, size: 20 };
  if (slot === 2) return { scope: 'CANDIDATE', housingType: 'PRIVATE_APT', page: 0, size: 20 };
  return { scope: 'ALL', region: 'SEOUL', minExclusiveAreaM2: 59, maxExclusiveAreaM2: 85, page: 0, size: 20 };
}

export default function (data) {
  const payload = buildPayload(__ITER, __VU);
  const res = http.post(`${BASE_URL}/api/v1/recommendations`, JSON.stringify(payload), {
    headers: {
      'Content-Type': 'application/json',
      Origin: BASE_URL,
      Cookie: data.cookie,
    },
    tags: { endpoint: 'recommendations', query_mode: QUERY_MODE },
    timeout: '30s',
  });

  if (res.status === 200) {
    okCount.add(1);
    okDuration.add(res.timings.duration);
    const valid = check(res, {
      'recommend 200 body valid': (r) => {
        const b = r.json();
        return b && Array.isArray(b.items) && typeof b.totalElements === 'number' && b.page === 0;
      },
    });
    bodyCheckPassed.add(valid);
  } else if (res.status === 429) {
    throttledCount.add(1);
    throttledDuration.add(res.timings.duration);
    check(res, {
      'recommend 429 has Retry-After': (r) => Boolean(r.headers['Retry-After'] || r.headers['retry-after']),
    });
  } else if (res.status >= 500 || res.status === 0) {
    serverErrorCount.add(1);
  } else {
    otherErrorCount.add(1);
  }
}

export function handleSummary(data) {
  if (!SUMMARY_PATH) {
    return {};
  }
  const pick = (name) => {
    const m = data.metrics[name];
    return m ? m.values : null;
  };
  const compact = {
    script: 'recommend-load.js',
    vus: VUS,
    duration: DURATION,
    query_mode: QUERY_MODE,
    http_reqs: pick('http_reqs'),
    recommend_ok_200: pick('recommend_ok_200'),
    recommend_throttled_429: pick('recommend_throttled_429'),
    recommend_server_error_5xx: pick('recommend_server_error_5xx'),
    recommend_other_error: pick('recommend_other_error'),
    recommend_ok_duration: pick('recommend_ok_duration'),
    recommend_throttled_duration: pick('recommend_throttled_duration'),
    recommend_body_check_passed: pick('recommend_body_check_passed'),
  };
  return {
    [SUMMARY_PATH]: JSON.stringify(compact, null, 2),
  };
}
