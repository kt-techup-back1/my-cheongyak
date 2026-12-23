import { facilityNames } from '../../shared/domain/labels';
import type { Preferences, Profile, Residence, SubscriptionAnswer } from '../../shared/api/types';
import { asksPartner, type Spouse } from './model';
import {
  accountNames,
  applyingWithNames,
  cityName,
  housingTypeNames,
  maritalNames,
  preferredRegionNames,
  provinces,
} from './names';
import type { ProfileSection } from './sections';

/** 값이 없으면 undefined입니다. 0이나 "아니요"는 사용자가 답한 값이므로 그대로 보여줍니다. */
export type Row = [label: string, value: string | undefined];

const number = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 4 });
const won = (value: number | null | undefined) =>
  value == null ? undefined : `${number.format(value / 10_000)}만 원`;
const count = (value: number | null | undefined, unit: string) =>
  value == null ? undefined : `${number.format(value)}${unit}`;
const yesNo = (value: boolean | null | undefined, yes = '예', no = '아니요') =>
  value == null ? undefined : value ? yes : no;
const named = <K extends string>(names: Partial<Record<K, string>>, code: K | null | undefined) =>
  code == null ? undefined : (names[code] ?? code);

function residenceRows(residence: Residence | undefined): Row[] {
  const { sidoCode, sigunguCode } = residence?.current ?? {};
  const place = [named(provinces, sidoCode), sigunguCode && cityName(sigunguCode)];
  const since = residence?.continuousSince?.find(({ level }) => level === 'SIDO')?.since;
  return [
    ['사는 곳', place.filter(Boolean).join(' ') || undefined],
    ['거주 시작일', since ?? undefined],
    ['해외 장기 체류', named({ YES: '해당', NO: '해당 없음' }, residence?.overseasStayExceeded)],
  ];
}

function accountRows(account: SubscriptionAnswer | undefined): Row[] {
  const type = account?.hasAccount === false ? 'NONE' : account?.type;
  const rows: Row[] = [['청약통장', named(accountNames, type)]];
  if (type && type !== 'NONE') {
    rows.push(
      ['통장 가입일', account?.openedOn ?? account?.qualifyingJoinedOn ?? undefined],
      ['예치금', won(account?.depositWon)],
    );
  }
  return rows;
}

const homeRows = (person: Profile | Spouse | null | undefined): Row[] => [
  ['현재 주택 소유', yesNo(person?.ownsHome, '있음', '없음')],
  ['과거 주택 소유', yesNo(person?.ownedHomePreviously, '있음', '없음')],
  ['당첨 이력', yesNo(person?.hasWinningHistory, '있음', '없음')],
];

export const describeProfile = (profile: Profile): Record<ProfileSection, Row[]> => ({
  basic: [
    ['생년월일', profile.birthDate ?? undefined],
    ['세대주', yesNo(profile.isHouseholder)],
    ...residenceRows(profile.residence),
    ...accountRows(profile.subscriptionAccount),
  ],
  household: [
    ['분석 명의', applyingWithNames[profile.applyingWith ?? 'ALONE']],
    ['혼인 상태', named(maritalNames, profile.maritalStatus)],
    ['세대원 수', count(profile.householdSize, '명')],
    ['자녀 수', count(profile.childCount, '명')],
    [
      '등본의 가족',
      profile.household?.length || profile.householdMembersComplete
        ? count(profile.household?.length ?? 0, '명')
        : undefined,
    ],
  ],
  spouse: asksPartner(profile)
    ? [
        ['혼인신고일', profile.spouse?.marriedOn ?? undefined],
        ...homeRows(profile.spouse),
        ...accountRows(profile.spouse?.subscriptionAccount),
      ]
    : [],
  housing: [
    ...homeRows(profile),
    ['세대가 가진 주택', count(profile.householdOwnedHomeCount, '채')],
  ],
  income: [
    ['가구 월평균 소득', won(profile.monthlyHouseholdIncomeWon)],
    ['총자산', won(profile.householdAssetsWon)],
    ['부동산 자산', won(profile.realEstateAssetsWon)],
    ['자동차 가액', won(profile.carValueWon)],
    ['5년 소득세 납부', yesNo(profile.paidIncomeTaxForFiveYears)],
  ],
});

const list = <K extends string>(names: Partial<Record<K, string>>, codes: K[] | undefined) =>
  codes?.map((code) => names[code] ?? code).join(', ') || undefined;
export const describePreferences = (preferences: Preferences): Row[] => [
  ['희망 지역', list(preferredRegionNames, preferences.preferredRegions)],
  ['주택 유형', list(housingTypeNames, preferences.preferredHousingTypes)],
  ['생활시설', list(facilityNames, preferences.facilityCategories)],
];

export interface Change {
  label: string;
  before: string;
  /** 없으면 지워집니다. */
  after: string | undefined;
}

/** 프로필을 통째로 바꿀 때 달라지는 항목입니다. 새로 채워지는 항목은 잃는 것이 없어 빼놓습니다. */
export function findLosses(before: Profile, after: Profile): Change[] {
  const [old, next] = [describeProfile(before), describeProfile(after)];
  return (Object.keys(old) as ProfileSection[]).flatMap((section) =>
    old[section].flatMap(([label, value]) => {
      const replaced = next[section].find(([name]) => name === label)?.[1];
      if (value === undefined || value === replaced) return [];
      return [
        { label: section === 'spouse' ? `배우자 ${label}` : label, before: value, after: replaced },
      ];
    }),
  );
}
