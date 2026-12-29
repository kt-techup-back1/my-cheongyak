import type {
  AnnouncementDetail,
  EligibilityResult,
  FacilityCategory,
  MatchItem,
  Schedule,
  SupplyType,
} from '../api/types';

/** 계약에 새 값이 늘어도 화면이 깨지지 않도록, 모르는 값은 원래 코드를 그대로 보여줍니다. */
const lookup =
  <K extends string>(names: Partial<Record<K, string>>) =>
  (code: K): string =>
    names[code] ?? code;

export const regionName: Record<AnnouncementDetail['region'], string> = {
  SEOUL: '서울',
  GYEONGGI: '경기',
};

/** 계약에 공급 유형이 늘면 타입 검사가 이름을 빠뜨렸다고 알려 줍니다. */
const supplyNames: Record<SupplyType, string> = {
  GENERAL: '일반공급',
  INSTITUTION_RECOMMENDATION: '기관추천',
  MULTI_CHILD: '다자녀',
  NEWLYWED: '신혼부부',
  ELDERLY_PARENT_SUPPORT: '노부모부양',
  FIRST_TIME_BUYER: '생애최초',
  NEWBORN: '신생아',
  YOUTH: '청년',
  RELOCATED_INSTITUTION: '이전기관',
  SPECIAL_OTHER: '기타 특별공급',
  RENTAL: '임대',
};
export const supplyName = lookup<SupplyType>(supplyNames);
export const supplyLabels = Object.values(supplyNames);
export const supplyTypeOf = (label: string | undefined) =>
  (Object.keys(supplyNames) as SupplyType[]).find((type) => supplyNames[type] === label);

export const deferralCauseName = lookup<NonNullable<MatchItem['deferralCauses']>[number]>({
  USER_INPUT_MISSING: '내 청약 정보에 답하지 않은 항목이 있습니다.',
  NOTICE_DATA_MISSING: '공고에서 확인하지 못한 정보가 있습니다.',
  RULE_UNVERIFIED: '아직 검증하지 않은 규칙이 있습니다.',
  UNSUPPORTED_SUPPLY: '분석을 지원하지 않는 공급 유형입니다.',
  FUTURE_REFERENCE_DATE: '모집공고일이 아직 오지 않았습니다.',
});

export const scheduleName = lookup<Schedule['type']>({
  RECEIPT: '접수',
  WINNER: '당첨자 발표',
  PRIORITY_1_RECEIPT: '1순위 접수',
  PRIORITY_2_RECEIPT: '2순위 접수',
  SPECIAL_RECEIPT: '특별공급 접수',
  CONTRACT: '계약',
});

export const scheduleAreaName = lookup<NonNullable<Schedule['area']>>({
  LOCAL: '해당지역',
  PROVINCE: '경기지역',
  OTHER_AREA: '기타지역',
});

export const priorityName = lookup<EligibilityResult['priorityGroup']>({
  LOCAL: '해당지역',
  PROVINCE: '경기지역',
  METROPOLITAN_OTHER: '수도권 기타지역',
  UNKNOWN: '확인 불가',
});

export const sourceStatusName = (status: AnnouncementDetail['sourceStatus']) =>
  ({
    ACTIVE: '활성',
    MISSING_UNCONFIRMED: '원천 상태 미확인',
    CANCELED_CONFIRMED: '취소 확인',
  })[status] ?? '상태 미확인';

/** 화면에 보여주는 순서이기도 합니다. */
export const facilityNames: Record<FacilityCategory, string> = {
  SUBWAY: '지하철역',
  BUS_STOP: '버스정류장',
  CONVENIENCE_STORE: '편의점',
  SUPERMARKET: '마트·슈퍼마켓',
  HYPERMARKET: '대형마트',
  MEDICAL: '의료시설',
  CHILDCARE: '어린이집·유치원',
  ELEMENTARY_SCHOOL: '초등학교',
  GYM: '헬스장',
  PARK: '공원',
};
