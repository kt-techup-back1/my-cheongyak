import { expect, it } from 'vitest';
import type { Profile } from '../../shared/api/types';
import {
  endsPartner,
  missingForConfirmation,
  profileProblem,
  toRequest,
  todayInSeoul,
} from './model';

const married: Profile = {
  revision: 3,
  applyingWith: 'ALONE',
  maritalStatus: 'MARRIED',
  ownsHome: false,
  youthStatus: 'EMPLOYED',
  spouse: { marriedOn: '2020-05-01', ownsHome: false, subscriptionAccount: { hasAccount: true } },
  household: [{ memberKey: 'm1', relationship: 'LINEAL_DESCENDANT', birthDate: '2022-01-01' }],
  ownedHomes: [],
};
const home = (extra: object) => ({
  homeKey: 'h1',
  ownerRole: 'APPLICANT' as const,
  ownershipNeedsReconfirmation: false,
  ...extra,
});

it('고치지 않은 확장 정보와 키를 그대로 돌려보내고 버전을 붙인다', () => {
  const request = toRequest(married, { ...married, birthDate: '1990-01-01' });
  expect(request).toMatchObject({
    revision: 3,
    clientSchemaVersion: 2,
    birthDate: '1990-01-01',
    youthStatus: 'EMPLOYED',
    spouse: married.spouse,
    household: married.household,
  });
  expect(request).not.toHaveProperty('spouseResetConfirmed');
});

it('처음 저장할 때는 버전을 보내지 않는다', () => {
  expect(toRequest({}, { birthDate: '1990-01-01' })).not.toHaveProperty('revision');
});

it('서버만 쓰는 재확인 표시는 빼고, 재확인 대기 주택은 항상 함께 보낸다', () => {
  const pending = home({ ownershipNeedsReconfirmation: true, ownerRole: 'JOINT_APPLICANT_SPOUSE' });
  const { ownedHomes, ownedHomesComplete } = toRequest(
    {},
    { ownedHomes: [pending], householdOwnedHomeCount: 1 },
  );
  expect(ownedHomes).toEqual([{ homeKey: 'h1', ownerRole: 'JOINT_APPLICANT_SPOUSE' }]);
  expect(ownedHomesComplete).toBe(false);
});

it('주택 수와 목록이 맞을 때만 목록을 다 적은 것으로 보낸다', () => {
  const complete = (householdOwnedHomeCount: number | null, homes: object[]) =>
    toRequest({}, { householdOwnedHomeCount, ownedHomes: homes.map(home) }).ownedHomesComplete;
  expect(complete(0, [])).toBe(true);
  expect(complete(1, [{}])).toBe(true);
  expect(complete(2, [{}])).toBe(false);
  expect(complete(null, [])).toBeUndefined();
});

it('"아니요"로 바꾼 답변에 딸린 날짜와 이력은 보내지 않는다', () => {
  expect(
    toRequest(
      {},
      {
        ownedHomePreviously: false,
        disposedHomeOn: '2020-01-01',
        hasWinningHistory: false,
        winningHistory: [{ wonOn: '2020-01-01' }],
        hasDisqualifiedWinCancellation: false,
        disqualifiedWonOn: '2020-01-01',
        subscriptionAccount: { hasAccount: false, type: 'NONE', openedOn: '2010-01-01' },
      },
    ),
  ).toMatchObject({
    disposedHomeOn: null,
    winningHistory: [],
    disqualifiedWonOn: null,
    subscriptionAccount: { hasAccount: false, type: 'NONE' },
  });
});

it('본인만 분석하면 배우자의 부적격 이력만 빼고 배우자 정보는 남긴다', () => {
  const draft: Profile = {
    ...married,
    spouse: { ...married.spouse, hasDisqualifiedWinCancellation: false, disqualifiedWonOn: null },
  };
  expect(toRequest(married, draft).spouse).toEqual(married.spouse);
});

it('혼인이 끝나면 배우자와 배우자 단독 주택을 빼고 확인했다고 알린다', () => {
  const base: Profile = {
    ...married,
    ownedHomes: [
      home({ homeKey: 's', ownerRole: 'SPOUSE' }),
      home({ homeKey: 'j', ownerRole: 'JOINT_APPLICANT_SPOUSE' }),
    ],
  };
  const draft: Profile = { ...base, maritalStatus: 'DIVORCED' };
  expect(endsPartner(base, draft)).toBe(true);
  const request = toRequest(base, draft);
  expect(request.spouse).toBeUndefined();
  expect(request.spouseResetConfirmed).toBe(true);
  expect(request.ownedHomes?.map(({ homeKey }) => homeKey)).toEqual(['j']);
});

