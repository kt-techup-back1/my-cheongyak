import { expect, test as base, type Locator, type Page } from '@playwright/test';

/** 스크립트 오류·React 경고·CSP 위반이 없어야 합니다. 시나리오가 일부러 만든 4xx·5xx 기록은 뺍니다. */
export const test = base.extend<{ pageErrors: string[] }>({
  pageErrors: [
    async ({ context }, use) => {
      const errors: string[] = [];
      context.on('weberror', (error) => errors.push(error.error().message));
      context.on('console', (message) => {
        if (message.type() === 'error' && !message.text().startsWith('Failed to load resource')) {
          errors.push(message.text());
        }
      });
      await use(errors);
      expect(errors).toEqual([]);
    },
    { auto: true },
  ],
});
export { expect };

export const LIST_API = /\/api\/v1\/announcements\?/;
export const DRAFT_API = '/api/v1/guest/draft';

/** 구현된 목록 API가 미구현(501)이라고 답하는 상황을 흉내 냅니다. */
export const failListAsUnimplemented = (page: Page) =>
  page.route(LIST_API, (route) =>
    route.fulfill({ status: 501, json: { code: 'NOT_IMPLEMENTED' } }),
  );

/** 서버가 index.html의 <html> 속성에 적어 주는 실행 환경을 바꿉니다. */
export const setServerSetting = (page: Page, from: string, to: string) =>
  page.route(
    () => true,
    async (route) => {
      if (route.request().resourceType() !== 'document') return route.fallback();
      const response = await route.fetch();
      const body = await response.text();
      expect(body).toContain(from);
      return route.fulfill({ response, body: body.replace(from, to) });
    },
  );

/** 이번 주 일정의 예시가 있는 날로 화면의 시계를 고정합니다. */
export const fixToday = (page: Page) => page.clock.setFixedTime(new Date('2026-12-11T06:00:00Z'));

export async function expectNoOverflow(page: Page, widths: number[]) {
  for (const width of widths) {
    await page.setViewportSize({ width, height: 844 });
    const fits = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth);
    expect(fits, `${width}px 가로 넘침`).toBe(true);
  }
}

export async function box(locator: Locator) {
  const bounds = await locator.boundingBox();
  if (!bounds) throw new Error('화면에 보이지 않는 요소입니다.');
  return { ...bounds, right: bounds.x + bounds.width, bottom: bounds.y + bounds.height };
}

export const waitForDraft = (page: Page, method: string) =>
  page.waitForResponse(
    (response) => response.url().endsWith(DRAFT_API) && response.request().method() === method,
  );

export const nextQuestion = (page: Page) =>
  page.getByRole('button', { name: '저장 후 계속', exact: true }).click();

export async function fillDate(page: Page, label: string, [year, month, day]: string[]) {
  await page.getByLabel(`${label} 년`, { exact: true }).fill(year ?? '');
  await page.getByLabel(`${label} 월`, { exact: true }).fill(month ?? '');
  await page.getByLabel(`${label} 일`, { exact: true }).fill(day ?? '');
}

export const PASSWORD = 'e2e-only-password';

/** 로컬 DB에만 만드는 가상 회원입니다. 요청 한도 때문에 서버를 E2E용 설정으로 켜야 합니다(frontend/README.md). */
export async function signUp(page: Page, { importDraft = false } = {}): Promise<string> {
  const email = `e2e-${crypto.randomUUID()}@example.com`;
  await page.goto('/signup');
  await page.getByLabel('이메일', { exact: true }).fill(email);
  await page.getByLabel('비밀번호', { exact: true }).fill(PASSWORD);
  for (const channel of ['화면 안 알림', '이메일 알림']) {
    await page.getByRole('radiogroup', { name: channel }).getByLabel('받지 않을게요').check();
  }
  if (importDraft) await page.getByLabel('입력하신 정보를 계정에 저장합니다').check();
  await page.getByRole('button', { name: '가입하기' }).click();
  await expect(
    page.getByText(importDraft ? '저장한 답변을 계정으로 옮겼습니다.' : '가입을 마쳤습니다.'),
  ).toBeVisible();
  return email;
}

export async function logIn(page: Page, email: string, password = PASSWORD) {
  await page.getByLabel('이메일', { exact: true }).fill(email);
  await page.getByLabel('비밀번호', { exact: true }).fill(password);
  await page.getByRole('main').getByRole('button', { name: '로그인' }).click();
}
