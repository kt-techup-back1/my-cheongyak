import type { Page } from '@playwright/test';
import { expect, expectNoOverflow, signUp, test } from '../fixtures';

/**
 * 추천은 1분에 20회로 제한되고 비회원은 IP로 함께 셉니다. 서로 막지 않도록 시나리오마다 새 회원으로 확인합니다.
 */
const RECOMMENDATIONS = '/api/v1/recommendations';
const rows = (page: Page) => page.locator('.notice-row');
const pages = (page: Page) => page.getByRole('navigation', { name: '공고 결과 페이지' });

function recordPosts(page: Page) {
  const bodies: Record<string, unknown>[] = [];
  const analyses: string[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith(RECOMMENDATIONS)) {
      bodies.push(request.postDataJSON() as Record<string, unknown>);
    }
    if (/\/eligibility/.test(request.url())) analyses.push(request.url());
  });
  return { bodies, analyses };
}

test('쪽을 넘겨도 한 번씩만 요청하고, 다른 쪽의 공고를 이름으로 찾는다', async ({ page }) => {
  await signUp(page);
  const { bodies, analyses } = recordPosts(page);
  await page.goto('/explore');
  await page.locator('[data-group="all"]').click();
  await expect(rows(page)).toHaveCount(20);
  const target = rows(page).filter({ hasText: '해링턴 플레이스 문래' });
  await expect(target).toHaveCount(0);
  const before = bodies.length;
  for (const number of [2, 3]) {
    await pages(page).getByRole('button', { name: '다음' }).click();
    await expect(pages(page)).toContainText(`${number} / 3`);
    await expect(rows(page).first()).toBeVisible();
  }
  expect(bodies.slice(before).map((body) => body.page)).toEqual([1, 2]);

  await pages(page).getByRole('button', { name: '이전' }).click();
  await expect(rows(page).first()).toBeVisible();
  const typed = bodies.length;
  await page.getByRole('searchbox').pressSequentially('문래', { delay: 50 });
  await expect(rows(page)).toHaveCount(1);
  await expect(target).toBeVisible();
  // 글자마다 보내지 않고, 보던 쪽이 아니라 첫 쪽부터 찾습니다.
  expect(bodies.slice(typed)).toEqual([expect.objectContaining({ keyword: '문래', page: 0 })]);
  expect(analyses).toEqual([]);
});

test('탭과 필터를 키보드로 고르고 좁은 화면에서도 넘치지 않는다', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 844 });
  await signUp(page);
  const { bodies } = recordPosts(page);
  await page.goto('/explore');
  await expect(rows(page).first()).toBeVisible();
  await page.locator('[data-group="closed"]').press('Enter');
  await expect(page.locator('[data-group="closed"][aria-pressed="true"]')).toBeVisible();
  await expect(rows(page).first()).toContainText('접수 마감');
  await expect(rows(page).filter({ hasNotText: '접수 마감' })).toHaveCount(0);

  await page.getByRole('button', { name: '필터 더 보기' }).press('Enter');
  await page.getByRole('button', { name: '공급 방식 전체' }).press('Enter');
  const supply = page.getByRole('region', { name: '공급 방식 필터' });
  await supply.getByRole('radio', { name: '신혼부부', exact: true }).press('Space');
  await supply.getByRole('button', { name: '적용' }).press('Enter');
  await expect(page.getByRole('button', { name: '공급 방식 신혼부부' })).toBeVisible();
  await expect(page.locator('#results')).toHaveAttribute('aria-busy', 'false');
  await expect(rows(page).filter({ hasNotText: '신혼부부' })).toHaveCount(0);
  expect(bodies.at(-1)).toMatchObject({ scope: 'CLOSED', supplyType: 'NEWLYWED', page: 0 });
  await expectNoOverflow(page, [320, 390, 768, 1440]);
});

test('로그아웃하면 맞춤 결과를 지우고 브라우저에 남기지 않는다', async ({ page }) => {
  await signUp(page);
  await page.goto('/explore');
  await page.locator('[data-group="all"]').click();
  await expect(page.locator('.notice-eligibility-badge').first()).toBeVisible();
  expect(
    await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage })),
  ).not.toMatch(/analysisState|candidateBases/);

  const { bodies } = recordPosts(page);
  await page.goto('/account');
  await page.getByRole('button', { name: '로그아웃' }).click();
  await expect(page.getByRole('heading', { level: 1, name: '로그인' })).toBeVisible();
  await page.getByRole('link', { name: '공고 탐색', exact: true }).first().click();
  await expect(rows(page).first()).toBeVisible();
  await expect(page.locator('.notice-eligibility-badge')).toHaveCount(0);
  await expect(page.locator('[data-group="candidate"]')).toBeHidden();
  expect(bodies).toEqual([]);
});

test('요청 제한이면 기다릴 시간을 알리고 스스로 다시 보내지 않는다', async ({ page }) => {
  await signUp(page);
  let calls = 0;
  await page.route(`**${RECOMMENDATIONS}`, (route) => {
    calls += 1;
    return calls > 1
      ? route.fallback()
      : route.fulfill({
          status: 429,
          headers: { 'Retry-After': '3' },
          json: { code: 'RATE_LIMITED', message: '요청이 너무 많습니다.' },
        });
  });
  await page.goto('/explore');
  const retry = page.getByRole('button', { name: '목록 다시 조회' });
  await expect(retry).toBeDisabled();
  await expect(page.locator('#results')).toContainText('3초');
  await expect(retry).toBeEnabled();
  expect(calls).toBe(1);
  await retry.click();
  await expect(rows(page).first()).toBeVisible();
  expect(calls).toBe(2);
});
