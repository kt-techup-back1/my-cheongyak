import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import eligibility from '../mocks/data/eligibility-1024.json';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen as openGuestScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import { todayInSeoul } from '../features/member-profile/model';
import type { Profile } from '../shared/api/types';

const requests: string[] = [];
const bodies: Record<string, unknown>[] = [];
const keys: (string | null)[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', async ({ request }) => {
  requests.push(`${request.method} ${new URL(request.url).pathname.replace('/api/v1', '')}`);
  if (!/PUT|POST/.test(request.method) || !request.url.includes('/members/')) return;
  keys.push(request.headers.get('Idempotency-Key'));
  bodies.push((await request.clone().json()) as Record<string, unknown>);
});
const api = (path: string, method: string, body?: object) =>
  fetch(`/api/v1${path}`, { method, body: body && JSON.stringify(body) });
/** 로그인한 회원으로 엽니다. */
const openScreen = (address: string) => {
  signInScreen();
  return openGuestScreen(address);
};
const saveDraft = () => api('/guest/draft', 'POST', { birthDate: '1995-02-03' });

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  await api('/guest/draft', 'DELETE');
  await api('/auth/login', 'POST', { email: 'member@example.com', password: 'mock-password' });
  requests.length = bodies.length = keys.length = 0;
});
afterEach(() => {
  // 서버 세션을 먼저 끝내야 남은 회원 요청이 재발급으로 로그인을 되살리지 않습니다.
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const [firstCheck] = eligibility.checks;
const unansweredAccount = {
  ...firstCheck,
  conditionCode: 'SUBSCRIPTION_ACCOUNT_TYPE',
  label: '청약통장 종류',
  status: 'NOT_ANSWERED',
};

const save = () => screen.getByRole('button', { name: '저장' });
const group = (name: string) => within(screen.getByRole('radiogroup', { name }));
const stored = async () => (await (await fetch('/api/v1/members/me/profile')).json()) as Profile;

it('아직 답하지 않은 항목을 0이나 아니요로 보여주지 않고, 고치면 요약에 반영한다', async () => {
  const { user, router } = openScreen('/profile');
  const basic = within(await screen.findByRole('region', { name: '기본 정보' }));
  expect(basic.getAllByText('미입력').length).toBeGreaterThan(3);
  await user.click(basic.getByRole('link', { name: '기본 정보 수정' }));
  await user.type(await screen.findByLabelText('생년월일'), '1990-04-20');
  await user.click(group('세대주인가요?').getByLabelText('아니요'));
  await user.selectOptions(screen.getByLabelText('시·도'), '서울특별시');
  await user.selectOptions(screen.getByLabelText('시·군·구'), '영등포구');
  await user.type(screen.getByLabelText('서울에 계속 살기 시작한 날'), '2015-03-02');
  await user.selectOptions(screen.getByLabelText('청약통장 종류'), '주택청약종합저축');
  await user.type(screen.getByLabelText('예치금'), '300');
  await user.click(save());
  await waitFor(() => expect(router.state.location.pathname).toBe('/profile'));
  await screen.findByText('저장했습니다.');
  expect(await screen.findByText('1990-04-20')).toBeVisible();
  expect(screen.getByText('300만 원')).toBeVisible();
  expect(bodies[0]).toMatchObject({
    isHouseholder: false,
    residence: {
      current: { sidoCode: '11', sigunguCode: '11560' },
      continuousSince: [{ level: 'SIDO', regionCode: '11', since: '2015-03-02' }],
    },
    subscriptionAccount: { hasAccount: true, depositWon: 3_000_000 },
  });
});

it('분석 결과의 답변 없는 조건에서 해당 질문으로 갔다가 저장하면 같은 분석으로 돌아온다', async () => {
  server.use(
    http.post('/api/v1/announcements/1024/supplies/2050/eligibility', () =>
      HttpResponse.json({ ...eligibility, checks: [unansweredAccount] }),
    ),
  );
  const { user, router } = openScreen('/analysis/1024/2050/3101');
  const link = await screen.findByRole('link', { name: '청약통장 종류 답하기' });
  await user.click(link);
  const question = await screen.findByLabelText('청약통장 종류');
  await waitFor(() => expect(question).toHaveFocus());
  await user.selectOptions(question, '청약예금');
  requests.length = 0;
  await user.click(save());
  await waitFor(() => expect(router.state.location.pathname).toBe('/analysis/1024/2050/3101'));
  await waitFor(() =>
    expect(requests).toContain('POST /announcements/1024/supplies/2050/eligibility'),
  );
});

it('다른 곳에서 먼저 바뀌었으면 입력을 남긴 채 알리고, 원할 때 최신 정보를 불러온다', async () => {
  const { user } = openScreen('/profile/edit/basic');
  const birthDate = await screen.findByLabelText('생년월일');
  await api('/members/me/profile', 'PUT', { birthDate: '1980-01-01' });
  await user.type(birthDate, '1990-04-20');
  await user.click(save());
  expect(await screen.findByRole('alert')).toHaveTextContent('다른 곳에서 먼저 바뀌었습니다');
  expect(birthDate).toHaveValue('1990-04-20');
  await user.click(screen.getByRole('button', { name: '최신 정보 불러오기' }));
  await waitFor(() => expect(screen.getByLabelText('생년월일')).toHaveValue('1980-01-01'));
});

it('저장에 실패하면 입력을 남기고 이유를 알린다', async () => {
  server.use(
    http.put('/api/v1/members/me/profile', () =>
      HttpResponse.json({ code: 'INVALID_REQUEST' }, { status: 400 }),
    ),
  );
  const { user } = openScreen('/profile/edit/basic');
  await user.type(await screen.findByLabelText('생년월일'), '1990-04-20');
  await user.click(save());
  expect(await screen.findByRole('alert')).toHaveTextContent('입력값을 확인해 주세요');
  expect(screen.getByLabelText('생년월일')).toHaveValue('1990-04-20');
});

it('가족을 추가하고 고치고 지운다', async () => {
  const { user, router } = openScreen('/profile/edit/household');
  await user.click(await screen.findByRole('button', { name: '가족 추가' }));
  expect(screen.getByText(/가족에게 입력 사실을 알려/)).toBeVisible();
  await user.selectOptions(screen.getByLabelText('나와의 관계'), '자녀·손자녀');
  await user.type(screen.getByLabelText('가족 생년월일'), '2022-05-05');
  await user.click(group('입양한 자녀인가요?').getByLabelText('아니요'));
  await user.click(save());
  await waitFor(() => expect(router.state.location.pathname).toBe('/profile'));
  const [member] = (await stored()).household ?? [];
  expect(member).toMatchObject({ relationship: 'LINEAL_DESCENDANT', isAdopted: false });

  await router.navigate('/profile/edit/household');
  await user.click(await screen.findByRole('button', { name: '가족 1 삭제' }));
  await user.click(save());
  await waitFor(() => expect(router.state.location.pathname).toBe('/profile'));
  expect((await stored()).household).toEqual([]);
});

it('이혼으로 바꾸면 배우자 정보가 지워진다고 확인받고, 취소하면 저장하지 않는다', async () => {
  await api('/members/me/profile', 'PUT', {
    maritalStatus: 'MARRIED',
    spouse: { marriedOn: '2020-01-01' },
  });
  bodies.length = 0;
  const { user } = openScreen('/profile/edit/household');
  await screen.findByRole('button', { name: '가족 추가' });
  await user.click(group('현재 혼인 상태').getByLabelText('이혼'));
  await user.click(save());
  await user.click(await screen.findByRole('button', { name: '취소' }));
  expect(bodies).toEqual([]);
  await user.click(save());
  await user.click(await screen.findByRole('button', { name: '배우자 정보 지우고 저장' }));
  await waitFor(() => expect(bodies).toHaveLength(1));
  expect(bodies[0]).toMatchObject({ maritalStatus: 'DIVORCED', spouseResetConfirmed: true });
});

it('묶음의 답이 비어 있으면 확인일을 남기지 않고 빠진 항목을 알린다', async () => {
  const { user } = openScreen('/profile/edit/income');
  await user.type(await screen.findByLabelText('가구 월평균 소득'), '500');
  await user.click(screen.getByLabelText(/오늘 기준으로 모두 확인했어요/));
  await user.click(save());
  expect(await screen.findByRole('alert')).toHaveTextContent('총자산');
  expect(bodies).toEqual([]);
});

/** 서버가 바뀐 묶음의 확인일을 비우는 응답입니다. 첫 저장만 이렇게 답합니다. */
const clearDatesOnce = () =>
  server.use(
    http.put(
      '/api/v1/members/me/profile',
      async ({ request }) => {
        const body = (await request.json()) as Profile;
        delete body.factConfirmationDates;
        const saved = await api('/members/me/profile', 'PUT', body);
        return HttpResponse.json((await saved.json()) as Profile);
      },
      { once: true },
    ),
  );
const confirmedBasics: Profile = {
  birthDate: '1990-01-01',
  residence: { current: { sidoCode: '28', sigunguCode: '28185' } },
  subscriptionAccount: { hasAccount: false, type: 'NONE' },
  factConfirmationDates: {
    subscriptionConfirmedOn: todayInSeoul(),
    householdConfirmedOn: '2026-01-02',
  },
};

it('확인일을 다시 남길 때 서버가 비운 다른 묶음의 확인일은 되살리지 않는다', async () => {
  await api('/members/me/profile', 'PUT', confirmedBasics);
  const { user } = openScreen('/profile/edit/basic');
  const birthDate = await screen.findByLabelText('생년월일');
  await user.clear(birthDate);
  await user.type(birthDate, '1991-02-03');
  await user.click(screen.getByLabelText(/오늘 기준으로 모두 확인했어요/));
  clearDatesOnce();
  bodies.length = 0;
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect(bodies.at(-1)?.factConfirmationDates).toEqual({ subscriptionConfirmedOn: todayInSeoul() });
});

it('확인일만 남기지 못하면 답변은 저장했다고 알리고, 다시 저장하면 이어서 남긴다', async () => {
  await api('/members/me/profile', 'PUT', confirmedBasics);
  const { user } = openScreen('/profile/edit/basic');
  const birthDate = await screen.findByLabelText('생년월일');
  await user.clear(birthDate);
  await user.type(birthDate, '1991-02-03');
  await user.click(screen.getByLabelText(/오늘 기준으로 모두 확인했어요/));
  let failing = true;
  server.use(
    http.put('/api/v1/members/me/profile', async ({ request }) => {
      const { revision, factConfirmationDates } = (await request.clone().json()) as Profile;
      if (!failing || revision !== 1 || !factConfirmationDates) return undefined;
      failing = false;
      return HttpResponse.json({ code: 'INTERNAL_ERROR' }, { status: 500 });
    }),
  );
  clearDatesOnce();
  bodies.length = 0;
  await user.click(save());
  const alert = await screen.findByRole('alert');
  expect(alert).toHaveTextContent('답변은 저장했지만 확인일을 남기지 못했습니다');
  expect(alert).not.toHaveTextContent('저장하지 않았습니다');
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect((await stored()).factConfirmationDates).toEqual({
    subscriptionConfirmedOn: todayInSeoul(),
  });
});

it('인천에 살면 시·군·구를 골라 확인일을 남길 수 있다', async () => {
  const { user } = openScreen('/profile/edit/basic');
  await user.selectOptions(await screen.findByLabelText('시·도'), '인천광역시');
  await user.selectOptions(screen.getByLabelText('시·군·구'), '제물포구');
  await user.selectOptions(screen.getByLabelText('청약통장 종류'), '청약통장 없음');
  await user.click(screen.getByLabelText(/오늘 기준으로 모두 확인했어요/));
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect(bodies[0]).toMatchObject({
    residence: { current: { sidoCode: '28', sigunguCode: '28125' } },
  });
});

it('소유 관계를 다시 확인할 주택을 처분했다고 답할 수 있다', async () => {
  server.use(
    http.get('/api/v1/members/me/profile', () =>
      HttpResponse.json({
        revision: 0,
        maritalStatus: 'DIVORCED',
        ownsHome: true,
        householdOwnedHomeCount: 1,
        ownedHomes: [
          {
            homeKey: 'h1',
            ownerRole: 'JOINT_APPLICANT_SPOUSE',
            ownershipNeedsReconfirmation: true,
          },
        ],
      }),
    ),
    http.put('/api/v1/members/me/profile', () => HttpResponse.json({ revision: 1 })),
  );
  const { user } = openScreen('/profile/edit/housing');
  const resolution = await screen.findByLabelText('지금 소유 관계');
  await user.selectOptions(resolution, '이미 처분했어요');
  await user.click(save());
  expect(await screen.findByRole('alert')).toHaveTextContent('처분일');
  await user.type(screen.getByLabelText('이 주택의 처분일'), '2026-11-01');
  await user.click(save());
  await waitFor(() => expect(bodies).toHaveLength(1));
  expect(bodies[0]?.ownedHomes).toEqual([
    {
      homeKey: 'h1',
      ownerRole: 'JOINT_APPLICANT_SPOUSE',
      reconfirmationResolution: 'DISPOSED',
      reconfirmedDisposedOn: '2026-11-01',
    },
  ]);
});

it('선호를 여러 개 골라 저장한다', async () => {
  const { user } = openScreen('/profile/edit/preferences');
  await user.click(await screen.findByLabelText('경기'));
  await user.click(screen.getByLabelText('공원'));
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect(bodies).toEqual([
    { preferredRegions: ['GYEONGGI'], facilityCategories: ['PARK'], preferredHousingTypes: [] },
  ]);
});

async function logIn(user: ReturnType<typeof openScreen>['user']) {
  await user.type(screen.getByLabelText('이메일'), 'member@example.com');
  await user.type(screen.getByLabelText('비밀번호'), 'mock-password');
  const main = within(screen.getByRole('main'));
  await user.click(main.getByRole('button', { name: '로그인' }));
}
const consentName = '입력하신 정보를 계정에 저장합니다';

it('동의하고 로그인하면 비회원 답변을 계정으로 옮긴다', async () => {
  await saveDraft();
  const { user, router } = openGuestScreen('/account');
  const consent = await screen.findByLabelText(consentName);
  expect(consent).not.toBeChecked();
  await user.click(consent);
  await logIn(user);
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
  expect(router.state.location.pathname).toBe('/profile/import');
  expect(bodies[0]).toEqual({ consent: true, overwriteExisting: false });
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/);
  expect((await stored()).birthDate).toBe('1995-02-03');
});

it('동의하지 않으면 옮기지 않고, 나중에 내 청약 정보에서 가져올 수 있다', async () => {
  await saveDraft();
  const { user, router } = openGuestScreen('/account');
  await screen.findByLabelText(consentName);
  await logIn(user);
  await screen.findByRole('heading', { level: 1, name: '내 계정' });
  expect(bodies).toEqual([]);
  await router.navigate('/profile');
  await user.click(await screen.findByRole('link', { name: '저장한 답변 가져오기' }));
  const start = await screen.findByRole('button', { name: '계정으로 가져오기' });
  await user.click(start);
  expect(bodies).toEqual([]);
  await user.click(screen.getByLabelText(consentName));
  await user.click(start);
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
});

it('계정에 정보가 있으면 바뀌고 지워질 항목을 보여준 뒤 확인받아 교체한다', async () => {
  await api('/members/me/profile', 'PUT', {
    birthDate: '1980-01-01',
    childCount: 2,
    monthlyApplicantIncomeWon: 3_000_000,
    subscriptionAccount: { hasAccount: true, recognizedPaymentCount: 24 },
  });
  await saveDraft();
  bodies.length = keys.length = 0;
  const { user } = openScreen('/profile/import');
  await user.click(await screen.findByLabelText(consentName));
  await user.click(screen.getByRole('button', { name: '계정으로 가져오기' }));
  const replace = await screen.findByRole('button', { name: '저장한 답변으로 바꾸기' });
  const changes = within(screen.getByRole('table'));
  expect(changes.getByRole('row', { name: /생년월일 1980-01-01 1995-02-03/ })).toBeVisible();
  expect(changes.getByRole('row', { name: /자녀 수 2명 지워짐/ })).toBeVisible();
  expect(changes.getByRole('row', { name: /인정 납입 회차 24회 지워짐/ })).toBeVisible();
  expect(changes.getByRole('row', { name: /내 월평균 소득 300만 원 지워짐/ })).toBeVisible();
  expect(screen.getByText(/가족·주택·당첨 내역의 세부와 확인일/)).toBeVisible();
  expect((await stored()).birthDate).toBe('1980-01-01');
  await user.click(replace);
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
  expect(bodies[1]).toEqual({ consent: true, overwriteExisting: true, revision: 0 });
  expect(keys[1]).not.toBe(keys[0]);
});

it('가져오기에 실패하면 같은 키로 다시 시도한다', async () => {
  await saveDraft();
  server.use(
    http.post(
      '/api/v1/members/me/profile/import-draft',
      () => HttpResponse.json({ code: 'INTERNAL_ERROR' }, { status: 500 }),
      { once: true },
    ),
  );
  const { user } = openScreen('/profile/import');
  await user.click(await screen.findByLabelText(consentName));
  const start = screen.getByRole('button', { name: '계정으로 가져오기' });
  await user.click(start);
  await screen.findByRole('alert');
  await user.click(start);
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
  expect(keys[1]).toBe(keys[0]);
});

const depositReason =
  '청약통장에 인정된 납입 금액과 예치금은 다를 수 있습니다. 예치금 조건을 확인하려면 예치금을 입력해 주세요.';
const saveDraftWithAmount = () =>
  api('/guest/draft', 'POST', {
    subscriptionAccount: {
      type: 'HOUSING_SUBSCRIPTION_SAVINGS',
      recognizedAmountWon: 3_000_000,
    },
  });

it('답변을 옮긴 뒤 예치금이 비어 있으면 다시 입력해야 하는 이유를 알린다', async () => {
  await saveDraftWithAmount();
  const { user, router } = openScreen('/profile/import');
  await user.click(await screen.findByLabelText(consentName));
  await user.click(screen.getByRole('button', { name: '계정으로 가져오기' }));
  expect(await screen.findByText(depositReason)).toBeVisible();

  await router.navigate('/profile');
  await screen.findByRole('region', { name: '기본 정보' });
  expect(screen.getByText(depositReason)).toBeVisible();

  await router.navigate('/profile/edit/basic');
  const deposit = await screen.findByLabelText('예치금');
  expect(screen.getByText(depositReason)).toBeVisible();
  await user.type(deposit, '300');
  await user.click(save());
  await waitFor(() => expect(router.state.location.pathname).toBe('/profile'));
  await screen.findByText('300만 원');
  expect(screen.queryByText(depositReason)).toBeNull();
});

it('배우자 통장의 인정 금액을 로그인 전 답변으로 단정하지 않는다', async () => {
  await api('/members/me/profile', 'PUT', {
    maritalStatus: 'MARRIED',
    spouse: { subscriptionAccount: { type: 'SUBSCRIPTION_DEPOSIT', recognizedAmountWon: 0 } },
  });
  openScreen('/profile/edit/spouse');
  await screen.findByLabelText('예치금');
  expect(screen.getByText(depositReason)).toBeVisible();
  expect(screen.queryByText(/로그인 전에 답한/)).toBeNull();
});

it('이관 후 조회가 늦거나 실패해도 예치금 안내를 유지한다', async () => {
  await saveDraftWithAmount();
  let release!: () => void;
  const pending = new Promise<void>((resolve) => {
    release = resolve;
  });
  server.use(
    http.get('/api/v1/members/me/profile', async () => {
      await pending;
      return new HttpResponse(null, { status: 503 });
    }),
  );
  const { user } = openScreen('/profile/import');
  await user.click(await screen.findByLabelText(consentName));
  await user.click(screen.getByRole('button', { name: '계정으로 가져오기' }));
  try {
    await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
    expect(screen.getByText(depositReason)).toBeVisible();
  } finally {
    release();
  }
  await screen.findByText(/옮긴 정보를 다시 불러오지 못했습니다/);
  expect(screen.getByText(depositReason)).toBeVisible();
});

const basicAccount = {
  residence: { current: { sidoCode: '11' } },
  subscriptionAccount: { type: 'HOUSING_SUBSCRIPTION_SAVINGS', depositWon: 3_000_000 },
  factConfirmationDates: { subscriptionConfirmedOn: '2026-11-13' },
};

/** 회원 프로필은 시·군·구와 통장 가입일 등이 없는 확인일을 400으로 거절합니다(#394). */
it('기본 질문에서 남긴 확인일은 회원 기준을 채우지 못하면 빼고 옮긴다', async () => {
  await api('/guest/draft', 'POST', basicAccount);
  bodies.length = 0;
  const { user } = openScreen('/profile/import');
  expect(await screen.findByText(/통장·거주 확인일은 옮기지 않습니다/)).toBeVisible();
  await user.click(screen.getByLabelText(consentName));
  await user.click(screen.getByRole('button', { name: '계정으로 가져오기' }));
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
  const profile = await stored();
  expect(profile.subscriptionAccount?.depositWon).toBe(3_000_000);
  expect(profile.factConfirmationDates).toBeUndefined();
});

it('회원 기준을 채운 확인일은 그대로 옮긴다', async () => {
  await api('/guest/draft', 'POST', {
    ...basicAccount,
    residence: {
      current: { sidoCode: '26', sigunguCode: '26110' },
    },
    subscriptionAccount: {
      type: 'SUBSCRIPTION_DEPOSIT',
      openedOn: '2020-01-01',
      depositWon: 3_000_000,
    },
  });
  bodies.length = 0;
  const { user } = openScreen('/profile/import');
  await user.click(await screen.findByLabelText(consentName));
  expect(screen.queryByText(/확인일은 옮기지 않습니다/)).not.toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: '계정으로 가져오기' }));
  await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
  expect((await stored()).factConfirmationDates).toEqual(basicAccount.factConfirmationDates);
});

