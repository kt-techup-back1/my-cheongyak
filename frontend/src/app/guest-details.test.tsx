import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { todayInSeoul } from '../features/member-profile/model';
import eligibility from '../mocks/data/eligibility-1024.json';
import { handlers } from '../mocks/handlers';
import { openScreen, signOutScreen } from '../mocks/open-screen';
import type { GuestAnswers, GuestDraft } from '../shared/api/types';

/** 비회원이 회원과 같은 입력 화면으로 답하고, 임시 답변 API에만 저장하는지 확인합니다(#384). */
const DRAFT = '/api/v1/guest/draft';
const ELIGIBILITY = '/api/v1/announcements/1024/supplies/2050/eligibility';
const writes: { method: string; path: string; body: Record<string, unknown> }[] = [];
const analyses: string[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', async ({ request }) => {
  const { pathname, search } = new URL(request.url);
  if (pathname.endsWith('/eligibility')) analyses.push(search);
  if (!/PUT|POST/.test(request.method) || !/members|guest/.test(pathname)) return;
  const body = (await request.clone().json()) as Record<string, unknown>;
  writes.push({ method: request.method, path: pathname, body });
});
const saveDraft = async (answers: GuestAnswers) => {
  await fetch(DRAFT, { method: 'POST', body: JSON.stringify(answers) });
  writes.length = 0;
};
const draft = async () => ((await (await fetch(DRAFT)).json()) as GuestDraft).answers;

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  document.documentElement.dataset.family = 'on';
  document.documentElement.dataset.unborn = 'on';
  await fetch(DRAFT, { method: 'DELETE' });
  writes.length = analyses.length = 0;
});
afterEach(() => {
  delete document.documentElement.dataset.family;
  delete document.documentElement.dataset.unborn;
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const button = (name: string) => screen.getByRole('button', { name });
const group = (name: string) => within(screen.getByRole('radiogroup', { name }));

it('짧은 질문에서 추가 정보로 가서 가족을 저장하고, 그 가족을 주택 소유자로 고른다', async () => {
  const { user, router } = openScreen('/profile');
  await user.click(await screen.findByRole('link', { name: '추가 정보 입력하기' }));
  await user.click(await screen.findByRole('link', { name: '가구 수정' }));
  expect(await screen.findByText(/처음 저장한 때부터 7일 동안 보관하고/)).toBeVisible();
  await user.click(group('현재 혼인 상태').getByLabelText('미혼'));
  await user.click(button('가족 추가'));
  await user.type(screen.getByLabelText('가족 생년월일'), '2020-05-05');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(router.state.location.pathname).toBe('/profile/details');
  expect(writes.map(({ method, path }) => `${method} ${path}`)).toEqual([`POST ${DRAFT}`]);
  for (const name of ['revision', 'clientSchemaVersion', 'spouseResetConfirmed']) {
    expect(writes[0]?.body).not.toHaveProperty(name);
  }

  await user.click(await screen.findByRole('link', { name: '주택과 당첨 이력 수정' }));
  await user.click(await screen.findByRole('button', { name: '주택 추가' }));
  await user.selectOptions(screen.getByLabelText('소유자'), '가족 1(자녀·손자녀)');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  const saved = await draft();
  expect(saved.household?.[0]?.memberKey).toBeTruthy();
  expect(saved.ownedHomes?.[0]?.ownerMemberKey).toBe(saved.household?.[0]?.memberKey);
  expect(writes.at(-1)?.method).toBe('PUT');
});

it('추가 정보를 저장한 뒤 짧은 질문을 고쳐도 가구 답변이 지워지지 않는다', async () => {
  await saveDraft({ birthDate: '1990-01-01', maritalStatus: 'SINGLE', childCount: 0 });
  const { user } = openScreen('/profile');
  await waitFor(() => expect(screen.getByLabelText('생년월일 년')).toHaveValue('1990'));
  await user.clear(screen.getByLabelText('생년월일 년'));
  await user.type(screen.getByLabelText('생년월일 년'), '1991');
  while (!screen.queryByRole('button', { name: '임시 저장' })) {
    await user.click(button('계속'));
  }
  await user.click(button('임시 저장'));
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]?.body).toEqual({
    birthDate: '1991-01-01',
    maritalStatus: 'SINGLE',
    childCount: 0,
  });
});

