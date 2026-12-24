import type { DiscoveryPage, DiscoveryQuery, MatchItem } from '../shared/api/types';
import notice from './data/notice-1024.json';

/** 표본 공고(1024)를 판단 보류로 돌려주는 가상 추천 결과입니다. 자격은 다시 계산하지 않습니다. */
export const matchItem = (change: Partial<MatchItem> = {}): MatchItem => ({
  id: notice.id,
  title: notice.title,
  region: 'SEOUL',
  noticeDate: notice.noticeDate,
  officialUrl: notice.officialUrl,
  supplyTypes: ['GENERAL', 'NEWLYWED'],
  sourceStatus: 'ACTIVE',
  eligibilityStatus: 'NEEDS_REVIEW',
  analysisState: 'USER_INPUT_NEEDED',
  evaluationBasis: 'CONFIRMED',
  deferralCauses: ['USER_INPUT_MISSING'],
  noticeLifecycleStatus: 'ACTIVE',
  candidateBases: [
    {
      applicantRole: 'SELF',
      supplyId: '2050',
      housingModelId: '3101',
      basisStatus: 'NEEDS_REVIEW',
      rankGroup: null,
      priorityGroup: null,
      assumedCurrentStateGroups: [],
      receiptScheduleIds: [],
    },
  ],
  confirmationItems: [
    {
      supplyId: '2050',
      conditionCode: 'HOUSEHOLDER',
      action: 'USER_INPUT',
      message: '세대주 여부를 입력해 주세요.',
    },
  ],
  livingEnvironmentStatus: 'NOT_EVALUATED',
  matchedFacilityCount: 0,
  averageWalkingSeconds: null,
  ...change,
});

export const matchPage = (
  items: MatchItem[],
  change: Partial<DiscoveryPage> = {},
): DiscoveryPage => ({
  items,
  page: 0,
  size: 20,
  totalElements: items.length,
  map: null,
  walkingEvaluation: null,
  ...change,
});

export function recommend(query: DiscoveryQuery): DiscoveryPage {
  const item = matchItem();
  const found =
    (query.scope === 'ALL' || query.scope === 'CANDIDATE') &&
    item.title.includes(query.keyword ?? '') &&
    (!query.region || query.region === item.region) &&
    (!query.supplyType || item.supplyTypes.includes(query.supplyType));
  return matchPage(found ? [item] : [], { page: query.page ?? 0 });
}