it('본인만 분석해도 저장된 배우자의 미래 생년월일을 비우고 다른 답까지 저장한다', async () => {
  await api('/members/me/profile', 'PUT', {
    maritalStatus: 'MARRIED',
    spouse: { birthDate: '2099-05-20' },
  });
  bodies.length = 0;
  const { user } = openScreen('/profile/edit/spouse');
  await user.clear(await screen.findByLabelText('배우자 생년월일'));
  await user.click(group('나와 같은 주민등록등본에 있나요?').getByLabelText('예'));
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect(bodies).toHaveLength(1);
  expect(bodies[0]?.spouse).toMatchObject({
    birthDate: null,
    sameResidentRegisterAsApplicant: true,
  });
});

it.each([
  ['본인과 배우자', { birthDate: '2099-05-20' }, '내 생년월일', { birthDate: '1991-02-03' }],
  [
    '배우자와 세대원',
    { household: [{ relationship: 'LINEAL_DESCENDANT', birthDate: '2099-05-20' }] },
    '가족 1 생년월일',
    { household: [{ birthDate: '1991-02-03' }] },
  ],
])('%s의 미래 생년월일을 한 화면에서 함께 고친다', async (_, answers, label, expected) => {
  await api('/members/me/profile', 'PUT', {
    maritalStatus: 'MARRIED',
    spouse: { birthDate: '2099-05-20' },
    ...answers,
  });
  bodies.length = 0;
  const { user } = openScreen('/profile/edit/spouse');
  for (const name of [label, '배우자 생년월일']) {
    const input = await screen.findByLabelText(name);
    await user.clear(input);
    await user.type(input, '1991-02-03');
  }
  await user.click(save());
  await screen.findByText('저장했습니다.');
  expect(bodies).toHaveLength(1);
  expect(await stored()).toMatchObject({ ...expected, spouse: { birthDate: '1991-02-03' } });
});

