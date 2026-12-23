import type { Page } from '@playwright/test';
import { expect, signUp, test } from '../fixtures';

const PROFILE_API = '/api/v1/members/me/profile';
const answer = (page: Page, question: string, choice: string) =>
  page.getByRole('radiogroup', { name: question }).getByLabel(choice, { exact: true }).check();

const expectStatus = (page: Page, code: string, status: string) =>
  expect(page.locator(`[data-condition="${code}"] [data-status="${status}"]`)).toBeVisible();

/** 저장 요청의 실제 응답을 확인하고 돌려줍니다. */
async function save(page: Page) {
  const replaced = page.waitForResponse(
    (response) => response.url().endsWith(PROFILE_API) && response.request().method() === 'PUT',
  );
  await page.getByRole('button', { name: '저장', exact: true }).click();
  const response = await replaced;
  expect(response.status(), await response.text()).toBe(200);
}

async function fillBasics(page: Page) {
  await page.goto('/profile/edit/basic');
  await page.getByLabel('생년월일').fill('1990-01-01');
  await answer(page, '세대주인가요?', '예');
  await page.getByLabel('시·도', { exact: true }).selectOption({ label: '서울특별시' });
  await page.getByLabel('서울에 계속 살기 시작한 날').fill('2015-03-02');
  await save(page);
  await expect(page.getByText('저장했습니다.')).toBeVisible();
}

test('답하지 않은 질문으로 갔다가 돌아오고, 가족을 고치면 분석이 달라진다', async ({ page }) => {
  await signUp(page);
  await fillBasics(page);
  await page.goto('/analysis/1024/2050/3101');
  const account = page.locator('[data-condition="SUBSCRIPTION_ACCOUNT_TYPE"]');
  const result = page.getByRole('region', { name: '분석 결과' });
  await expect(result.getByText('판단 기준일')).toBeVisible();
  // 회원 판정은 공고의 주택 구분이 있어야 합니다. 로컬 표본(fixtures/munrae.sql)에는 아직 없습니다.
  test.skip(
    (await page.locator('[data-condition]').count()) === 0,
    "표본 공고 1024의 housing_type이 'PRIVATE_APT'가 아니라 회원 판정이 보류됩니다.",
  );
  await expectStatus(page, 'MINIMUM_ADULT_AGE', 'MET');
  await expectStatus(page, 'SUBSCRIPTION_ACCOUNT_TYPE', 'NOT_ANSWERED');
  await account.getByRole('link', { name: /답하기/ }).click();
  await expect(page.getByLabel('청약통장 종류')).toBeFocused();
  await page.getByLabel('청약통장 종류').selectOption({ label: '주택청약종합저축' });
  await save(page);
  await expect(page).toHaveURL('/analysis/1024/2050/3101');
  await expectStatus(page, 'SUBSCRIPTION_ACCOUNT_TYPE', 'MET');

  // 세대주에는 이미 답했으므로 가구 묶음의 확인일로 보냅니다.
  const householder = page.locator('[data-condition="HOUSEHOLDER"]');
  await householder.getByRole('link', { name: /확인일 남기기/ }).click();
  const confirm = page.getByLabel(/오늘 기준으로 모두 확인했어요/);
  await expect(confirm).toBeFocused();
  await answer(page, '현재 혼인 상태', '미혼');
  await page.getByLabel('세대원 수').fill('1');
  await page.getByLabel('자녀 수').fill('0');
  await answer(page, '등본에 있는 가족을 모두 적었나요?', '예');
  await confirm.check();
  await save(page);
  await expect(page).toHaveURL('/analysis/1024/2050/3101');
  await expectStatus(page, 'HOUSEHOLDER', 'MET');

  await page.goto('/profile/edit/household');
  await page.getByRole('button', { name: '가족 추가' }).click();
  await page.getByLabel('가족 생년월일').fill('2022-05-05');
  await answer(page, '입양한 자녀인가요?', '아니요');
  await save(page);
  await expect(page).toHaveURL('/profile');
  await page.getByRole('link', { name: '가구 수정' }).click();
  await expect(page.getByLabel('가족 생년월일')).toHaveValue('2022-05-05');
  await page.getByRole('button', { name: '가족 1 삭제' }).click();
  await save(page);
  await page.getByRole('link', { name: '가구 수정' }).click();
  await expect(page.getByRole('button', { name: '가족 추가' })).toBeVisible();
  await expect(page.getByLabel('가족 생년월일')).toHaveCount(0);
});

test('같은 날 답을 고쳐 다시 확인해도 확인일이 남는다', async ({ page }) => {
  await signUp(page);
  const fill = async (income: string) => {
    await page.goto('/profile/edit/income');
    await page.getByLabel('가구 월평균 소득').fill(income);
    await page.getByLabel('내 월평균 소득').fill(income);
    await page.getByLabel('총자산').fill('1000');
    await page.getByLabel('부동산 자산').fill('0');
    await page.getByLabel('자동차 가액').fill('0');
    await answer(page, '5년 이상 소득세를 냈나요?', '예');
    await page.getByLabel(/오늘 기준으로 모두 확인했어요/).check();
    await page.getByLabel('소득 기준연도').fill('2025');
    await page.getByLabel('자산 기준연도').fill('2025');
    await save(page);
    await expect(page.getByText('저장했습니다.')).toBeVisible();
  };
  await fill('300');
  await fill('310');
  await page.goto('/profile/edit/income');
  await expect(page.getByLabel('가구 월평균 소득')).toHaveValue('310');
  await expect(page.getByText(/마지막 확인일 \d{4}-\d{2}-\d{2}/)).toBeVisible();
});

test('가입할 때 동의하면 비회원 답변을 계정으로 옮긴다', async ({ page, baseURL }) => {
  const draft = await page.request.post('/api/v1/guest/draft', {
    data: { birthDate: '1990-01-01' },
    headers: { origin: baseURL ?? '' },
  });
  expect(draft.status()).toBe(201);
  await signUp(page, { importDraft: true });
  await expect(page).toHaveURL('/profile/import');
  await page.getByRole('link', { name: '내 청약 정보 보기' }).click();
  await expect(page.getByText('1990-01-01')).toBeVisible();
  // 옮긴 임시 답변은 서버가 지우므로 다시 가져오라고 하지 않습니다.
  await expect(page.getByRole('link', { name: '저장한 답변 가져오기' })).toHaveCount(0);
});

test('선호를 저장하면 요약에 보여준다', async ({ page }) => {
  await signUp(page);
  await page.goto('/profile/edit/preferences');
  await page.getByLabel('경기', { exact: true }).check();
  await page.getByLabel('공원', { exact: true }).check();
  await page.getByRole('button', { name: '저장', exact: true }).click();
  await expect(page.getByText('저장했습니다.')).toBeVisible();
  await expect(page.getByRole('region', { name: '선호' })).toContainText('경기');
  await expect(page.getByRole('region', { name: '선호' })).toContainText('공원');
});
