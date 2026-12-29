import type { MatchItem } from '../../shared/api/types';

type AnalysisState = NonNullable<MatchItem['analysisState']>;

/** 서버가 정한 상태의 이름입니다. 화면에서 자격을 새로 판단하지 않습니다. */
export const analysisStates: Record<
  AnalysisState,
  { label: string; bucket: 'candidate' | 'excluded' | 'review' }
> = {
  ELIGIBLE: { label: '자격 충족', bucket: 'candidate' },
  INELIGIBLE: { label: '자격 미충족', bucket: 'excluded' },
  USER_INPUT_NEEDED: { label: '추가 정보 필요', bucket: 'review' },
  NOTICE_RULE_CHECK_NEEDED: { label: '공고·규칙 확인 필요', bucket: 'review' },
  UNSUPPORTED: { label: '분석 미지원', bucket: 'review' },
};

/** 도보 10분 안의 선호 시설입니다. 확인하지 못한 이유를 "시설 없음"으로 바꾸지 않습니다. */
export function facilityText(item: MatchItem): string {
  switch (item.livingEnvironmentStatus) {
    case 'MET': {
      const seconds = item.averageWalkingSeconds;
      const average = seconds == null ? '' : ` · 평균 약 ${Math.ceil(seconds / 60)}분`;
      return `선호 시설 ${item.matchedFacilityCount}종 도보 10분 이내${average}`;
    }
    case 'NOT_MET':
      return '도보 10분 안에 선호 시설 없음';
    case 'LOCATION_UNCONFIRMED':
      return '단지 위치 미확인 · 생활시설 확인 전';
    case 'ROUTE_FAILED':
      return '생활시설까지의 도보 경로 확인 실패';
    case 'QUOTA_PARTIAL':
      return '생활시설을 일부만 확인';
    default:
      return '생활시설 확인 전';
  }
}

/** 근거가 된 명의·공급·주택형의 분석을 엽니다. 근거가 없으면 분석 화면에서 직접 고릅니다. */
export function analysisPath({ id, candidateBases }: MatchItem): string {
  const bases = candidateBases ?? [];
  const basis = bases.find(({ basisStatus }) => basisStatus === 'ELIGIBLE') ?? bases[0];
  if (!basis) return `/analysis/${id}`;
  const path = ['/analysis', id, basis.supplyId, basis.housingModelId].filter(Boolean).join('/');
  return basis.applicantRole === 'SELF' ? path : `${path}?applicant=SPOUSE`;
}

/** 공급마다 반복되는 같은 안내는 한 번만 보여줍니다. */
export function confirmationsOf({ confirmationItems }: MatchItem) {
  return [
    ...new Map(confirmationItems.map((item) => [`${item.action} ${item.message}`, item])).values(),
  ];
}
