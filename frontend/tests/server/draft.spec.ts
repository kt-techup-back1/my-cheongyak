import type { Page } from '@playwright/test';
import {
  expect,
  expectNoOverflow,
  fillDate,
  nextQuestion,
  test,
  waitForDraft,
  setServerSetting,
} from '../fixtures';

const DRAFT = {
  birthDate: '1990-01-01',
  residence: {
    current: { sidoCode: '11' },
    overseasStayExceeded: 'NO',
    continuousSince: [{ level: 'SIDO', regionCode: '11', since: '2024-11-13' }],
  },
  subscriptionAccount: {
    type: 'HOUSING_SUBSCRIPTION_SAVINGS',
    qualifyingJoinedOn: '2020-01-01',
    recognizedAmountWon: 3_000_000,
  },
};
/** 브라우저와 쿠키를 공유하는 요청으로 답변을 미리 저장합니다. */
async function saveDraft(page: Page, baseURL: string | undefined, draft: object = DRAFT) {
  const response = await page.request.post('/api/v1/guest/draft', {
    data: draft,
    headers: { origin: baseURL ?? '' },
  });
  expect(response.status()).toBe(201);
}
const save = (page: Page) => page.getByRole('button', { name: '임시 저장', exact: true }).click();
const skip = async (page: Page, count: number) => {
  for (let step = 0; step < count; step += 1) await nextQuestion(page);
};

test('질문을 오가며 답변을 저장하고 복원한다', async ({ page }) => {
  await page.goto('/profile');
  await fillDate(page, '생년월일', ['1999', '04', '20']);
  await nextQuestion(page);
  await page.getByRole('radio', { name: '경기도' }).check();
  await page.getByRole('button', { name: '뒤로', exact: true }).click();
  await expect(page.getByLabel('생년월일 년', { exact: true })).toHaveValue('1999');
  await nextQuestion(page);
  await expect(page.getByRole('radio', { name: '경기도' })).toBeChecked();
  // 거주 시작일과 국외 체류는 비워 두고 통장 질문으로 이동합니다.
  await skip(page, 3);
  await expect(page.getByRole('heading', { name: '청약통장 정보' })).toBeVisible();
  const unsure = page.getByRole('radio', { name: '정확히 모르겠어요.', exact: true });
  await unsure.check();
  await expect(page.getByText('질문 5 / 7', { exact: true })).toBeVisible();
  await nextQuestion(page);
  const joined = page.getByRole('heading', { name: '청약통장에 언제 가입하셨나요?' });
  await expect(joined).toBeVisible();
  await page.getByRole('button', { name: '뒤로', exact: true }).click();
  await expect(unsure).toBeChecked();
  await page.getByRole('radio', { name: '주택청약종합저축' }).check();
  await nextQuestion(page);
  await expect(joined).toBeVisible();
  await nextQuestion(page);
  // 0원은 답하지 않은 것과 다른 답변이므로 그대로 저장합니다.
  await page.getByLabel('예치금').fill('0');
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  await page.getByRole('button', { name: '서비스 모드', exact: true }).click();
  await expect(page.getByLabel('예치금')).toHaveValue('0');

  const saved = waitForDraft(page, 'POST');
  await save(page);
  const response = await saved;
  expect(response.status()).toBe(201);
  expect(response.request().postDataJSON()).toMatchObject({
    birthDate: '1999-04-20',
    subscriptionAccount: { depositWon: 0 },
  });
  // 저장 직후에는 공고 탐색의 후보 탭으로 이동합니다.
  await expect(page).toHaveURL('/explore');
  await expect(page.locator('[data-group="candidate"][aria-pressed="true"]')).toBeAttached();

  await page.goto('/profile');
  await page.getByRole('button', { name: '저장 답변 복원' }).click();
  await expect(page.getByText(/복원했습니다/)).toBeVisible();
  await expect(page.getByLabel('생년월일 년', { exact: true })).toHaveValue('1999');
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  await expect(page.locator('#inspection-panel')).not.toContainText('1999-04-20');
  await page.getByRole('button', { name: '서비스 모드', exact: true }).click();
  await page.getByRole('link', { name: '홈', exact: true }).click();
  await page.getByRole('link', { name: '저장한 답변 이어보기' }).click();
  await expect(page.getByText(/복원했습니다/)).toBeVisible();
  await expect(page.getByLabel('생년월일 일', { exact: true })).toHaveValue('20');
  await page.getByRole('button', { name: '저장 답변 삭제' }).click();
  await expect(page.getByText('저장한 답변을 삭제했습니다.')).toBeVisible();
});

