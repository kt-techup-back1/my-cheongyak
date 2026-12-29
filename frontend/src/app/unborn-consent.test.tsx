import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import eligibility from '../mocks/data/eligibility-1024.json';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import type { GuestAnswers, GuestDraft, Profile } from '../shared/api/types';

const PROFILE = '/members/me/profile';
const DRAFT = '/guest/draft';
const writes: { path: string; body: Record<string, unknown> }[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', async ({ request }) => {
  if (!/PUT|POST/.test(request.method) || !/members|guest/.test(request.url)) return;
  const path = new URL(request.url).pathname.replace('/api/v1', '');
  writes.push({ path, body: (await request.clone().json()) as Record<string, unknown> });
});
const api = (path: string, method = 'GET', body?: object) =>
  fetch(`/api/v1${path}`, { method, body: body && JSON.stringify(body) });
const profile = async () => (await (await api(PROFILE)).json()) as Profile;
const draft = async () => ((await (await api(DRAFT)).json()) as GuestDraft).answers;
const collect = (setting: 'on' | 'off') => {
  document.documentElement.dataset.unborn = setting;
};

const CONSENT = '태아 수를 저장하고 자격 분석에 쓰는 데 동의합니다 (선택)';
/** 짧게 줄여도 빠지면 안 되는 고지입니다. 체크 선택의 설명으로도 읽혀야 합니다. */
function expectNotice(retention: string) {
  const consent = screen.getByLabelText(CONSENT);
  for (const text of [
    '다자녀·신생아 특별공급 등의 분석에 쓸 태아 수를 받습니다.',
    retention,
    '건강에 관한 민감정보일 수 있어 따로 동의받습니다.',
    '동의하지 않아도 되며, 그때는 태아 수가 필요한 조건만 확인되지 않습니다.',
  ]) {
    expect(screen.getByText(text, { exact: false })).toBeVisible();
    expect(consent).toHaveAccessibleDescription(expect.stringContaining(text) as string);
  }
}
const COUNT = '태아 수';
const WITHDRAW = '동의 철회하고 지우기';
const button = (name: string) => screen.getByRole('button', { name });

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  collect('on');
  await api(DRAFT, 'DELETE');
  await api('/auth/login', 'POST', { email: 'member@example.com', password: 'mock-password' });
  writes.length = 0;
});
afterEach(() => {
  delete document.documentElement.dataset.unborn;
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const saveProfile = async (body: Profile) => {
  await api(PROFILE, 'PUT', body);
  writes.length = 0;
};
const openHousehold = async () => {
  signInScreen();
  const opened = openScreen('/profile/edit/household');
  await screen.findByRole('button', { name: '가족 추가' });
  return opened;
};

it('동의를 미리 고르지 않고, 거부해도 태아 수 없이 확인일까지 저장한다', async () => {
  const { user } = await openHousehold();
  expect(screen.getByLabelText(CONSENT)).not.toBeChecked();
  expect(screen.queryByLabelText(COUNT)).toBeNull();
  expectNotice('직접 지우거나 탈퇴할 때까지 보관합니다.');
  const status = within(screen.getByRole('radiogroup', { name: '현재 혼인 상태' }));
  await user.click(status.getByLabelText('미혼'));
  await user.type(screen.getByLabelText('세대원 수'), '1');
  await user.type(screen.getByLabelText('자녀 수'), '0');
  const complete = screen.getByRole('radiogroup', { name: '등본에 있는 가족을 모두 적었나요?' });
  await user.click(within(complete).getByLabelText('예'));
  await user.click(screen.getByLabelText(/오늘 기준으로 모두 확인했어요/));
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(writes[0]?.body.unbornChildCount ?? null).toBeNull();
  expect((await profile()).factConfirmationDates?.householdConfirmedOn).toBeTruthy();
});

it('동의한 뒤에만 입력받아 저장하고, 저장 전에 동의를 풀면 보내지 않는다', async () => {
  const { user, router } = await openHousehold();
  await user.click(screen.getByLabelText(CONSENT));
  await user.selectOptions(screen.getByLabelText(COUNT), '2명');
  await user.click(screen.getByLabelText(CONSENT));
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await profile()).unbornChildCount ?? null).toBeNull();
  expect(screen.queryByText(COUNT)).toBeNull();

  await router.navigate('/profile/edit/household');
  await user.click(await screen.findByLabelText(CONSENT));
  await user.selectOptions(screen.getByLabelText(COUNT), '2명');
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect((await profile()).unbornChildCount).toBe(2);
  expect(await screen.findByText(COUNT)).toBeVisible();
});

