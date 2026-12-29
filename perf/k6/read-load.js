// 공고 목록·상세 조회 부하 테스트 스크립트.
// 환경변수:
//   BASE_URL     기본 http://127.0.0.1:24280 (guard.js가 localhost/127.0.0.1만 허용, 24180 차단)
//   VUS          동시 가상 사용자 수 (기본 20)
//   DURATION     측정 시간 (기본 60s)
//   SUMMARY_PATH 요약 JSON 저장 경로 (선택)
import http from 'k6/http';
import { check, fail } from 'k6';
import { Trend, Counter, Rate } from 'k6/metrics';
import { resolveBaseUrl } from './lib/guard.js';

const BASE_URL = resolveBaseUrl();
const VUS = Number(__ENV.VUS || 20);
const DURATION = __ENV.DURATION || '60s';
const SUMMARY_PATH = __ENV.SUMMARY_PATH || '';

const listAllDuration = new Trend('list_all_duration', true);
const listRegionDuration = new Trend('list_region_duration', true);
const listDeepDuration = new Trend('list_deep_duration', true);
const detailDuration = new Trend('detail_duration', true);
const serverErrors = new Counter('read_server_errors');
const bodyCheckPassed = new Rate('read_body_check_passed');

export const options = {
  scenarios: {
    read_mix: {
      executor: 'constant-vus',
      vus: VUS,
      duration: DURATION,
    },
  },
  thresholds: {
    read_server_errors: ['count==0'],
    read_body_check_passed: ['rate>0.99'],
  },
};

export function setup() {
  const ids = [];
  let totalElements = 0;
  for (let p = 0; p < 4; p++) {
    const res = http.get(`${BASE_URL}/api/v1/announcements?page=${p}&size=50`);
    if (res.status !== 200) {
      fail(`setup 목록 조회 실패: page=${p}, status=${res.status}`);
    }
    const body = res.json();
    if (p === 0) {
      totalElements = body.totalElements;
    }
    for (const item of body.items || []) {
      ids.push(item.id);
    }
    if ((body.items || []).length < 50) {
      break;
    }
  }
  if (ids.length === 0) {
    fail('조회할 공고가 없습니다.');
  }
  // 깊은 페이지: 전체의 약 70% 지점
  const maxPage = Math.max(1, Math.floor((totalElements - 1) / 20));
  const deepPage = Math.max(1, Math.floor(maxPage * 0.7));
  return { ids, totalElements, deepPage };
}

export default function (data) {
  const slot = (__VU + __ITER) % 10;

  if (slot < 2) {
    // 20%: 전체 목록 1페이지
    const res = http.get(`${BASE_URL}/api/v1/announcements?page=0&size=20`, {
      tags: { endpoint: 'list_all' },
    });
    listAllDuration.add(res.timings.duration);
    if (res.status >= 500) serverErrors.add(1);
    const ok = check(res, {
      'list_all 200 & items': (r) => {
        if (r.status !== 200) return false;
        const b = r.json();
        return b && Array.isArray(b.items) && b.items.length === 20 && b.totalElements > 0;
      },
    });
    bodyCheckPassed.add(ok);
  } else if (slot < 5) {
    // 30%: 지역 필터 목록 (SEOUL / GYEONGGI 번갈아)
    const region = slot % 2 === 0 ? 'SEOUL' : 'GYEONGGI';
    const res = http.get(`${BASE_URL}/api/v1/announcements?region=${region}&page=0&size=20`, {
      tags: { endpoint: 'list_region' },
    });
    listRegionDuration.add(res.timings.duration);
    if (res.status >= 500) serverErrors.add(1);
    const ok = check(res, {
      'list_region 200 & region match': (r) => {
        if (r.status !== 200) return false;
        const b = r.json();
        return b && Array.isArray(b.items) && b.items.length > 0 && b.items[0].region === region;
      },
    });
    bodyCheckPassed.add(ok);
  } else if (slot < 7) {
    // 20%: 깊은 페이지 목록 (70% 지점)
    const res = http.get(`${BASE_URL}/api/v1/announcements?page=${data.deepPage}&size=20`, {
      tags: { endpoint: 'list_deep' },
    });
    listDeepDuration.add(res.timings.duration);
    if (res.status >= 500) serverErrors.add(1);
    const ok = check(res, {
      'list_deep 200 & items': (r) => {
        if (r.status !== 200) return false;
        const b = r.json();
        return b && Array.isArray(b.items) && b.items.length > 0 && b.page === data.deepPage;
      },
    });
    bodyCheckPassed.add(ok);
  } else {
    // 30%: 공고 상세 (200개 ID 순환)
    const id = data.ids[(__VU * 31 + __ITER) % data.ids.length];
    const res = http.get(`${BASE_URL}/api/v1/announcements/${id}`, {
      tags: { endpoint: 'detail' },
    });
    detailDuration.add(res.timings.duration);
    if (res.status >= 500) serverErrors.add(1);
    const ok = check(res, {
      'detail 200 & id/supplies': (r) => {
        if (r.status !== 200) return false;
        const b = r.json();
        return b && b.id === id && Array.isArray(b.supplies) && b.supplies.length > 0;
      },
    });
    bodyCheckPassed.add(ok);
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
    script: 'read-load.js',
    vus: VUS,
    duration: DURATION,
    http_reqs: pick('http_reqs'),
    http_req_duration: pick('http_req_duration'),
    http_req_failed: pick('http_req_failed'),
    list_all_duration: pick('list_all_duration'),
    list_region_duration: pick('list_region_duration'),
    list_deep_duration: pick('list_deep_duration'),
    detail_duration: pick('detail_duration'),
    read_server_errors: pick('read_server_errors'),
    read_body_check_passed: pick('read_body_check_passed'),
  };
  return {
    [SUMMARY_PATH]: JSON.stringify(compact, null, 2),
  };
}