it('오늘 확인하면 확인일을 남기고, 답을 바꾸고 확인하지 않으면 그 묶음의 확인일만 비운다', async () => {
  await saveDraft({
    maritalStatus: 'SINGLE',
    householdSize: 1,
    childCount: 0,
    householdMembersComplete: true,
    factConfirmationDates: { subscriptionConfirmedOn: '2026-01-02' },
  });
  const { user, router } = openScreen('/profile/edit/household');
  await user.click(await screen.findByLabelText(/오늘 기준으로 모두 확인했어요/));
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await draft()).factConfirmationDates).toEqual({
    subscriptionConfirmedOn: '2026-01-02',
    householdConfirmedOn: todayInSeoul(),
  });

  await router.navigate('/profile/edit/household');
  await user.type(await screen.findByLabelText('자녀 수'), '1');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await draft()).factConfirmationDates).toEqual({
    subscriptionConfirmedOn: '2026-01-02',
  });
});

it('비회원도 배우자 명의로 분석하고, 답변 없는 조건의 질문으로 갔다가 돌아온다', async () => {
  const [first] = eligibility.checks;
  const check = { ...first, conditionCode: 'HOUSEHOLDER', label: '세대주', status: 'NOT_ANSWERED' };
  server.use(
    http.post(ELIGIBILITY, () =>
      HttpResponse.json({ ...eligibility, applicant: 'SPOUSE', checks: [check] }),
    ),
  );
  await saveDraft({ maritalStatus: 'MARRIED', applyingWith: 'SPOUSE' });
  const { user, router } = openScreen('/analysis/1024/2050/3101');
  await user.selectOptions(await screen.findByLabelText('신청 명의'), '배우자');
  await user.click(button('자격 분석하기'));
  await screen.findByText('배우자 명의');
  expect(analyses.at(-1)).toContain('applicant=SPOUSE');

  await user.click(screen.getByRole('link', { name: '세대주 답하기' }));
  await user.click((await screen.findAllByLabelText('예'))[0]!);
  await user.click(button('저장'));
  await waitFor(() => expect(router.state.location.pathname).toBe('/analysis/1024/2050/3101'));
  expect(writes.at(-1)).toMatchObject({ method: 'PUT', path: DRAFT });
});

it('가족 정보를 받지 않는 환경에서는 묻지 않고, 전에 저장한 값이 있어도 저장이 막히지 않는다', async () => {
  await saveDraft({ childCount: 1, applyingWith: 'SPOUSE', maritalStatus: 'MARRIED' });
  document.documentElement.dataset.family = 'off';
  const { user, router } = openScreen('/profile/details');
  await user.click(await screen.findByRole('link', { name: '기본 정보 수정' }));
  await user.click((await screen.findAllByLabelText('예'))[0]!);
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(writes.at(-1)?.body).not.toHaveProperty('childCount');
  expect(screen.queryByRole('link', { name: '가구 수정' })).toBeNull();

  await router.navigate('/profile/edit/household');
  expect(await screen.findByText(/가족이 포함된 정보를 받지 않습니다/)).toBeVisible();
  expect(screen.queryByRole('button', { name: '저장' })).toBeNull();
});

it('저장 기간이 지난 뒤 저장하면 새로 만들지 않고 다시 불러오게 한다', async () => {
  await saveDraft({ birthDate: '1990-01-01' });
  const { user } = openScreen('/profile/edit/basic');
  await screen.findByDisplayValue('1990-01-01');
  await fetch(DRAFT, { method: 'DELETE' });
  await user.click(button('저장'));
  expect(await screen.findByRole('alert')).toHaveTextContent('저장 기간이 지났거나');
  await user.click(button('최신 정보 불러오기'));
  await waitFor(() => expect(screen.getByLabelText('생년월일')).toHaveValue(''));
  expect((await fetch(DRAFT)).status).toBe(404);
});

