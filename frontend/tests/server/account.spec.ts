import { expect, logIn, PASSWORD, signUp, test } from '../fixtures';

test('가입하면 로그인되고, 새로고침해도 유지되며, 로그아웃하면 되살아나지 않는다', async ({
  page,
  context,
}) => {
  const email = await signUp(page);
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: '내 계정' })).toBeVisible();
  const saved = await page.evaluate(() => JSON.stringify({ ...localStorage, ...sessionStorage }));
  expect(saved).not.toMatch(/eyJ|@example\.com/);

  await page.getByRole('button', { name: '로그아웃' }).click();
  await expect(page.getByRole('heading', { level: 1, name: '로그인' })).toBeVisible();
  expect((await context.cookies()).map(({ name }) => name)).not.toContain('mycheongyak_refresh');
  const reissues: string[] = [];
  page.on('request', (request) => {
    if (request.url().endsWith('/auth/reissue')) reissues.push(request.url());
  });
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: '로그인' })).toBeVisible();
  expect(reissues).toEqual([]);

  await logIn(page, email, `${PASSWORD}-wrong`);
  await expect(page.getByRole('alert')).toHaveText('이메일 또는 비밀번호가 맞지 않습니다.');
  await logIn(page, email);
  await expect(page.getByRole('heading', { level: 1, name: '내 계정' })).toBeVisible();
});

test('보던 화면에서 로그인하러 갔다가 돌아온다', async ({ page }) => {
  const email = await signUp(page);
  await page.getByRole('button', { name: '로그아웃' }).click();
  await page.getByRole('link', { name: '청약 캘린더' }).click();
  await page.getByRole('link', { name: '로그인' }).click();
  await logIn(page, email);
  await expect(page).toHaveURL('/calendar');
});

test('이미 가입한 이메일은 다시 가입할 수 없다', async ({ page }) => {
  const email = await signUp(page);
  await page.getByRole('button', { name: '로그아웃' }).click();
  await page.goto('/signup');
  await page.getByLabel('이메일', { exact: true }).fill(email);
  await page.getByLabel('비밀번호', { exact: true }).fill(PASSWORD);
  for (const choice of await page.getByLabel('받을게요', { exact: true }).all()) {
    await choice.check();
  }
  await page.getByRole('button', { name: '가입하기' }).click();
  await expect(page.getByRole('alert')).toContainText('이미 가입된 이메일입니다.');
});

test('확인·재설정 메일을 요청하고, 쓸 수 없는 링크를 구분한다', async ({ page }) => {
  const email = await signUp(page);
  await page.getByRole('button', { name: '확인 메일 받기' }).click();
  await expect(page.getByText(/24시간 안에/)).toBeVisible();

  await page.getByRole('link', { name: '비밀번호 바꾸기' }).click();
  await page.getByLabel('이메일', { exact: true }).fill(email);
  await page.getByRole('button', { name: '재설정 메일 받기' }).click();
  await expect(page.getByText(/30분 안에/)).toBeVisible();

  // Fake 발송기가 실제 토큰을 보여주지 않으므로 여기서는 틀린 토큰의 응답만 확인합니다.
  await page.goto(`/#verify-email/${'x'.repeat(43)}`);
  await page.getByRole('button', { name: '이메일 확인하기' }).click();
  await expect(page.getByRole('alert')).toContainText('만료됐거나 이미 사용한 링크');
  await page.goto(`/#reset-password/${'x'.repeat(43)}`);
  await page.getByLabel('새 비밀번호', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: '비밀번호 바꾸기' }).click();
  await expect(page.getByRole('alert')).toContainText('만료됐거나 이미 사용한 링크');
});