it('세대원을 지우면 그 세대원이 가진 주택도 요청에서 뺀다', () => {
  const base: Profile = {
    ...married,
    ownedHomes: [home({ ownerRole: 'HOUSEHOLD_MEMBER', ownerMemberKey: 'm1' })],
  };
  expect(toRequest(base, { ...base, household: [] }).ownedHomes).toEqual([]);
  expect(toRequest(base, base).ownedHomes).toHaveLength(1);
});

it('분석 명의와 혼인 상태가 맞지 않으면 고칠 곳을 알린다', () => {
  expect(profileProblem({ applyingWith: 'SPOUSE', maritalStatus: 'SINGLE' })).toMatch(/혼인 상태/);
  expect(profileProblem({ applyingWith: 'SPOUSE', maritalStatus: 'PRE_MARRIED' })).toMatch(/예비/);
  expect(profileProblem({ applyingWith: 'FIANCE', maritalStatus: 'MARRIED' })).toMatch(/배우자/);
  expect(profileProblem({ applyingWith: 'ALONE', spouse: {} })).toMatch(/혼인 상태를 골라/);
  expect(profileProblem(married)).toBeUndefined();
});

it('시·군·구 거주 시작일은 시·도보다 빠를 수 없다', () => {
  const residence = {
    current: { sidoCode: '41', sigunguCode: '41110' },
    continuousSince: [
      { level: 'SIDO' as const, regionCode: '41', since: '2020-01-01' },
      { level: 'HOUSING_AREA' as const, regionCode: '41110', since: '2019-01-01' },
    ],
  };
  expect(profileProblem({ residence })).toMatch(/거주 시작일/);
});

it('확인일은 그 묶음의 필수 답변이 모두 있을 때만 남길 수 있다', () => {
  expect(missingForConfirmation('housing', {})).toContain('현재 주택 소유');
  expect(
    missingForConfirmation('housing', {
      ownsHome: false,
      ownedHomePreviously: false,
      hasWinningHistory: false,
      householdOwnedHomeCount: 0,
    }),
  ).toEqual([]);
  expect(missingForConfirmation('income', { monthlyHouseholdIncomeWon: 0 })).toEqual([
    '총자산',
    '부동산 자산',
    '자동차 가액',
    '소득 기준연도',
    '자산 기준연도',
  ]);
});

it('혼인이 끝나 숨겨진 맞벌이 답을 비우고, 확인일에 배우자 소득을 요구하지 않는다', () => {
  const draft: Profile = { ...married, maritalStatus: 'DIVORCED', dualIncome: true };
  expect(toRequest(married, draft).dualIncome).toBeNull();
  expect(missingForConfirmation('income', draft)).not.toContain('배우자 정보의 월평균 소득');
  expect(toRequest(married, { ...married, dualIncome: true }).dualIncome).toBe(true);
});

it('가족의 앞선 답이나 관계를 바꿔 숨긴 답은 비운다', () => {
  const send = (member: object) =>
    toRequest({}, { household: [{ relationship: 'LINEAL_DESCENDANT', ...member }] }).household?.[0];
  expect(
    send({
      isAdopted: false,
      adoptedOn: '2020-01-01',
      ownsHomePreviously: false,
      disposedHomeOn: '2020-01-01',
      spouseOwnsHome: true,
    }),
  ).toMatchObject({
    isAdopted: false,
    adoptedOn: null,
    disposedHomeOn: null,
    spouseOwnsHome: null,
  });
  expect(
    send({
      relationship: 'LINEAL_ASCENDANT',
      isAdopted: true,
      adoptedOn: '2020-01-01',
      spouseOwnsHome: true,
    }),
  ).toMatchObject({ isAdopted: null, adoptedOn: null, spouseOwnsHome: true });
  const kept = {
    isAdopted: true,
    adoptedOn: '2020-01-01',
    ownsHomePreviously: true,
    disposedHomeOn: '2021-01-01',
  };
  expect(send(kept)).toEqual({ relationship: 'LINEAL_DESCENDANT', ...kept });
});