test('답변 없음 → 저장 → 분석 → 수정 → 재분석', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/analysis');
  await page.getByLabel('공고 번호').fill('1024');
  await page.getByRole('button', { name: '공고 불러오기' }).click();
  const supply = page.getByLabel('공급 유형');
  const model = page.getByLabel('주택형');
  await expect(supply).toHaveValue('2050');
  await expect(model).toHaveValue('3101');
  const run = page.getByRole('button', { name: '자격 분석하기' });
  await run.click();
  await expect(page.getByText('저장한 답변이 없거나 만료됐습니다.')).toBeVisible();
  await page.getByRole('link', { name: '청약 정보 입력하기' }).click();

  await fillDate(page, '생년월일', ['1990', '01', '01']);
  await nextQuestion(page);
  await page.getByRole('radio', { name: '서울특별시' }).check();
  await nextQuestion(page);
  await fillDate(page, '현재 시도 계속 거주 시작일', ['2024', '11', '13']);
  await nextQuestion(page);
  await page.getByRole('radio', { name: '아니요' }).check();
  await nextQuestion(page);
  await page.getByRole('radio', { name: '주택청약종합저축' }).check();
  await nextQuestion(page);
  await fillDate(page, '청약통장 가입일 (가입기간 산정 시작일)', ['2020', '01', '01']);
  await nextQuestion(page);
  await page.getByLabel('예치금').fill('300');
  const created = waitForDraft(page, 'POST');
  await save(page);
  const response = await created;
  expect(response.status()).toBe(201);
  // 예치금은 만원 단위로 입력받아 원 단위로 전송합니다.
  expect(response.request().postDataJSON()).toMatchObject({
    subscriptionAccount: { depositWon: 3_000_000 },
  });
  // 자격 분석에서 답변을 입력하러 왔다면 저장 후 보던 분석으로 돌아갑니다.
  await expect(page).toHaveURL('/analysis/1024/2050/3101');

  const result = page.getByRole('region', { name: '분석 결과' });
  const condition = (code: string) => result.locator(`[data-condition="${code}"]`);
  await expect(result.getByText('추가 확인 필요')).toBeVisible();
  for (const code of ['MINIMUM_ADULT_AGE', 'APPLICATION_RESIDENCE', 'SUBSCRIPTION_ACCOUNT_TYPE']) {
    await expect(condition(code).getByText('충족', { exact: true })).toBeVisible();
  }
  // 회원과 같은 판정이라, 확인일이 없는 예치금은 추정하지 않고 확인할 질문으로 보냅니다.
  const amount = condition('SUBSCRIPTION_ACCOUNT_AMOUNT');
  const confirmAccount = async (fill?: () => Promise<void>) => {
    await expect(amount.getByText('답변 없음', { exact: true })).toBeVisible();
    await amount.getByRole('link', { name: '청약통장 예치금 확인일 남기기' }).click();
    await expect(page.getByLabel('예치금')).toBeVisible();
    await fill?.();
    await page.getByLabel(/오늘 기준으로 모두 확인했어요/).check();
    await page.getByRole('button', { name: '저장', exact: true }).click();
    await expect(page).toHaveURL('/analysis/1024/2050/3101');
  };
  await confirmAccount(async () => {
    await page.getByLabel('시·군·구').selectOption({ label: '영등포구' });
    await page.getByLabel('통장 가입일').fill('2020-01-01');
    await page.getByLabel('인정 납입 회차').fill('60');
    await page.getByLabel('인정 납입 금액').fill('600');
  });
  await expect(amount.getByText('충족', { exact: true })).toBeVisible();
  await expect(result.getByText('해당지역', { exact: true })).toBeVisible();
  await expect(
    condition('SUBSCRIPTION_ACCOUNT_AMOUNT').getByRole('link', { name: /근거 공고문/ }),
  ).toHaveCount(1);

  await page.getByRole('link', { name: '답변 수정' }).click();
  await expect(page.getByText(/복원했습니다/)).toBeVisible();
  await expect(page.getByLabel('생년월일 년', { exact: true })).toHaveValue('1990');
  await skip(page, 6);
  await expect(page.getByLabel('예치금')).toHaveValue('300');
  await page.getByLabel('예치금').fill('299');
  const replaced = waitForDraft(page, 'PUT');
  await save(page);
  expect((await replaced).status()).toBe(200);
  await expect(page).toHaveURL('/analysis/1024/2050/3101');
  // 금액을 바꾸면 전에 남긴 확인일이 맞지 않으므로 다시 확인한 뒤 판정합니다.
  await confirmAccount();
  await expect(amount.getByText('미충족', { exact: true })).toBeVisible();

  // 선택을 바꾸면 이전 결과를 지웁니다.
  await model.selectOption('');
  await expect(result.locator('[data-condition]')).toHaveCount(0);
  await run.click();
  await expect(
    result.getByText('주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.'),
  ).toBeVisible();
  for (const code of ['TYPE', 'PERIOD', 'AMOUNT']) {
    await expect(
      condition(`SUBSCRIPTION_ACCOUNT_${code}`).getByText('답변 없음', { exact: true }),
    ).toBeVisible();
  }
  await supply.selectOption({ label: '다자녀' });
  await model.selectOption('3101');
  await run.click();
  await expect(condition('SP-MULTI').getByText('답변 없음', { exact: true })).toBeVisible();
  await supply.selectOption({ label: '일반공급' });
  await run.click();
  await expect(condition('MINIMUM_ADULT_AGE')).toBeVisible();
  await expectNoOverflow(page, [320, 390]);

  await page.route(/\/api\/v1\/announcements\/1024\/supplies\//, (route) =>
    route.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' } }),
  );
  await run.click();
  await expect(page.getByText('선택한 공급 유형·주택형을 찾을 수 없습니다.')).toBeVisible();
  await page.unrouteAll({ behavior: 'wait' });
  await page.goto('/notice/1024');
  await page.getByRole('link', { name: '내 자격 분석하기' }).click();
  await expect(supply).toBeVisible();
});

