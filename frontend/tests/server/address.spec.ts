import { expect, test } from '../fixtures';

test.describe('예전 해시 주소', () => {
  for (const [from, to, title] of [
    ['/#explore', '/explore', '청약 공고 탐색'],
    ['/#calendar', '/calendar', '청약 일정'],
    ['/#notice/1024', '/notice/1024', '해링턴 플레이스 문래'],
    ['/#example/1', '/example/1', '창동 리버뷰 아파트'],
    ['/#analysis/1024/2050/3101', '/analysis/1024/2050/3101', '청약 자격 분석'],
    ['/#profile', '/profile', '나의 기본 정보'],
    ['/#guide', '/guide', '청약 신청 안내'],
    ['/#account', '/account', '로그인'],
    ['/#signup', '/signup', '회원가입'],
    ['/#saved', '/saved', '즐겨찾기'],
    ['/#dashboard', '/dashboard', '내 청약 준비'],
    ['/prototype-layout#explore', '/explore', '청약 공고 탐색'],
    ['/first-integration', '/explore', '청약 공고 탐색'],
  ] as const) {
    test(`${from} → ${to}`, async ({ page }) => {
      await page.goto(from);
      await expect(page).toHaveURL(to);
      await expect(page.getByRole('heading', { level: 1, name: title })).toBeVisible();
      // 처음 열 때는 본문에 초점 테두리를 만들지 않습니다.
      await expect(page.getByRole('main')).not.toBeFocused();
    });
  }
});

test('메일 링크의 토큰은 서버로 보내지 않고 주소에 그대로 둔다', async ({ page }) => {
  const urls: string[] = [];
  page.on('request', (request) => urls.push(request.url()));
  await page.goto('/#reset-password/secret-token');
  await expect(page.getByRole('heading', { name: '페이지를 찾을 수 없습니다' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: '페이지를 찾을 수 없습니다' })).toBeVisible();
  // #199에서 화면이 읽을 수 있어야 합니다.
  await expect(page).toHaveURL('/#reset-password/secret-token');
  await page.getByRole('link', { name: '홈', exact: true }).click();
  await expect(page.getByRole('heading', { name: '내 집을 향한 첫 청약' })).toBeVisible();
  // 해시는 브라우저가 서버로 보내지 않으므로 뺍니다.
  expect(urls.map((url) => url.split('#')[0]).filter((url) => url?.includes('secret'))).toEqual([]);
});

test('새 주소를 직접 열고 새로고침해도 같은 화면이고, 뒤로 가기가 동작한다', async ({ page }) => {
  await page.goto('/notice/1024');
  await page.reload();
  await expect(page.getByRole('heading', { level: 1, name: '해링턴 플레이스 문래' })).toBeVisible();
  await page.getByRole('link', { name: '청약 캘린더' }).click();
  await expect(page).toHaveURL('/calendar');
  await page.goBack();
  await expect(page.getByRole('heading', { level: 1, name: '해링턴 플레이스 문래' })).toBeVisible();
});

test('없는 주소는 안내 화면을 보여준다', async ({ page }) => {
  // 서버는 화면 주소에만 index.html을 주므로, 허용한 주소 아래의 없는 화면으로 확인합니다.
  await page.goto('/notice/1024/nope');
  await expect(page.getByRole('heading', { name: '페이지를 찾을 수 없습니다' })).toBeVisible();
});
