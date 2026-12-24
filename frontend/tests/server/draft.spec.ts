import type { Page } from '@playwright/test';
import {
  expect,
  expectNoOverflow,
  fillDate,
  LIST_API,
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
  await page.getByLabel('인정 금액').fill('0');
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  await page.getByRole('button', { name: '서비스 모드', exact: true }).click();
  await expect(page.getByLabel('인정 금액')).toHaveValue('0');

  const saved = waitForDraft(page, 'POST');
  await save(page);
  const response = await saved;
  expect(response.status()).toBe(201);
  expect(response.request().postDataJSON()).toMatchObject({
    birthDate: '1999-04-20',
    subscriptionAccount: { recognizedAmountWon: 0 },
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
  await page.getByLabel('인정 금액').fill('300');
  const created = waitForDraft(page, 'POST');
  await save(page);
  const response = await created;
  expect(response.status()).toBe(201);
  // 인정 금액은 만원 단위로 입력받아 원 단위로 전송합니다.
  expect(response.request().postDataJSON()).toMatchObject({
    subscriptionAccount: { recognizedAmountWon: 3_000_000 },
  });
  // 자격 분석에서 답변을 입력하러 왔다면 저장 후 보던 분석으로 돌아갑니다.
  await expect(page).toHaveURL('/analysis/1024/2050/3101');

  const result = page.getByRole('region', { name: '분석 결과' });
  const condition = (code: string) => result.locator(`[data-condition="${code}"]`);
  await expect(result.getByText('추가 확인 필요')).toBeVisible();
  await expect(result.locator('[data-condition]')).toHaveCount(6);
  await expect(result.locator('[data-status="MET"]')).toHaveCount(6);
  await expect(result.getByText('해당지역', { exact: true })).toBeVisible();
  await expect(
    condition('SUBSCRIPTION_ACCOUNT_AMOUNT').getByRole('link', { name: /근거 공고문/ }),
  ).toHaveCount(1);

  await page.getByRole('link', { name: '답변 수정' }).click();
  await expect(page.getByText(/복원했습니다/)).toBeVisible();
  await expect(page.getByLabel('생년월일 년', { exact: true })).toHaveValue('1990');
  await skip(page, 6);
  await expect(page.getByLabel('인정 금액')).toHaveValue('300');
  await page.getByLabel('인정 금액').fill('299');
  const replaced = waitForDraft(page, 'PUT');
  await save(page);
  expect((await replaced).status()).toBe(200);
  await expect(page).toHaveURL('/analysis/1024/2050/3101');
  await expect(
    condition('SUBSCRIPTION_ACCOUNT_AMOUNT').getByText('미충족', { exact: true }),
  ).toBeVisible();

  // 선택을 바꾸면 이전 결과를 지웁니다.
  await model.selectOption('');
  await expect(result.locator('[data-condition]')).toHaveCount(0);
  await run.click();
  await expect(
    result.getByText('주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.'),
  ).toBeVisible();
  await expect(result.locator('[data-status="NOT_ANSWERED"]')).toHaveCount(3);
  await supply.selectOption({ label: '다자녀' });
  await model.selectOption('3101');
  await run.click();
  await expect(
    result.getByText('이 공급 유형은 아직 조건별 분석을 지원하지 않습니다.'),
  ).toBeVisible();
  await expect(result.locator('[data-condition]')).toHaveCount(0);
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
    // 로컬 표본의 첫 페이지에는 후보가 없을 수 있어 전체 탭에서 분류 배지를 확인합니다.
    await page.locator('[data-group="all"]').click();
    const badges = page.locator('.notice-eligibility-badge');
    await expect(badges.first()).toBeVisible();
    await expect(page.locator('.notice-eligibility-badge[data-bucket="pending"]')).toHaveCount(0);
    await expect(badges.filter({ hasText: '분석 실패' })).toHaveCount(0);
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

test('해당지역 우선이 아니어도 신청할 수 있는 공고는 후보로 보여준다', async ({
  page,
  baseURL,
}) => {
  // 목록만 한 건으로 줄이고, 답변과 자격 분석은 실제 서버를 씁니다.
  const item = {
    id: '1024',
    title: '해링턴 플레이스 문래',
    region: 'SEOUL',
    supplyTypes: ['GENERAL'],
    noticeDate: '2026-11-13',
  };
  await page.route(LIST_API, (route) =>
    route.fulfill({ json: { items: [item], page: 0, size: 20, totalElements: 1 } }),
  );
  await saveDraft(page, baseURL, {
    birthDate: '1990-01-01',
    residence: {
      current: { sidoCode: '41' },
      overseasStayExceeded: 'NO',
      continuousSince: [{ level: 'SIDO', regionCode: '41', since: '2015-01-01' }],
    },
  });
  await page.goto('/explore');
  await page.locator('[data-group="candidate"]').click();
  const row = page.locator('.notice-row');
  await expect(row.locator('.notice-eligibility-badge')).toHaveText('충족 2건 · 확인 필요');
  await expect(row.locator('.notice-priority-badge')).toHaveText('수도권 기타지역');
  await page.locator('[data-group="excluded"]').click();
  await expect(row).toHaveCount(0);
});

test('답변을 열지 않는 환경에서는 개인 API를 부르지 않는다', async ({ page }) => {
  const personal: string[] = [];
  page.on('request', (request) => {
    if (/\/guest\/draft|\/eligibility/.test(request.url())) personal.push(request.url());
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