it('회원이 철회하면 저장을 누르지 않아도 태아 수만 바로 지우고, 고치던 답은 남긴다', async () => {
  await saveProfile({ unbornChildCount: 1, childCount: 1, maritalStatus: 'MARRIED' });
  const { user, router } = await openHousehold();
  expect(screen.getByLabelText(COUNT)).toHaveValue('1');
  await user.type(screen.getByLabelText('세대원 수'), '3');
  await user.click(button(WITHDRAW));
  await screen.findByText('동의를 철회하고 저장된 태아 수를 지웠습니다.');
  const stored = await profile();
  expect(stored.unbornChildCount ?? null).toBeNull();
  expect(stored).toMatchObject({ childCount: 1, maritalStatus: 'MARRIED' });
  expect(stored.householdSize).toBeUndefined();
  expect(screen.getByLabelText(CONSENT)).not.toBeChecked();
  expect(screen.getByLabelText(CONSENT)).toHaveFocus();

  // 이어서 저장해도 버전이 맞고 태아 수가 되살아나지 않습니다.
  await user.click(button('저장'));
  await waitFor(() => expect(router.state.location.pathname).toBe('/profile'));
  expect(await profile()).toMatchObject({ householdSize: 3 });
  expect((await profile()).unbornChildCount ?? null).toBeNull();
});

it('철회 요청이 실패하면 지웠다고 하지 않는다', async () => {
  await saveProfile({ unbornChildCount: 1 });
  const { user } = await openHousehold();
  server.use(
    http.put(`/api/v1${PROFILE}`, () =>
      HttpResponse.json({ code: 'INTERNAL_ERROR' }, { status: 500 }),
    ),
  );
  await user.click(button(WITHDRAW));
  await screen.findByRole('alert');
  expect(screen.queryByText(/지웠습니다/)).toBeNull();
  expect(screen.getByLabelText(COUNT)).toHaveValue('1');
  expect(button(WITHDRAW)).toBeVisible();
});

it('받지 않는 환경에서는 묻지 않고, 전에 저장한 값이 있어도 저장이 막히지 않는다', async () => {
  collect('off');
  await saveProfile({ unbornChildCount: 1, childCount: 1 });
  const { user } = await openHousehold();
  expect(screen.queryByLabelText(CONSENT)).toBeNull();
  expect(screen.getByText(/지금은 태아 수를 받지 않습니다/)).toBeVisible();
  await user.click(button('저장'));
  await screen.findByText('저장했습니다.');
  expect(writes[0]?.body).not.toHaveProperty('unbornChildCount');
});

it('다자녀 조건에 태아 수만 비어 있으면 동의 질문으로 보낸다', async () => {
  const [first] = eligibility.checks;
  const check = { ...first, conditionCode: 'SP-MULTI', label: '다자녀', status: 'NOT_ANSWERED' };
  server.use(
    http.post('/api/v1/announcements/1024/supplies/2050/eligibility', () =>
      HttpResponse.json({ ...eligibility, checks: [check] }),
    ),
  );
  await saveProfile({
    maritalStatus: 'MARRIED',
    householdMembersComplete: true,
    factConfirmationDates: { householdConfirmedOn: '2026-01-02' },
  });
  signInScreen();
  const { user } = openScreen('/analysis/1024/2050/3101');
  await user.click(await screen.findByRole('link', { name: '다자녀 답하기' }));
  const consent = await screen.findByLabelText(CONSENT);
  await waitFor(() => expect(consent).toHaveFocus());
});

const next = () => button('계속');
/** 생년월일 → 지역 → 해외 체류 다음이 태아 수입니다. */
async function openGuestQuestion() {
  const opened = openScreen('/profile');
  await screen.findByLabelText('생년월일 년');
  await waitFor(() => expect(next()).toBeEnabled());
  while (!screen.queryByRole('heading', { name: '뱃속의 아이가 있나요?' })) {
    await opened.user.click(next());
  }
  return opened;
}
async function finishGuest(user: ReturnType<typeof openScreen>['user']) {
  while (!screen.queryByRole('button', { name: '임시 저장' })) await user.click(next());
  await user.click(button('임시 저장'));
}