test('답변을 고쳐 저장하면 탐색에서 공고를 분류한다', async ({ page, baseURL }) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  const saveToExplore = async () => {
    await expect(page.getByText(/복원했습니다/)).toBeVisible();
    await skip(page, 6);
    const replaced = waitForDraft(page, 'PUT');
    await save(page);
    expect((await replaced).status()).toBe(200);
    await expect(page).toHaveURL('/explore');
    await expect(page.locator('[data-group="candidate"][aria-pressed="true"]')).toBeVisible();
    await expect(page.locator('.notice-eligibility-badge').first()).toBeVisible();
  };
  await saveDraft(page, baseURL);
  await page.goto('/notice/1024');
  await page.getByRole('link', { name: '내 청약 준비' }).first().click();
  await page.getByRole('link', { name: '내 청약 정보', exact: true }).click();
  await saveToExplore();
  await page.getByRole('link', { name: '홈', exact: true }).click();
  await page.getByRole('link', { name: '저장한 답변 이어보기' }).click();
  await saveToExplore();

  // 분석에서 뒤로 가면 보던 화면이 다시 열립니다.
  await page.goto('/analysis/1024/2050/3101');
  await expect(page.locator('[data-condition]').first()).toBeVisible();
  await page.goBack();
  await expect(page).toHaveURL('/explore');
});

