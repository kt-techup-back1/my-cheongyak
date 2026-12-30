import { todayInSeoul } from '../../shared/lib/format';
import type {
  HouseholdMember,
  OwnedHome,
  Profile,
  SubscriptionAnswer,
} from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';

export type Spouse = NonNullable<Profile['spouse']>;
type Marital = Profile['maritalStatus'];

/** 법적 배우자(예비 배우자)가 있는 상태입니다. 본인만 분석해도 배우자 정보를 묻고 보존합니다. */
export const hasPartnerStatus = (status: Marital) =>
  status === 'MARRIED' || status === 'PRE_MARRIED';
const isSingleStatus = (status: Marital) =>
  status === 'SINGLE' || status === 'DIVORCED' || status === 'WIDOWED';
export const analyzesPartner = ({ applyingWith = 'ALONE' }: Profile) => applyingWith !== 'ALONE';
export const asksPartner = (profile: Profile) =>
  hasPartnerStatus(profile.maritalStatus) || analyzesPartner(profile);

/** 저장하면 서버가 배우자 정보를 지우는 변경입니다. 저장하기 전에 사용자에게 확인받습니다. */
export const endsPartner = (base: Profile, draft: Profile) =>
  isSingleStatus(draft.maritalStatus) && base.spouse != null;

const isResolved = ({ reconfirmationResolution: answer }: OwnedHome) =>
  answer != null && answer !== 'STILL_UNCERTAIN';
const isDisposed = (home: OwnedHome) =>
  Boolean(home.ownershipNeedsReconfirmation) && home.reconfirmationResolution === 'DISPOSED';

export const isHomeListed = ({ ownedHomes, householdOwnedHomeCount: count }: Profile) =>
  count === (ownedHomes?.length ?? 0) &&
  !ownedHomes?.some((home) => home.ownershipNeedsReconfirmation && !isResolved(home));

const ascendants = ['LINEAL_ASCENDANT', 'SPOUSE_LINEAL_ASCENDANT'];
export const isAscendant = ({ relationship }: HouseholdMember) => ascendants.includes(relationship);

interface Person {
  ownedHomePreviously?: boolean | null;
  disposedHomeOn?: string | null;
  hasWinningHistory?: boolean | null;
  winningHistory?: Profile['winningHistory'];
  hasDisqualifiedWinCancellation?: boolean | null;
  disqualifiedWonOn?: string | null;
  subscriptionAccount?: SubscriptionAnswer;
}

/** 앞선 답을 "아니요"로 바꿔 숨긴 질문의 옛 답변을 보내지 않습니다. */
function withoutHiddenAnswers<T extends Person>(person: T): T {
  const next: T = { ...person };
  if (next.ownedHomePreviously === false) next.disposedHomeOn = null;
  if (next.hasWinningHistory === false) next.winningHistory = [];
  if (next.disqualifiedWonOn && !next.hasDisqualifiedWinCancellation) next.disqualifiedWonOn = null;
  if (next.subscriptionAccount?.hasAccount === false) {
    next.subscriptionAccount = { hasAccount: false, type: 'NONE' };
  }
  return next;
}

function memberForRequest(member: HouseholdMember): HouseholdMember {
  const next = { ...member };
  const child = next.relationship === 'LINEAL_DESCENDANT';
  if (!child && next.isAdopted != null) next.isAdopted = null;
  if (!next.isAdopted && next.adoptedOn) next.adoptedOn = null;
  if (!next.ownsHomePreviously && next.disposedHomeOn) next.disposedHomeOn = null;
  if (!isAscendant(next) && next.spouseOwnsHome != null) next.spouseOwnsHome = null;
  return next;
}

/**
 * 재확인 표시는 서버만 쓰는 값이라 요청에 넣으면 거절됩니다. 재확인 대기 주택은 고른 처리에 필요한 값만
 * 바꿀 수 있어 나머지는 저장된 그대로 보냅니다.
 */
