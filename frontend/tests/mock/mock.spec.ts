import { expect, nextQuestion, test } from '../fixtures';

/** 서버 없이 화면을 개발하는 모드의 확인입니다. 실제 연동의 근거로 쓰지 않습니다. */
test('Mock 응답임을 항상 표시하고 서버 없이 공고·답변·분석이 이어진다', async ({ page }) => {
  await page.goto('/');
  const notice = page.getByText('Mock 모드 · 서버에 연결하지 않은 가짜 응답입니다.');
  await expect(notice).toBeVisible();
  await page.goto('/notice/1024');
  await expect(page.getByRole('heading', { level: 1, name: '해링턴 플레이스 문래' })).toBeVisible();
  await page.getByRole('link', { name: '내 자격 분석하기' }).click();
  await page.getByRole('button', { name: '자격 분석하기' }).click();
  await expect(page.getByText('저장한 답변이 없거나 만료됐습니다.')).toBeVisible();
  await page.getByRole('link', { name: '청약 정보 입력하기' }).click();
  await page.getByRole('button', { name: '테스트 답변 채우기' }).click();
  for (let step = 0; step < 6; step += 1) await nextQuestion(page);
  await page.getByRole('button', { name: '임시 저장', exact: true }).click();
  await expect(page).toHaveURL('/analysis/1024/2050/3101');
  await expect(page.locator('[data-condition]').first()).toBeVisible();
  await expect(notice).toBeVisible();
});

test('준비하지 않은 API는 성공한 척하지 않고 501로 답한다', async ({ page }) => {
  await page.goto('/');
  await expect(page.getByText(/^Mock 모드/)).toBeVisible();
  const status = await page.evaluate(async () => (await fetch('/api/v1/me')).status);
  expect(status).toBe(501);
});