it('미혼이나 이혼 상태에서 배우자 정보 화면을 열면 저장 버튼을 숨기고 가구 정보 링크를 보여준다', async () => {
  await api('/members/me/profile', 'PUT', { maritalStatus: 'SINGLE' });
  openScreen('/profile/edit/spouse');
  expect(await screen.findByText(/혼인 상태를 기혼이나 혼인 예정으로 고르면/)).toBeVisible();
  expect(screen.getByRole('link', { name: '가구 정보 수정으로 이동' })).toHaveAttribute(
    'href',
    '/profile/edit/household',
  );
  expect(screen.queryByRole('button', { name: '저장' })).toBeNull();
});

it.each([
  [
    '본인',
    { residence: { overseasStayExceeded: 'NO' } },
    '/analysis/1024/2050/3101',
    'SELF',
    '/profile/edit/basic',
    '?question=currentlyInKorea',
    { residence: { overseasStayExceeded: 'NO', currentlyInKorea: true } },
    '',
  ],
  [
    '배우자',
    {
      maritalStatus: 'MARRIED',
      applyingWith: 'SPOUSE',
      spouse: { residence: { overseasStayExceeded: 'NO' } },
    },
    '/analysis/1024/2050/3101?applicant=SPOUSE',
    'SPOUSE',
    '/profile/edit/spouse',
    '?question=spouse.currentlyInKorea',
    { spouse: { residence: { overseasStayExceeded: 'NO', currentlyInKorea: true } } },
    '?applicant=SPOUSE',
  ],
] as const)(
  '해외 장기 체류가 NO여도 %s 명의 국내 거주 바로가기에서 초점과 저장이 동작한다',
  async (_, profile, entry, applicant, editPath, editSearch, expectedBody, returnSearch) => {
    await api('/members/me/profile', 'PUT', profile);
    server.use(
      http.post('/api/v1/announcements/1024/supplies/2050/eligibility', () =>
        HttpResponse.json({
          ...eligibility,
          applicant,
          checks: [
            {
              ...firstCheck,
              conditionCode: 'DOMESTIC_RESIDENCE',
              label: '국내 거주',
              status: 'NOT_ANSWERED',
            },
          ],
        }),
      ),
    );
    const { user, router } = openScreen(entry);
    await user.click(await screen.findByRole('link', { name: '국내 거주 답하기' }));
    await waitFor(() => {
      expect(router.state.location.pathname).toBe(editPath);
      expect(router.state.location.search).toBe(editSearch);
    });
    const yes = await waitFor(() => group('지금은 국내에 있나요?').getByLabelText('예'));
    expect(yes).toBeVisible();
    await waitFor(() => expect(yes).toHaveFocus());
    await user.click(yes);
    bodies.length = 0;
    await user.click(save());
    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/analysis/1024/2050/3101');
      expect(router.state.location.search).toBe(returnSearch);
    });
    expect(bodies[0]).toMatchObject(expectedBody);
  },
);
