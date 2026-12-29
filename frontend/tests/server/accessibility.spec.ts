import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { expect, failListAsUnimplemented, signUp, test } from '../fixtures';

type Ready = (page: Page) => Promise<void>;
const open = (address: string, ready?: Ready) => ({ address, ready, member: false });
/** 새로 가입한 가상 회원으로 엽니다. */
const openAsMember = (address: string, ready?: Ready) => ({ address, ready, member: true });
const screens = {
  홈: open('/'),
  '공고 탐색': open('/explore', (page) =>
    expect(page.locator('.notice-row').first()).toBeAttached(),
  ),
  '공고 목록 미구현': open('/explore?unimplemented', async (page) => {
    await expect(page.getByText('공고 목록은 아직 구현되지 않은 기능입니다.')).toBeVisible();
    await page.getByRole('button', { name: '지역 전체' }).click();
  }),
  캘린더: open('/calendar'),
  '공고 상세': open('/notice/1024', (page) => expect(page.locator('#notice-title')).toBeVisible()),
  '공고 상세 오류': open('/notice/999999', (page) => expect(page.getByRole('alert')).toBeVisible()),
  '예시 상세': open('/example/1'),
  '자격 분석': open('/analysis/1024/2050/3101', (page) =>
    expect(page.getByText('저장한 답변이 없거나 만료됐습니다.')).toBeVisible(),
  ),
  '답변 입력': open('/profile'),
  '비회원 추가 정보': open('/profile/details', (page) =>
    expect(page.getByRole('region', { name: '기본 정보' })).toBeVisible(),
  ),
  '비회원 가구 정보': open('/profile/edit/household', (page) =>
    page.getByRole('button', { name: '가족 추가' }).click(),
  ),
  '신청 안내': open('/guide'),
  '개인정보 처리방침': open('/privacy'),
  '내 청약 준비': open('/dashboard'),
  로그인: open('/account'),
  '로그인 입력 오류': open('/account?invalid', async (page) => {
    await page.getByRole('main').getByRole('button', { name: '로그인' }).click();
    await expect(page.getByText('이메일을 입력해 주세요.')).toBeVisible();
  }),
  회원가입: open('/signup'),
  '비밀번호 재설정': open('/account/password'),
  '내 청약 정보': openAsMember('/profile', (page) =>
    expect(page.getByRole('region', { name: '기본 정보' })).toBeVisible(),
  ),
  '기본 정보 수정': openAsMember('/profile/edit/basic', async (page) => {
    await page.getByLabel('시·도', { exact: true }).selectOption({ label: '경기도' });
    await page.getByLabel('청약통장 종류').selectOption({ label: '주택청약종합저축' });
  }),
  '가구 정보 수정': openAsMember('/profile/edit/household', async (page) => {
    await page.getByRole('radiogroup', { name: '현재 혼인 상태' }).getByLabel('기혼').check();
    await page.getByRole('button', { name: '가족 추가' }).click();
  }),
  '주택·당첨 수정': openAsMember('/profile/edit/housing', (page) =>
    page.getByRole('button', { name: '주택 추가' }).click(),
  ),
  '소득·자산 수정': openAsMember('/profile/edit/income', (page) =>
    page.getByLabel(/오늘 기준으로 모두 확인했어요/).check(),
  ),
  '선호 수정': openAsMember('/profile/edit/preferences', (page) =>
    expect(page.getByLabel('공원', { exact: true })).toBeVisible(),
  ),
  '회원의 공고 상세': openAsMember('/notice/1024', (page) =>
    page.getByRole('button', { name: '즐겨찾기', exact: true }).click(),
  ),
  '맞춤 공고 탐색': openAsMember('/profile/edit/basic', async (page) => {
    // 답변이 하나는 있어야 서버가 공고별 확인 항목을 알려 줍니다.
    await page.getByLabel('시·도', { exact: true }).selectOption({ label: '경기도' });
    await page.getByRole('button', { name: '저장', exact: true }).click();
    await expect(page).toHaveURL('/profile');
    await page.getByRole('link', { name: '공고 탐색', exact: true }).first().click();
    await page.getByRole('searchbox').fill('문래');
    await page.getByRole('searchbox').press('Enter');
    await expect(page.locator('.notice-row')).toHaveCount(1);
    await page.getByText(/^확인할 항목 \d+건/).click();
  }),
  '관심 공고': openAsMember('/notice/1024', async (page) => {
    await page.getByRole('button', { name: '즐겨찾기', exact: true }).click();
    await page.getByRole('link', { name: '관심 공고 모아보기' }).click();
    await expect(page.getByRole('button', { name: /즐겨찾기 해제/ })).toBeVisible();
  }),
  '메일의 재설정 링크': open(`/#reset-password/${'x'.repeat(43)}`),
  '메일의 확인 링크': open(`/#verify-email/${'x'.repeat(43)}`),
};

for (const width of [320, 1440]) {
  test.describe(`${width}px 접근성(WCAG 2.2 A·AA)`, () => {
    test.use({ viewport: { width, height: 900 } });
    for (const [name, { address, ready, member }] of Object.entries(screens)) {
      test(name, async ({ page }) => {
        await page.emulateMedia({ reducedMotion: 'reduce' });
        if (address.endsWith('?unimplemented')) await failListAsUnimplemented(page);
        if (member) await signUp(page);
        await page.goto(address);
        await expect(page.locator('main h1').first()).toBeVisible();
        await ready?.(page);
        // 색이 바뀌는 도중에 대비를 재지 않도록 전환이 끝나기를 기다립니다.
        await page.evaluate(() =>
          Promise.all(document.getAnimations().map((animation) => animation.finished)),
        );
        const { violations } = await new AxeBuilder({ page })
          .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
          .analyze();
        expect(
          await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
          '가로 넘침',
        ).toBe(true);
        expect(
          violations.map(
            ({ id, nodes }) => `${id}: ${nodes.map((node) => node.target).join(', ')}`,
          ),
        ).toEqual([]);
      });
    }
  });
}