it('비회원도 동의한 뒤에만 답하고, 쓰임과 바뀌는 보유 기간을 안내받는다', async () => {
  const { user } = await openGuestQuestion();
  expect(screen.getByText(/추가 정보에서 가구 정보도 답해야/)).toBeVisible();
  expectNotice(
    '처음 저장한 때부터 7일 동안, 계정으로 옮기면 직접 지우거나 탈퇴할 때까지 보관합니다.',
  );
  expect(screen.queryByLabelText(COUNT)).toBeNull();
  expect(screen.getByLabelText(CONSENT)).not.toBeChecked();
  await user.click(screen.getByLabelText(CONSENT));
  await user.selectOptions(screen.getByLabelText(COUNT), '0명');
  await finishGuest(user);
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]?.body).toEqual({ unbornChildCount: 0 });
});

it('비회원이 철회하면 저장된 답변에서 태아 수만 바로 지운다', async () => {
  const answers: GuestAnswers = { birthDate: '1990-01-01', unbornChildCount: 1 };
  await api(DRAFT, 'POST', answers);
  writes.length = 0;
  const { user } = await openGuestQuestion();
  expect(screen.getByLabelText(COUNT)).toHaveValue('1');
  await user.click(button(WITHDRAW));
  await screen.findByText('동의를 철회하고 저장된 태아 수를 지웠습니다.');
  expect(await draft()).toEqual({ birthDate: '1990-01-01' });
  expect(screen.getByLabelText(CONSENT)).not.toBeChecked();
});

it('철회에 실패하면 다음 질문으로 넘어가도 지우지 못했다는 안내가 남는다', async () => {
  await api(DRAFT, 'POST', { unbornChildCount: 1 });
  const { user } = await openGuestQuestion();
  server.use(
    http.put('/api/v1/guest/draft', () =>
      HttpResponse.json({ code: 'UPSTREAM_UNAVAILABLE' }, { status: 502 }),
    ),
  );
  await user.click(button(WITHDRAW));
  const status = document.querySelector('#draft-status')!;
  await waitFor(() => expect(status).toHaveAttribute('data-tone', 'error'));
  const failure = status.textContent;
  expect(failure).not.toBe('');
  await user.click(next());
  expect(screen.queryByRole('heading', { name: '뱃속의 아이가 있나요?' })).toBeNull();
  expect(status).toHaveTextContent(failure);
  expect((await draft()).unbornChildCount).toBe(1);
});

it('철회할 때 임시 답변이 이미 만료됐으면 화면의 값도 비운다', async () => {
  await api(DRAFT, 'POST', { unbornChildCount: 1 });
  const { user } = await openGuestQuestion();
  await api(DRAFT, 'DELETE');
  await user.click(button(WITHDRAW));
  await screen.findByText('저장된 답변이 이미 지워졌습니다.');
  expect(screen.getByLabelText(CONSENT)).not.toBeChecked();
});

it('받지 않는 환경의 비회원에게는 묻지 않고, 전에 저장한 값도 보내지 않는다', async () => {
  collect('off');
  await api(DRAFT, 'POST', { birthDate: '1990-01-01', unbornChildCount: 1 });
  writes.length = 0;
  const { user } = openScreen('/profile');
  await waitFor(() => expect(screen.getByLabelText('생년월일 년')).toHaveValue('1990'));
  await finishGuest(user);
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(writes[0]?.body).toEqual({ birthDate: '1990-01-01' });
});

it.each([
  ['on', /태아 수도 함께 옮깁니다/, 1],
  ['off', /태아 수는 빼고 옮깁니다/, undefined],
] as const)(
  '수집이 %s일 때 이관하면 태아 수 처리를 알리고 옮긴다',
  async (setting, note, count) => {
    collect(setting);
    await api(DRAFT, 'POST', { birthDate: '1990-01-01', unbornChildCount: 1 });
    signInScreen();
    const { user } = openScreen('/profile/import');
    expect(await screen.findByText(note)).toBeVisible();
    await user.click(screen.getByLabelText('입력하신 정보를 계정에 저장합니다'));
    await user.click(button('계정으로 가져오기'));
    await screen.findByText('저장한 답변을 계정으로 옮겼습니다.');
    const saved = await profile();
    expect(saved.birthDate).toBe('1990-01-01');
    expect(saved.unbornChildCount).toBe(count);
  },
);