function homeForRequest(home: OwnedHome, base: Profile): OwnedHome {
  const next = { ...home };
  if (home.ownershipNeedsReconfirmation) {
    const { reconfirmationResolution: answer, reconfirmedDisposedOn } = home;
    const stored = base.ownedHomes?.find(({ homeKey }) => homeKey === home.homeKey);
    if (answer !== 'KEEP_AS_JOINT') Object.assign(next, stored);
    if (answer === 'KEEP_AS_SOLE_APPLICANT') {
      Object.assign(next, { ownerRole: 'APPLICANT', ownerMemberKey: null });
    }
    if (answer !== 'DISPOSED') delete next.reconfirmedDisposedOn;
    else next.reconfirmedDisposedOn = reconfirmedDisposedOn;
  }
  delete next.ownershipNeedsReconfirmation;
  return next;
}

/** 처분을 반영하면 서버가 다시 계산하는 답변입니다. 함께 보내면 서버가 거절합니다. */
const disposalFacts = [
  'ownsHome',
  'ownedHomePreviously',
  'disposedHomeOn',
  'householdOwnedHomeCount',
] as const;

/**
 * 고친 프로필로 전체 교체 요청을 만듭니다. 화면이 묻지 않는 항목과 안정 키는 받은 그대로 돌려보내
 * 저장할 때 지워지지 않게 합니다.
 */
export function toRequest(base: Profile, draft: Profile): Profile {
  const request: Profile = withoutHiddenAnswers({
    ...draft,
    // 화면은 "본인만"을 골라 둔 채로 보여주고, 서버는 가구 확인일에 이 답을 요구합니다.
    applyingWith: draft.applyingWith ?? 'ALONE',
    clientSchemaVersion: 2,
  });
  if (base.revision == null) delete request.revision;
  else request.revision = base.revision;
  // 태아 수를 받지 않는 서버는 이 값이 있으면 저장 전체를 거절합니다.
  if (!isUnbornEnabled()) delete request.unbornChildCount;

  if (request.spouse) {
    request.spouse = withoutHiddenAnswers(request.spouse);
    if (!analyzesPartner(request)) {
      delete request.spouse.hasDisqualifiedWinCancellation;
      delete request.spouse.disqualifiedWonOn;
    }
  }
  if (request.maritalStatus !== 'PRE_MARRIED' && request.marriagePlannedOn) {
    request.marriagePlannedOn = null;
  }

  if (!asksPartner(request) && request.dualIncome != null) request.dualIncome = null;
  request.household = request.household?.map(memberForRequest);

  const ended = isSingleStatus(request.maritalStatus);
  if (ended) delete request.spouse;
  if (endsPartner(base, draft)) request.spouseResetConfirmed = true;

  if (request.ownedHomes) {
    // 지운 세대원과 함께 가진 주택은 서버가 재확인 대상으로 남깁니다.
    const members = new Set(request.household?.map(({ memberKey }) => memberKey));
    request.ownedHomes = request.ownedHomes.filter(
      ({ ownerRole, ownerMemberKey }) =>
        !(ended && ownerRole === 'SPOUSE') && (!ownerMemberKey || members.has(ownerMemberKey)),
    );
  }
  if (request.householdOwnedHomeCount != null) request.ownedHomesComplete = isHomeListed(request);
  if (request.ownedHomes?.some(isDisposed)) {
    for (const name of disposalFacts) delete request[name];
  }
  request.ownedHomes = request.ownedHomes?.map((home) => homeForRequest(home, base));
  return request;
}

function homeProblem(profile: Profile, base: Profile): string | undefined {
  const homes = profile.ownedHomes ?? [];
  for (const [index, home] of homes.entries()) {
    if (!home.ownershipNeedsReconfirmation) continue;
    const name = `주택 ${index + 1}`;
    if (home.reconfirmationResolution === 'DISPOSED' && !home.reconfirmedDisposedOn) {
      return `${name}의 처분일을 적어 주세요.`;
    }
    if (home.reconfirmationResolution !== 'KEEP_AS_JOINT') continue;
    const withPartner =
      home.ownerRole === 'JOINT_APPLICANT_SPOUSE' && hasPartnerStatus(profile.maritalStatus);
    if (!withPartner && !(home.ownerRole === 'JOINT_WITH_HOUSEHOLD' && home.ownerMemberKey)) {
      return `${name}의 공동 소유자를 골라 주세요.`;
    }
    if (home.ownershipSharePercent == null || home.hasDifferingCoOwnerTerms == null) {
      return `${name}의 내 지분과 공동 소유 조건에 답해 주세요.`;
    }
  }
  if (homes.some(isDisposed) && disposalFacts.some((name) => profile[name] !== base[name])) {
    return '재확인한 주택의 처분을 먼저 저장한 뒤, 주택 소유 여부와 주택 수는 다시 열어 고쳐 주세요.';
  }
  return undefined;
}

