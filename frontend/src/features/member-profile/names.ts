import type {
  HouseholdMember,
  HousingType,
  OwnedHome,
  Preferences,
  Profile,
  SubscriptionAnswer,
  WinningRecord,
} from '../../shared/api/types';

type Names<T> = Record<Extract<T, string>, string>;

/** 계약에 보기가 늘면 타입 검사가 이름을 빠뜨렸다고 알려 줍니다. */
export const applyingWithNames: Names<Profile['applyingWith']> = {
  ALONE: '본인만',
  SPOUSE: '본인과 배우자 각각',
  FIANCE: '본인과 예비 배우자 각각',
};
export const maritalNames: Names<Profile['maritalStatus']> = {
  SINGLE: '미혼',
  PRE_MARRIED: '혼인 예정',
  MARRIED: '기혼',
  DIVORCED: '이혼',
  WIDOWED: '사별',
};
export const accountNames: Names<NonNullable<SubscriptionAnswer>['type']> = {
  HOUSING_SUBSCRIPTION_SAVINGS: '주택청약종합저축',
  SUBSCRIPTION_DEPOSIT: '청약예금',
  SUBSCRIPTION_INSTALLMENT: '청약부금',
  NONE: '청약통장 없음',
};
export const relationshipNames: Names<HouseholdMember['relationship']> = {
  LINEAL_ASCENDANT: '부모·조부모',
  SPOUSE_LINEAL_ASCENDANT: '배우자의 부모·조부모',
  LINEAL_DESCENDANT: '자녀·손자녀',
  OTHER: '형제자매 등 그 밖의 가족',
};
export const winningNames: Names<WinningRecord['supplyCategory']> = {
  GENERAL_POINT: '일반공급 가점제',
  GENERAL_LOTTERY: '일반공급 추첨제',
  SP_FIRST: '생애최초 특별공급',
  SP_MARRY: '신혼부부 특별공급',
  SP_MULTI: '다자녀 특별공급',
  SP_ELDER: '노부모부양 특별공급',
  SP_NEW: '신생아 특별공급',
  SP_YOUTH: '청년 특별공급',
  SP_ORG: '기관추천 특별공급',
  PUBLIC_RENTAL: '공공임대',
  OTHER: '그 밖의 공급',
};
export const assetNames: Names<OwnedHome['assetKind']> = {
  HOUSE: '주택',
  PRESALE_RIGHT: '분양권',
  OCCUPANCY_RIGHT: '입주권',
};
export const housingKindNames: Names<OwnedHome['housingKind']> = {
  APARTMENT: '아파트',
  DETACHED: '단독주택',
  MULTI_USER: '다중주택',
  MULTI_HOUSEHOLD: '다가구주택',
  ROW_HOUSE: '연립주택',
  MULTI_FAMILY: '다세대주택',
  URBAN_HOUSING: '도시형 생활주택',
  OFFICETEL: '오피스텔',
  OTHER: '그 밖의 주택',
};
export const preferredRegionNames: Names<Preferences['preferredRegions'][number]> = {
  SEOUL: '서울',
  GYEONGGI: '경기',
};
export const housingTypeNames: Partial<Record<HousingType, string>> = {
  PRIVATE_APT: '민영 아파트',
  PUBLIC_SALE: '공공분양',
  HAPPY_RENTAL: '행복주택',
  NATIONAL_RENTAL: '국민임대',
  PURCHASE_RENTAL: '매입임대',
  JEONSE_RENTAL: '전세임대',
  OFFICETEL_URBAN: '오피스텔·도시형 생활주택',
};

export const reconfirmationNames: Names<OwnedHome['reconfirmationResolution']> = {
  KEEP_AS_SOLE_APPLICANT: '나 혼자 가지고 있어요',
  KEEP_AS_JOINT: '함께 가지고 있어요',
  DISPOSED: '이미 처분했어요',
  STILL_UNCERTAIN: '아직 확인하지 못했어요',
};

/**
 * 서비스 지역인 수도권의 시·군·구입니다. 서버의 residence-codes.properties와 같은 행정안전부 법정동 코드이며
 * (config/residence-codes.test.ts가 대조합니다),
 * 구가 있는 경기도 시는 거주 기간을 시 단위로 세므로 시 코드만 씁니다.
 */
export const provinces: Record<string, string> = {
  '11': '서울특별시',
  '41': '경기도',
  '28': '인천광역시',
};
const seoul =
  '11110종로구 11140중구 11170용산구 11200성동구 11215광진구 11230동대문구 11260중랑구 11290성북구 11305강북구 ' +
  '11320도봉구 11350노원구 11380은평구 11410서대문구 11440마포구 11470양천구 11500강서구 11530구로구 11545금천구 ' +
  '11560영등포구 11590동작구 11620관악구 11650서초구 11680강남구 11710송파구 11740강동구';
const gyeonggi =
  '41110수원시 41130성남시 41150의정부시 41170안양시 41190부천시 41210광명시 41220평택시 41250동두천시 41270안산시 ' +
  '41280고양시 41290과천시 41310구리시 41360남양주시 41370오산시 41390시흥시 41410군포시 41430의왕시 41450하남시 ' +
  '41460용인시 41480파주시 41500이천시 41550안성시 41570김포시 41590화성시 41610광주시 41630양주시 41650포천시 ' +
  '41670여주시 41800연천군 41820가평군 41830양평군';
/** 2026-07-01 개편 뒤의 구입니다. */
const incheon =
  '28125제물포구 28155영종구 28177미추홀구 28185연수구 28200남동구 28237부평구 28245계양구 28275서해구 28290검단구 ' +
  '28710강화군 28720옹진군';
const toCities = (list: string) =>
  Object.fromEntries(list.split(' ').map((city) => [city.slice(0, 5), city.slice(5)]));
export const cities: Record<string, Record<string, string>> = {
  '11': toCities(seoul),
  '41': toCities(gyeonggi),
  '28': toCities(incheon),
};
export const cityName = (code: string) => cities[code.slice(0, 2)]?.[code] ?? code;