test('판단이 보류된 공고는 미충족으로 표시하지 않고 이유와 확인할 항목을 보여준다', async ({
  page,
  baseURL,
}) => {
  await saveDraft(page, baseURL, {
    birthDate: '1990-01-01',
    residence: {
      current: { sidoCode: '41' },
      overseasStayExceeded: 'NO',
      continuousSince: [{ level: 'SIDO', regionCode: '41', since: '2015-01-01' }],
    },
  });
  await page.goto('/');
  await page.getByRole('searchbox', { name: '지역 검색' }).fill('문래');
  await page.getByRole('button', { name: '공고 검색', exact: true }).click();
  const results = page.locator('#results');
  await expect(results.locator('.notice-row')).toHaveCount(1);
  await expect(results.locator('.notice-eligibility-badge')).toHaveText('추가 정보 필요');
  await expect(results.getByText('내 청약 정보에 답하지 않은 항목이 있습니다.')).toBeVisible();
  await results.getByText(/^확인할 항목 \d+건/).click();
  await expect(results.locator('.notice-checks li').first()).toBeVisible();
  // 시설 데이터가 없는 동안에는 없다고 하지 않고 확인 전이라고 알립니다.
  await expect(results.getByText(/생활시설까지의 거리는 아직 확인하지 않았습니다/)).toBeVisible();
  await expect(results).not.toContainText('선호 시설 없음');
  await expect(results.locator('.notice-row')).toHaveAttribute('href', /^\/analysis\/1024\//);
});

test('답변을 열지 않는 환경에서는 개인 API를 부르지 않는다', async ({ page }) => {
  const personal: string[] = [];
  page.on('request', (request) => {
    if (/\/guest\/draft|\/eligibility|\/recommendations/.test(request.url()))
      personal.push(request.url());
  });
  await setServerSetting(page, 'data-draft="on"', 'data-draft="off"');
  await page.goto('/analysis/1024/2050/3101');
  await expect(page.getByText('이 환경에서는 자격 분석을 사용할 수 없습니다.')).toBeVisible();
  await page.goto('/notice/1024');
  await expect(page.getByRole('heading', { name: '해링턴 플레이스 문래', level: 1 })).toBeVisible();
  await expect(page.getByRole('link', { name: /자격 분석/ })).toHaveCount(0);
  await page.goto('/explore');
  await expect(page.locator('.notice-row').first()).toBeVisible();
  expect(personal).toEqual([]);
});

test('입력하던 답변을 잃지 않고 처리방침을 새 창에서 확인한다', async ({ page }) => {
  await page.goto('/profile');
  await fillDate(page, '생년월일', ['1999', '04', '20']);
  for (const place of [page.getByRole('main'), page.getByRole('contentinfo')]) {
    const opened = page.waitForEvent('popup');
    await place.getByRole('link', { name: '개인정보 처리방침(새 창)' }).press('Enter');
    const policy = await opened;
    await expect(policy).toHaveURL('/privacy');
    await expect(
      policy.getByRole('heading', { level: 1, name: '개인정보 처리방침' }),
    ).toBeVisible();
    await policy.close();
  }
  await expect(page.getByLabel('생년월일 년', { exact: true })).toHaveValue('1999');
});

test('비회원이 가구·주택까지 답하면 로그인하지 않아도 특별공급 조건이 확정된다', async ({
  page,
}) => {
  const save = async () => {
    await page.getByRole('button', { name: '저장', exact: true }).click();
    await expect(page.getByText('저장했습니다.')).toBeVisible();
    await expect(page).toHaveURL('/profile/details');
  };
  const answer = (name: string, value: string) =>
    page.getByRole('radiogroup', { name }).getByLabel(value, { exact: true }).check();
  await page.goto('/profile');
  await page.getByRole('link', { name: '추가 정보 입력하기' }).click();
  await page.getByRole('link', { name: '가구 수정' }).click();
  await answer('현재 혼인 상태', '이혼');
  await page.getByLabel('세대원 수').fill('3');
  await page.getByLabel('자녀 수').fill('2');
  for (const [index, birthDate] of ['2020-05-05', '2022-05-05'].entries()) {
    await page.getByRole('button', { name: '가족 추가' }).click();
    const child = page.getByRole('group', { name: `가족 ${index + 1}`, exact: true });
    await child.getByLabel('가족 생년월일').fill(birthDate);
    for (const [name, value] of [
      ['나와 같은 주민등록등본에 있나요?', '예'],
      ['입양한 자녀인가요?', '아니요'],
    ] as const) {
      await child.getByRole('radiogroup', { name }).getByLabel(value, { exact: true }).check();
    }
  }
  await answer('등본에 있는 가족을 모두 적었나요?', '예');
  await page.getByLabel(/오늘 기준으로 모두 확인했어요/).check();
  await save();
  await page.goto('/analysis/1024/2052/3101');
  const children = page.locator('[data-condition="SP-MULTI"]');
  await expect(children.getByText('충족', { exact: true })).toBeVisible();
  await expectNoOverflow(page, [320, 390]);
  // 브라우저를 닫지 않고 지우면 가족 정보도 함께 사라집니다.
  await page.goto('/profile');
  await page.getByRole('button', { name: '저장 답변 삭제' }).click();
  await expect(page.getByText('저장한 답변을 삭제했습니다.')).toBeVisible();
  await page.goto('/profile/details');
  await expect(page.getByRole('region', { name: '가구' })).not.toContainText('2명');
});
