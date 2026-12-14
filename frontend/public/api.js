export const operations = {
  list: {
    method: 'GET', path: '/api/v1/announcements', title: '공고 목록', action: '공고 탐색 목록 조회',
    outputs: [['items', '공고 목록', 'results'], ['totalElements', '서버 조회 건수', 'count']],
    live: true
  },
  detail: {
    method: 'GET', path: '/api/v1/announcements/{announcementId}', title: '공고 상세', action: '공고 번호 입력 후 상세 조회',
    outputs: [['title', '공고명', 'notice-title'], ['noticeAddress', '공고 주소', 'notice-address'],
      ['schedules', '모집 일정', 'notice-schedule'], ['complexes', '단지·주택형', 'notice-complexes']],
    live: true
  },
  draft: {
    method: 'GET', path: '/api/v1/guest/draft', title: '임시 답변 복원', action: '저장 답변 복원',
    outputs: [['answers', '입력 폼', 'draft-form'], ['expiresAt', '복원 안내', 'draft-status']],
    live: true, private: true
  },
  save: {
    method: 'POST', path: '/api/v1/guest/draft', title: '임시 답변 저장', action: '서비스 모드에서 임시 저장',
    outputs: [['expiresAt', '저장 안내', 'draft-status']], live: true, private: true
  },
  replace: {
    method: 'PUT', path: '/api/v1/guest/draft', title: '임시 답변 수정', action: '저장한 답변을 고쳐 다시 저장',
    outputs: [['expiresAt', '저장 안내', 'draft-status']], live: true, private: true
  },
  remove: {
    method: 'DELETE', path: '/api/v1/guest/draft', title: '임시 답변 삭제', action: '서비스 모드에서 저장한 답변 삭제',
    fields: 'HTTP 204 → 저장 답변 삭제 및 쿠키 만료', live: true, private: true
  },
  eligibility: {
    method: 'POST', path: '/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility', title: '자격 분석',
    action: '공급 유형·주택형 선택 후 분석', outputs: [['checks', '조건별 판정', 'eligibility-result']], live: true, private: true
  },
  map: { method: 'GET', path: '/api/v1/announcements/map', title: '지도', fields: '공고 좌표 → 지도 표시', live: false },
  calendar: { method: 'GET', path: '/api/v1/announcements/calendar', title: '청약 일정', fields: '날짜별 집계 → 일정 목록', live: false },
  finance: { method: 'POST', path: '/api/v1/announcements/{announcementId}/housing-models/{modelId}/finance', title: '필요 자금', fields: '계산 결과 → 자금 요약', live: false },
  dashboard: { method: 'GET', path: '/api/v1/dashboard', title: '내 청약 준비', fields: '대시보드 응답 → 개인 요약', live: false, private: true },
  interests: { method: 'GET', path: '/api/v1/interests', title: '관심 공고', fields: '관심 공고 → 관심 목록', live: false, private: true },
  notifications: { method: 'GET', path: '/api/v1/notifications', title: '맞춤형 알림', fields: '알림 → 알림 목록', live: false, private: true },
  account: { method: 'POST', path: '/api/v1/auth/login', title: '회원 로그인', fields: '인증 결과 → 회원 상태', live: false, private: true }
};

export function createApi(observe) {
  const activeTraces = new Map();
  return async function request(key, { id, supplyId, query, body, signal } = {}) {
    const operation = operations[key];
    if (!operation.live && !operation.probe) throw new Error('아직 연결되지 않은 API입니다.');
    if (['detail', 'eligibility'].includes(key) && !/^\d+$/.test(id)) throw new Error('공고 번호를 확인해 주세요.');
    if (key === 'eligibility' && !/^\d+$/.test(supplyId)) throw new Error('공급 번호를 확인해 주세요.');
    const parameters = new URLSearchParams(query).toString();
    const path = operation.path.replace('{announcementId}', id ?? '').replace('{supplyId}', supplyId ?? '')
      + (parameters ? `?${parameters}` : '');
    const started = performance.now();
    const trace = Symbol(key);
    activeTraces.set(key, trace);
    function report(details) {
      if (activeTraces.get(key) === trace) observe?.(key, { path, ...details });
    }
    report({ state: '요청 중' });
    let status;
    let data;
    function reportOutcome(state) {
      report({
        state, status, ms: performance.now() - started,
        data: operation.private ? '[민감 데이터 숨김]' : data
      });
    }
    try {
      const response = await fetch(path, {
        method: operation.method,
        headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body),
        credentials: 'same-origin',
        cache: 'no-store',
        signal
      });
      status = response.status;
      const text = status === 204 ? '' : await response.text();
      if (text) {
        try {
          data = JSON.parse(text);
        } catch {
          data = null;
        }
      }
      if (!response.ok) {
        throw Object.assign(new Error('서버가 요청을 처리하지 못했습니다.'), { status, code: data?.code });
      }
      reportOutcome('성공');
      return data;
    } catch (error) {
      reportOutcome(error.name === 'AbortError' ? '취소' : '실패');
      throw error;
    }
  };
}
