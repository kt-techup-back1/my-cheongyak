import { endpoints } from '../../shared/api/endpoints';
import type { InspectionKey } from '../../shared/inspection/port';

interface Item {
  title: string;
  method: string;
  path: string;
  live: boolean;
  private: boolean;
  action?: string;
  /** 응답 필드, 화면 이름, 화면 요소 id */
  outputs?: [field: string, label: string, elementId: string][];
  fields?: string;
}

const live = (
  key: keyof typeof endpoints,
  item: Pick<Item, 'title' | 'action' | 'outputs' | 'fields'>,
): Item => ({
  ...endpoints[key],
  path: `/api/v1${endpoints[key].path}`,
  live: true,
  ...item,
});
const planned = (
  method: string,
  path: string,
  title: string,
  fields: string,
  isPrivate = false,
): Item => ({
  method,
  path: `/api/v1${path}`,
  title,
  fields,
  live: false,
  private: isPrivate,
});

/** 화면 동작과 API의 대응표입니다. 새 API를 연결하면 planned를 live로 바꿉니다. */
export const catalog: Record<InspectionKey, Item> = {
  list: live('list', {
    title: '공고 목록',
    action: '공고 탐색 목록 조회',
    outputs: [
      ['items', '공고 목록', 'results'],
      ['totalElements', '서버 조회 건수', 'count'],
    ],
  }),
  mapSummary: live('mapSummary', {
    title: '지역별 공고 수',
    action: '지도를 멀리서 보기',
    outputs: [['regions', '지역 말풍선', 'variant-map']],
  }),
  detail: live('detail', {
    title: '공고 상세',
    action: '공고 번호 입력 후 상세 조회',
    outputs: [
      ['title', '공고명', 'notice-title'],
      ['noticeAddress', '공고 주소', 'notice-address'],
      ['schedules', '모집 일정', 'notice-schedule'],
      ['complexes', '단지·주택형', 'notice-complexes'],
    ],
  }),
  draft: live('draft', {
    title: '임시 답변 복원',
    action: '저장 답변 복원',
    outputs: [
      ['answers', '입력 폼', 'draft-form'],
      ['expiresAt', '복원 안내', 'draft-status'],
    ],
  }),
  save: live('save', {
    title: '임시 답변 저장',
    action: '서비스 모드에서 임시 저장',
    outputs: [['expiresAt', '저장 안내', 'draft-status']],
  }),
  replace: live('replace', {
    title: '임시 답변 수정',
    action: '저장한 답변을 고쳐 다시 저장',
    outputs: [['expiresAt', '저장 안내', 'draft-status']],
  }),
  remove: live('remove', {
    title: '임시 답변 삭제',
    action: '서비스 모드에서 저장한 답변 삭제',
    fields: 'HTTP 204 → 저장 답변 삭제 및 쿠키 만료',
  }),
  eligibility: live('eligibility', {
    title: '자격 분석',
    action: '공급 유형·주택형 선택 후 분석',
    outputs: [['checks', '조건별 판정', 'eligibility-result']],
  }),
  recommendations: live('recommendations', {
    title: '맞춤 추천',
    action: '회원이거나 답변을 저장한 뒤 공고 탐색',
    outputs: [
      ['items', '공고 목록', 'results'],
      ['totalElements', '서버 조회 건수', 'count'],
    ],
  }),
  signUp: live('signUp', {
    title: '이메일 가입',
    action: '회원가입 화면에서 가입',
    fields: 'HTTP 201 → 바로 로그인',
  }),
  login: live('login', {
    title: '이메일 로그인',
    action: '로그인 화면에서 로그인',
    fields: 'accessToken → 메모리의 로그인 상태(화면에 표시하지 않음)',
  }),
  logout: live('logout', {
    title: '로그아웃',
    action: '내 계정에서 로그아웃',
    fields: 'HTTP 204 → 로그인 화면',
  }),
  requestPasswordReset: live('requestPasswordReset', {
    title: '비밀번호 재설정 메일',
    action: '비밀번호 재설정 화면에서 메일 받기',
    fields: 'HTTP 202 → 가입 여부와 무관한 접수 안내',
  }),
  confirmPasswordReset: live('confirmPasswordReset', {
    title: '비밀번호 재설정',
    action: '메일 링크에서 새 비밀번호 저장',
    fields: 'HTTP 204 → 로그인 화면',
  }),
  requestEmailVerification: live('requestEmailVerification', {
    title: '이메일 확인 메일',
    action: '내 계정에서 확인 메일 받기',
    fields: 'HTTP 202 → 접수 안내',
  }),
  confirmEmailVerification: live('confirmEmailVerification', {
    title: '이메일 확인',
    action: '메일 링크에서 확인',
    fields: 'HTTP 204 → 확인 완료 안내',
  }),
  profile: live('profile', {
    title: '회원 청약 정보',
    action: '내 청약 정보 열기',
    fields: '저장한 답변 → 항목별 요약(값은 패널에 표시하지 않음)',
  }),
  replaceProfile: live('replaceProfile', {
    title: '회원 청약 정보 저장',
    action: '항목을 고치고 저장',
    fields: 'revision → 다음 저장의 버전 확인',
  }),
  importDraft: live('importDraft', {
    title: '비회원 답변 가져오기',
    action: '저장에 동의하고 가져오기',
    fields: 'HTTP 200 → 회원 청약 정보, 409 → 교체 확인',
  }),
  preferences: live('preferences', {
    title: '선호 조회',
    action: '내 청약 정보 열기',
    fields: '희망 지역·주택 유형·생활시설 → 선호 요약',
  }),
  replacePreferences: live('replacePreferences', {
    title: '선호 저장',
    action: '선호를 고르고 저장',
    fields: '저장한 선호 → 선호 요약',
  }),
  interests: live('interests', {
    title: '관심 공고',
    action: '관심 공고 열기',
    fields: '공고 번호·신청 기록 → 관심 목록',
  }),
  saveInterest: live('saveInterest', {
    title: '관심 공고 저장',
    action: '공고 상세에서 즐겨찾기나 신청 기록 변경',
    fields: '저장한 상태 → 즐겨찾기 버튼과 신청 기록',
  }),
  removeInterest: live('removeInterest', {
    title: '즐겨찾기 해제',
    action: '즐겨찾기 해제(신청 기록은 유지)',
    fields: 'HTTP 204 → 즐겨찾기 버튼',
  }),
  facilities: live('facilities', {
    title: '주변 시설',
    action: '공고 상세 열기',
    fields: 'items → 종류별 시설(직선거리 1km까지)',
  }),
  walkingRoute: live('walkingRoute', {
    title: '도보 시간',
    action: '시설의 도보 시간 확인',
    fields: 'evaluationState → 10분 이내·초과·확인 불가 안내',
  }),
  map: planned('GET', '/announcements/map', '지도', '공고 좌표 → 지도 표시'),
  calendar: planned('GET', '/announcements/calendar', '청약 일정', '날짜별 집계 → 일정 목록'),
  finance: planned(
    'POST',
    '/announcements/{announcementId}/housing-models/{modelId}/finance',
    '필요 자금',
    '계산 결과 → 자금 요약',
  ),
  dashboard: planned('GET', '/dashboard', '내 청약 준비', '대시보드 응답 → 개인 요약', true),
  notifications: planned('GET', '/notifications', '맞춤형 알림', '알림 → 알림 목록', true),
};