it('선호는 계정에 저장하므로 비회원에게 로그인을 안내한다', async () => {
  openScreen('/profile/edit/preferences');
  expect(await screen.findByText('로그인하면 사용할 수 있습니다.')).toBeVisible();
});

const confirmBox = '통장·거주 답변을 오늘 기준으로 확인했어요 (선택)';
const account = { type: 'HOUSING_SUBSCRIPTION_SAVINGS', depositWon: 3_000_000 } as const;

/** 저장한 답변을 복원해 기본 질문의 마지막까지 갑니다. */
async function openLastQuestion() {
  const screenState = openScreen('/profile/restore');
  await screen.findByText(/복원했습니다/);
  while (!screen.queryByRole('button', { name: '임시 저장' })) {
    await screenState.user.click(button('계속'));
  }
  return screenState;
}

it.each([
  ['고른 경우에만 통장 확인일을 남긴다', true],
  ['고르지 않으면 확인일 없이 저장한다', false],
])('기본 질문의 확인 칸을 %s', async (_, confirm) => {
  await saveDraft({ subscriptionAccount: account });
  const { user } = await openLastQuestion();
  const box = screen.getByRole('checkbox', { name: confirmBox });
  expect(box).not.toBeChecked();
  if (confirm) await user.click(box);
  await user.click(button('임시 저장'));
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]?.body.factConfirmationDates).toEqual(
    confirm ? { subscriptionConfirmedOn: todayInSeoul() } : undefined,
  );
});

it('통장·거주 답변이 없으면 확인해도 확인일을 남기지 않는다', async () => {
  await saveDraft({ birthDate: '1990-01-01' });
  const { user } = await openLastQuestion();
  await user.click(screen.getByRole('checkbox', { name: confirmBox }));
  await user.click(button('임시 저장'));
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]?.body).not.toHaveProperty('factConfirmationDates');
});

it('앞 질문으로 돌아가면 확인 칸을 다시 고르게 한다', async () => {
  await saveDraft({ subscriptionAccount: account });
  const { user } = await openLastQuestion();
  await user.click(screen.getByRole('checkbox', { name: confirmBox }));
  await user.click(screen.getByRole('button', { name: /뒤로/ }));
  await user.click(button('계속'));
  expect(screen.getByRole('checkbox', { name: confirmBox })).not.toBeChecked();
});

it('예치금 확인이 없으면 분석에서 기본 질문으로도 확인할 수 있다고 안내한다', async () => {
  await saveDraft({ subscriptionAccount: account });
  server.use(
    http.post(ELIGIBILITY, () =>
      HttpResponse.json({
        ...eligibility,
        checks: [
          {
            ...eligibility.checks[0],
            conditionCode: 'SUBSCRIPTION_ACCOUNT_AMOUNT',
            label: '청약통장 예치금',
            status: 'NOT_ANSWERED',
          },
        ],
      }),
    ),
  );
  openScreen('/analysis/1024/2050/3101');
  expect(await screen.findByRole('link', { name: '기본 질문에서 확인하기' })).toHaveAttribute(
    'href',
    '/profile/restore',
  );
});

const FUTURE = '2099-05-20';
const enterDate = async (user: ReturnType<typeof openScreen>['user'], label: string) => {
  const input = await screen.findByLabelText(label);
  await user.clear(input);
  await user.type(input, '1991-02-03');
};