/** 처분은 서버가 주택 답변을 다시 계산하므로, 결과를 보기 전에 확인일을 남길 수 없습니다. */
export const awaitsDisposal = (profile: Profile) => profile.ownedHomes?.some(isDisposed) ?? false;

export const isFutureDate = (date: string | null | undefined) =>
  date != null && date > todayInSeoul();

/** 항목 하나만 고쳐도 전체를 보내므로, 다른 화면에 저장된 미래 생년월일도 저장을 막습니다. */
function birthDateProblem({ birthDate, household, maritalStatus, spouse }: Profile) {
  const member = household?.findIndex((person) => isFutureDate(person.birthDate)) ?? -1;
  const place = isFutureDate(birthDate)
    ? '기본 정보의 생년월일'
    : member >= 0
      ? `가구 정보의 가족 ${member + 1} 생년월일`
      : isFutureDate(spouse?.birthDate) && !isSingleStatus(maritalStatus)
        ? '배우자 정보의 생년월일'
        : undefined;
  return place && `${place}이 오늘보다 뒤입니다. 먼저 고치거나 비운 뒤 저장해 주세요.`;
}

/** 서버가 거절할 조합을 저장하기 전에 알려 줍니다. */
export function profileProblem(profile: Profile, base: Profile = {}): string | undefined {
  const { maritalStatus: status, applyingWith = 'ALONE', spouse } = profile;
  if (applyingWith !== 'ALONE' && isSingleStatus(status)) {
    return '배우자와 함께 분석하려면 혼인 상태를 기혼이나 혼인 예정으로 골라 주세요.';
  }
  if (applyingWith === 'SPOUSE' && status === 'PRE_MARRIED') {
    return '혼인 예정이라면 "본인과 예비 배우자"를 골라 주세요.';
  }
  if (applyingWith === 'FIANCE' && status === 'MARRIED') {
    return '기혼이라면 "본인과 배우자"를 골라 주세요.';
  }
  if (applyingWith === 'ALONE' && spouse && status == null) {
    return '저장한 배우자 정보가 있습니다. 혼인 상태를 골라 주세요.';
  }
  const inOrder = [profile.residence, spouse?.residence].every((residence) => {
    const since = (level: string) =>
      residence?.continuousSince?.find((period) => period.level === level)?.since;
    const [province, city] = [since('SIDO'), since('HOUSING_AREA')];
    return !province || !city || city >= province;
  });
  if (!inOrder) return '시·군·구 거주 시작일은 시·도 거주 시작일보다 빠를 수 없습니다.';
  return birthDateProblem(profile) ?? homeProblem(profile, base);
}

export const confirmationGroups = {
  subscription: 'subscriptionConfirmedOn',
  household: 'householdConfirmedOn',
  housing: 'housingConfirmedOn',
  income: 'incomeAssetConfirmedOn',
} as const;
export type ConfirmationGroup = keyof typeof confirmationGroups;

type Requirement = [label: string, answer: unknown];

