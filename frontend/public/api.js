export const operations = {
  list: { method: 'GET', path: '/api/v1/announcements', title: '공고 목록', fields: 'items → 공고 목록, totalElements → 전체 건수', live: false },
  detail: { method: 'GET', path: '/api/v1/announcements/{announcementId}', title: '공고 상세', fields: 'title → 공고명, noticeAddress → 주소, schedules → 일정, complexes → 단지·주택형', live: true },
  draft: { method: 'GET', path: '/api/v1/guest/draft', title: '임시 답변 복원', fields: 'answers → 입력값, expiresAt → 만료 시각', live: true, private: true },
  save: { method: 'POST', path: '/api/v1/guest/draft', title: '임시 답변 저장', fields: 'answers → 저장된 답변, expiresAt → 만료 시각', live: true, private: true },
  eligibility: { method: 'POST', path: '/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility', title: '자격 분석', fields: 'checks → 조건별 판정', live: false },
  map: { method: 'GET', path: '/api/v1/announcements/map', title: '지도', fields: '공고 좌표 → 지도 표시', live: false },
  calendar: { method: 'GET', path: '/api/v1/announcements/calendar', title: '청약 일정', fields: '날짜별 집계 → 일정 목록', live: false },
  finance: { method: 'POST', path: '/api/v1/announcements/{announcementId}/housing-models/{modelId}/finance', title: '필요 자금', fields: '계산 결과 → 자금 요약', live: false },
  dashboard: { method: 'GET', path: '/api/v1/dashboard', title: '내 청약 준비', fields: '대시보드 응답 → 개인 요약', live: false, private: true },
  interests: { method: 'GET', path: '/api/v1/interests', title: '관심 공고', fields: '관심 공고 → 관심 목록', live: false, private: true },
  notifications: { method: 'GET', path: '/api/v1/notifications', title: '맞춤형 알림', fields: '알림 → 알림 목록', live: false, private: true },
  account: { method: 'POST', path: '/api/v1/auth/login', title: '회원 로그인', fields: '인증 결과 → 회원 상태', live: false, private: true }
};

export function createApi(observe) {
  return async function request(key, { id, body, signal } = {}) {
    const operation = operations[key];
    if (!operation.live) throw new Error('아직 연결되지 않은 API입니다.');
    if (key === 'detail' && !/^\d+$/.test(id)) throw new Error('공고 번호를 확인해 주세요.');
    const path = operation.path.replace('{announcementId}', id ?? '');
    const started = performance.now();
    observe?.(key, { path, state: '요청 중' });
    let status;
    let data;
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
      data = await response.json();
      if (!response.ok) {
        throw Object.assign(new Error('서버가 요청을 처리하지 못했습니다.'), { status });
      }
      observe?.(key, { path, state: '성공', status, ms: performance.now() - started, data: operation.private ? '[민감 데이터 숨김]' : data });
      return data;
    } catch (error) {
      observe?.(key, { path, state: error.name === 'AbortError' ? '취소' : '실패', status, ms: performance.now() - started, data: operation.private ? '[민감 데이터 숨김]' : data });
      throw error;
    }
  };
}