it('본인만 분석해도 저장된 배우자의 미래 생년월일을 고치고 다른 답까지 저장한다', async () => {
  await saveDraft({ maritalStatus: 'MARRIED', spouse: { birthDate: FUTURE } });
  const { user, router } = openScreen('/profile/edit/spouse');
  await enterDate(user, '배우자 생년월일');
  await user.click(group('나와 같은 주민등록등본에 있나요?').getByLabelText('예'));
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await draft()).spouse).toMatchObject({
    birthDate: '1991-02-03',
    sameResidentRegisterAsApplicant: true,
  });

  await router.navigate('/profile/edit/spouse');
  await screen.findByRole('radiogroup', { name: '나와 같은 주민등록등본에 있나요?' });
  expect(screen.queryByLabelText('배우자 생년월일')).not.toBeInTheDocument();
});

it.each([
  ['basic', ['생년월일', '배우자 생년월일']],
  ['spouse', ['내 생년월일', '배우자 생년월일']],
])('본인과 배우자의 미래 생년월일을 %s 화면에서 함께 고친다', async (section, labels) => {
  await saveDraft({
    birthDate: FUTURE,
    maritalStatus: 'MARRIED',
    spouse: { birthDate: FUTURE },
  });
  const { user } = openScreen(`/profile/edit/${section}`);
  for (const label of labels) await enterDate(user, label);
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(writes).toHaveLength(1);
  expect(await draft()).toMatchObject({
    birthDate: '1991-02-03',
    spouse: { birthDate: '1991-02-03' },
  });
});

it.each([
  ['spouse', ['배우자 생년월일', '가족 1 생년월일']],
  ['household', ['배우자 생년월일', '가족 생년월일']],
])('배우자와 세대원의 미래 생년월일을 %s 화면에서 함께 고친다', async (section, labels) => {
  await saveDraft({
    maritalStatus: 'MARRIED',
    spouse: { birthDate: FUTURE },
    household: [{ relationship: 'LINEAL_DESCENDANT', birthDate: FUTURE }],
  });
  const { user } = openScreen(`/profile/edit/${section}`);
  for (const label of labels) await enterDate(user, label);
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(writes).toHaveLength(1);
  expect(await draft()).toMatchObject({
    spouse: { birthDate: '1991-02-03' },
    household: [{ birthDate: '1991-02-03' }],
  });
});

it('혼인 상태가 비어 있어도 배우자의 미래 생년월일과 혼인 상태를 함께 고친다', async () => {
  await saveDraft({ spouse: { birthDate: FUTURE } });
  const { user } = openScreen('/profile/edit/household');
  const birthDate = await screen.findByLabelText('배우자 생년월일');
  // 미혼으로 저장하면 배우자 정보를 지우므로 날짜를 묻지 않습니다.
  await user.click(group('현재 혼인 상태').getByLabelText('미혼'));
  expect(birthDate).not.toBeInTheDocument();
  await user.click(group('현재 혼인 상태').getByLabelText('기혼'));
  await enterDate(user, '배우자 생년월일');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(await draft()).toMatchObject({
    maritalStatus: 'MARRIED',
    spouse: { birthDate: '1991-02-03' },
  });
});

it('비회원 혼인 상태가 비어 있고 미래 생년월일이 없으면 배우자 화면에서 저장 버튼을 숨긴다', async () => {
  openScreen('/profile/edit/spouse');
  expect(await screen.findByText(/혼인 상태를 기혼이나 혼인 예정으로 고르면/)).toBeVisible();
  expect(screen.getByRole('link', { name: '가구 정보 수정으로 이동' })).toHaveAttribute(
    'href',
    '/profile/edit/household',
  );
  expect(screen.queryByRole('button', { name: '저장' })).toBeNull();
});

it('비회원 혼인 상태가 비어 있어도 본인의 미래 생년월일이 저장돼 있으면 배우자 화면에서 고쳐 저장할 수 있다', async () => {
  await saveDraft({ birthDate: FUTURE });
  const { user } = openScreen('/profile/edit/spouse');
  await enterDate(user, '내 생년월일');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await draft()).birthDate).toBe('1991-02-03');
});