function subscriptionRequirements(profile: Profile): Requirement[] {
  const { subscriptionAccount: account, residence } = profile;
  const required: Requirement[] = [
    ['시·도', residence?.current?.sidoCode],
    ['시·군·구', residence?.current?.sigunguCode],
    ['청약통장 종류', account?.hasAccount],
  ];
  if (['11', '41'].includes(residence?.current?.sidoCode ?? '')) {
    required.push(['거주 시작일', residence?.continuousSince?.[0]?.since]);
  }
  if (residence?.overseasStayExceeded === 'YES') {
    required.push(
      ['해외 체류 사유', residence.overseasStayBusinessExempt],
      ['현재 국내 체류', residence.currentlyInKorea],
    );
  }
  if (account?.hasAccount) {
    required.push(['통장 가입일', account.openedOn]);
    if (account.type === 'SUBSCRIPTION_DEPOSIT') required.push(['예치금', account.depositWon]);
    else {
      required.push(
        ['인정 납입 회차', account.recognizedPaymentCount],
        ['인정 납입 금액', account.recognizedPaymentWon],
      );
    }
  }
  return required;
}

function householdRequirements(profile: Profile): Requirement[] {
  const { household = [], maritalStatus, spouse } = profile;
  const required: Requirement[] = [
    ['혼인 상태', maritalStatus],
    ['세대원 수', profile.householdSize],
    ['자녀 수', profile.childCount],
    ['가족 목록을 모두 적었는지', profile.householdMembersComplete],
    ...(household ?? []).flatMap((member, index): Requirement[] => [
      [`가족 ${index + 1}의 생년월일`, member.birthDate],
      [`가족 ${index + 1}의 같은 등본 여부`, member.sameResidentRegister],
    ]),
  ];
  if (maritalStatus === 'PRE_MARRIED') required.push(['혼인 예정일', profile.marriagePlannedOn]);
  if (maritalStatus === 'MARRIED') {
    required.push(
      ['배우자 정보의 혼인신고일', spouse?.marriedOn],
      ['배우자 정보의 같은 등본 여부', spouse?.sameResidentRegisterAsApplicant],
    );
  }
  return required;
}

function housingRequirements(profile: Profile): Requirement[] {
  const required: Requirement[] = [
    ['현재 주택 소유', profile.ownsHome],
    ['과거 주택 소유', profile.ownedHomePreviously],
    ['당첨 이력', profile.hasWinningHistory],
    ['세대가 가진 주택 수', profile.householdOwnedHomeCount],
  ];
  if (profile.ownedHomePreviously) required.push(['주택 처분일', profile.disposedHomeOn]);
  if (profile.hasWinningHistory) required.push(['당첨 내역', profile.winningHistory?.[0]]);
  if (profile.ownsHome) required.push(['보유 주택', profile.ownedHomes?.[0]]);
  profile.ownedHomes?.forEach(({ assetKind, housingKind }, index) =>
    required.push(
      [`주택 ${index + 1}의 형태`, assetKind],
      [`주택 ${index + 1}의 유형`, housingKind],
    ),
  );
  return required;
}

function incomeRequirements(profile: Profile): Requirement[] {
  const dates = profile.factConfirmationDates;
  const required: Requirement[] = [
    ['가구 월평균 소득', profile.monthlyHouseholdIncomeWon],
    ['총자산', profile.householdAssetsWon],
    ['부동산 자산', profile.realEstateAssetsWon],
    ['자동차 가액', profile.carValueWon],
    ['소득 기준연도', dates?.incomeReferenceYear],
    ['자산 기준연도', dates?.assetReferenceYear],
  ];
  if (profile.applyingWith === 'SPOUSE') required.push(['맞벌이 여부', profile.dualIncome]);
  if (profile.dualIncome && asksPartner(profile)) {
    required.push(['배우자 정보의 월평균 소득', profile.spouse?.monthlyIncomeWon]);
  }
  return required;
}

const requirements: Record<ConfirmationGroup, (profile: Profile) => Requirement[]> = {
  subscription: subscriptionRequirements,
  household: householdRequirements,
  housing: housingRequirements,
  income: incomeRequirements,
};

/** 서버는 묶음의 사실을 모두 확인한 요청에서만 새 확인일을 받습니다. 빠진 항목의 이름을 돌려줍니다. */
export const missingForConfirmation = (group: ConfirmationGroup, profile: Profile): string[] =>
  requirements[group](profile)
    .filter(([, answer]) => answer == null || answer === '')
    .map(([label]) => label);

export { todayInSeoul };