const pending = home({
  ownershipNeedsReconfirmation: true,
  ownerRole: 'JOINT_APPLICANT_SPOUSE',
  ownershipSharePercent: 50,
  assetKind: 'HOUSE',
});
const divorced: Profile = {
  revision: 4,
  maritalStatus: 'DIVORCED',
  ownsHome: true,
  ownedHomePreviously: false,
  householdOwnedHomeCount: 1,
  ownedHomes: [pending],
};
const resolve = (change: object, extra: Profile = {}): Profile => ({
  ...divorced,
  ...extra,
  ownedHomes: [{ ...pending, ...change }],
});

it('재확인한 주택을 내 단독 소유로 바꾸면 목록을 다 확인한 것으로 보낸다', () => {
  const request = toRequest(
    divorced,
    resolve({ reconfirmationResolution: 'KEEP_AS_SOLE_APPLICANT' }),
  );
  expect(request.ownedHomes).toEqual([
    {
      homeKey: 'h1',
      ownerRole: 'APPLICANT',
      ownerMemberKey: null,
      ownershipSharePercent: 50,
      assetKind: 'HOUSE',
      reconfirmationResolution: 'KEEP_AS_SOLE_APPLICANT',
    },
  ]);
  expect(request.ownedHomesComplete).toBe(true);
});

it('처분한 주택은 서버가 계산하는 주택 답변을 빼고 보낸다', () => {
  const draft = resolve({
    reconfirmationResolution: 'DISPOSED',
    reconfirmedDisposedOn: '2026-11-01',
  });
  const request = toRequest(divorced, draft);
  expect(request.ownedHomes?.[0]).toMatchObject({
    ownerRole: 'JOINT_APPLICANT_SPOUSE',
    reconfirmationResolution: 'DISPOSED',
    reconfirmedDisposedOn: '2026-11-01',
  });
  for (const name of [
    'ownsHome',
    'ownedHomePreviously',
    'disposedHomeOn',
    'householdOwnedHomeCount',
  ]) {
    expect(request).not.toHaveProperty(name);
  }
  expect(request.ownedHomesComplete).toBe(true);
  expect(profileProblem(draft, divorced)).toBeUndefined();
  expect(profileProblem({ ...draft, householdOwnedHomeCount: 0 }, divorced)).toMatch(/먼저 저장/);
});

it('재확인에 필요한 답이 빠지면 무엇이 빠졌는지 알린다', () => {
  const problem = (change: object) => profileProblem(resolve(change), divorced);
  expect(problem({})).toBeUndefined();
  expect(problem({ reconfirmationResolution: 'DISPOSED' })).toMatch(/처분일/);
  expect(
    problem({ reconfirmationResolution: 'KEEP_AS_JOINT', hasDifferingCoOwnerTerms: false }),
  ).toMatch(/공동 소유자/);
  const joint = {
    reconfirmationResolution: 'KEEP_AS_JOINT',
    ownerRole: 'JOINT_WITH_HOUSEHOLD',
    ownerMemberKey: 'm1',
  };
  expect(problem(joint)).toMatch(/지분/);
  expect(problem({ ...joint, hasDifferingCoOwnerTerms: false })).toBeUndefined();
});

it('화면이 기본으로 골라 둔 "본인만"도 답으로 보낸다', () => {
  expect(toRequest({}, { maritalStatus: 'SINGLE' }).applyingWith).toBe('ALONE');
});

it('저장된 미래 생년월일이 있으면 어디서 고칠지 알려 준다', () => {
  const future = '2099-05-20';
  expect(profileProblem({ birthDate: future })).toContain('기본 정보의 생년월일');
  expect(
    profileProblem({
      household: [{ relationship: 'OTHER' }, { relationship: 'OTHER', birthDate: future }],
    }),
  ).toContain('가구 정보의 가족 2 생년월일');
  const spouse = { birthDate: future };
  expect(profileProblem({ maritalStatus: 'MARRIED', spouse })).toContain('배우자 정보의 생년월일');
  // 저장하면 배우자 정보를 지우므로 막지 않습니다.
  expect(profileProblem({ maritalStatus: 'DIVORCED', spouse })).toBeUndefined();
  expect(profileProblem({ birthDate: todayInSeoul() })).toBeUndefined();
});
