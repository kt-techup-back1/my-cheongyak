import { expect, signUp, test } from '../fixtures';

test('상세에서 즐겨찾기와 신청 기록을 남기고, 해제해도 신청 기록은 남는다', async ({ page }) => {
  await signUp(page);
  await page.goto('/notice/1024');
  const bookmark = page.getByRole('button', { name: '즐겨찾기', exact: true });
  await bookmark.click();
  await expect(bookmark).toHaveAttribute('aria-pressed', 'true');
  await page.getByLabel('내 신청 기록').selectOption({ label: '신청 예정' });
  await expect(page.getByText('신청 기록을 저장했습니다.')).toBeVisible();
  await page.reload();
  await expect(bookmark).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByLabel('내 신청 기록')).toHaveValue('PLANNED');

  await page.getByRole('link', { name: '관심 공고 모아보기' }).click();
  const title = page.getByRole('link', { name: '해링턴 플레이스 문래' });
  await expect(title).toBeVisible();
  await page.getByRole('button', { name: /즐겨찾기 해제/ }).click();
  await expect(page.getByText('즐겨찾기한 공고가 없습니다.')).toBeVisible();
  await page.getByRole('link', { name: '신청 기록', exact: true }).click();
  await expect(title).toBeVisible();
  await expect(page.getByText('신청 예정')).toBeVisible();
});

test('비회원이 상세에서 로그인하면 보던 공고로 돌아온다', async ({ page }) => {
  await signUp(page);
  await page.getByRole('button', { name: '로그아웃' }).click();
  await expect(page.getByRole('heading', { level: 1, name: '로그인' })).toBeVisible();
  await page.goto('/saved');
  await expect(page.getByText('로그인하면 사용할 수 있습니다.')).toBeVisible();
  await page.goto('/notice/1024');
  await page.getByRole('link', { name: '로그인하고 즐겨찾기' }).click();
  await expect(page).toHaveURL('/account');
});
