import { box, expect, setServerSetting, test } from '../fixtures';

const DETAIL_API = '/api/v1/announcements/1024';

test('예시 상세의 주변 시설을 켜고 끄고 강조한다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  // 이 공고의 접수 마감일이라 홈의 이번 주 일정에 나옵니다.
  await page.clock.setFixedTime(new Date('2026-12-09T06:00:00Z'));
  await page.goto('/');
  await page
    .getByRole('region', { name: '이번 주 청약 일정' })
    .getByRole('link', { name: /창동 리버뷰 아파트/ })
    .click();
  await expect(page).toHaveURL('/example/1');
  await expect(page.getByRole('heading', { name: '창동 리버뷰 아파트', level: 1 })).toBeVisible();

  const area = page.getByRole('region', { name: '주변 생활환경' });
  const map = area.locator('.neighborhood-map');
  const filters = area.getByRole('list', { name: '표시할 주변 시설' });
  expect((await box(map)).x).toBeLessThan((await box(filters)).x);
  const pin = (index: number) => area.locator(`[data-facility-pin="${index}"]`);
  const transport = area.locator('button[data-facility="1"]');
  await transport.click();
  await expect(transport).toHaveAttribute('aria-pressed', 'false');
  await expect(pin(1)).toBeHidden();
  const locate = area.getByRole('button', { name: '지하철역 위치 강조' });
  await locate.press('Enter');
  await expect(locate).toHaveAttribute('aria-pressed', 'true');
  await expect(transport).toHaveAttribute('aria-pressed', 'true');
  await expect(pin(1)).toBeVisible();
  await expect(pin(1)).toHaveClass(/facility-highlight/);
  await area.getByRole('button', { name: '버스정류장 위치 강조' }).click();
  await expect(locate).toHaveAttribute('aria-pressed', 'false');
  await expect(pin(2)).toHaveClass(/facility-highlight/);

  const title = await box(area.getByRole('heading', { name: '내 청약 자격 분석' }));
  expect(title.y).toBeGreaterThan((await box(filters)).bottom);
  const card = await box(area.locator('.neighborhood-qualification'));
  expect(Math.abs((await box(map)).bottom - card.bottom)).toBeLessThan(1);
  await area.getByRole('button', { name: '전체 해제' }).click();
  await expect(area.locator('.facility-highlight')).toHaveCount(0);
  await expect(area.locator('[data-facility-pin]:visible')).toHaveCount(0);
  await area.getByRole('button', { name: '전체 표시' }).click();
  await expect(area.locator('[data-facility-pin]:visible')).toHaveCount(10);

  await page.getByRole('button', { name: '캘린더', exact: true }).click();
  await page.getByRole('button', { name: '12월 9일 일정', exact: true }).click();
  await expect(
    page.locator('[data-date-result="2026-12-09"]').getByText('접수 마감'),
  ).toBeVisible();
});

test('실제 공고를 번호로 조회해 가격·면적·일정을 보여준다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto('/example/1');
  await page.getByRole('link', { name: '← 공고 탐색' }).click();
  await expect(page).toHaveURL('/explore');
  await page.getByLabel('공고 번호').fill('1024');
  const lookup = page.waitForResponse((response) => response.url().endsWith(DETAIL_API));
  await page.getByRole('button', { name: '상세 조회' }).click();
  expect((await lookup).status()).toBe(200);
  await expect(page).toHaveURL('/notice/1024');
  await expect(page.getByRole('heading', { name: '해링턴 플레이스 문래', level: 1 })).toBeVisible();
  await expect(page.getByRole('link', { name: '공식 공고문' }).first()).toBeVisible();
  await expect(page.getByText('주택형별 최고가 17.75억~18.27억', { exact: true })).toBeVisible();

  const complexes = page.locator('#notice-complexes');
  const units = page.getByRole('group', { name: '면적 단위' });
  await expect(complexes.getByText('25.69평', { exact: true }).first()).toBeVisible();
  await units.getByRole('button', { name: '㎡', exact: true }).click();
  await expect(complexes.getByText('84.9409㎡', { exact: true })).toBeVisible();
  await units.getByRole('button', { name: '평', exact: true }).click();
  await expect(complexes.getByText('25.69평', { exact: true }).first()).toBeVisible();

  const timeline = page.locator('#notice-schedule [data-schedule-pane="timeline"]');
  const first = timeline.locator('li').filter({ hasText: '1순위 접수' });
  const second = timeline.locator('li').filter({ hasText: '2순위 접수' });
  await expect(first).toHaveCount(1);
  expect(await first.innerText()).toMatch(
    /11월 24일[\s\S]*해당지역[\s\S]*11월 25일[\s\S]*기타지역/,
  );
  const date = await box(first.locator('time').first());
  expect(date.right).toBeLessThan((await box(first.getByText('1순위 접수', { exact: true }))).x);
  await expect(second).toHaveCount(1);
  expect(await second.innerText()).toMatch(/11월 26일[\s\S]*해당지역·기타지역/);

  await page
    .locator('#notice-schedule')
    .getByRole('button', { name: '캘린더', exact: true })
    .click();
  const pickMonth = async (from: string, to: string) => {
    await page.getByRole('button', { name: `일정 월 ${from}` }).click();
    await page
      .getByRole('region', { name: '일정 월 선택' })
      .getByRole('button', { name: to })
      .click();
  };
  await pickMonth('2026-11', '2026-12');
  await pickMonth('2026-12', '2026-11');
  await page.getByRole('button', { name: '11월 24일 일정', exact: true }).click();
  const local = page.locator('[data-date-result="2026-11-24"]');
  await expect(local.getByText('일반공급 · 해당지역', { exact: true })).toBeVisible();
  await expect(local).not.toContainText('기타지역');
  await page.getByRole('button', { name: '11월 25일 일정', exact: true }).click();
  await expect(
    page
      .locator('[data-date-result="2026-11-25"]')
      .getByText('일반공급 · 기타지역', { exact: true }),
  ).toBeVisible();
  await expect(page.getByRole('link', { name: /네이버지도에서 주소 검색/ })).toBeVisible();
  await expect(page.locator('.facility-list')).toHaveCount(0);
});

test('검증 패널이 실제 응답과 반영된 화면을 보여준다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto('/notice/1024');
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  const panel = page.locator('#inspection-panel');
  await expect(panel.getByText(/HTTP 200/)).toBeVisible();
  await page.getByRole('button', { name: '→ 공고 주소', exact: true }).click();
  await expect(page.locator('#notice-address.inspection-highlight')).toBeVisible();
  const repeat = page.waitForResponse((response) => response.url().endsWith(DETAIL_API));
  await page.getByRole('button', { name: '조회 실행', exact: true }).click();
  expect((await repeat).status()).toBe(200);
  await page.getByRole('button', { name: '지도', exact: true }).filter({ visible: true }).click();
  await expect(panel.getByText('백엔드 API 미연동')).toBeVisible();
  await expect(panel).not.toContainText(/HTTP \d+/);
});

test('운영 환경에서는 검증 패널을 표시하지도 내려받지도 않는다', async ({ page }) => {
  const scripts: string[] = [];
  page.on('request', (request) => scripts.push(new URL(request.url()).pathname));
  await setServerSetting(page, 'data-inspection="on"', 'data-inspection="off"');
  await page.goto('/notice/1024');
  await expect(page.getByRole('heading', { name: '해링턴 플레이스 문래', level: 1 })).toBeVisible();
  await expect(page.getByRole('button', { name: 'API 검증' })).toHaveCount(0);
  await expect(page.locator('#inspection-panel')).toHaveCount(0);
  await page.goto('/profile');
  await expect(page.getByRole('button', { name: '저장 답변 복원' })).toBeVisible();
  await expect(page.getByRole('button', { name: '테스트 답변 채우기' })).toHaveCount(0);
  expect(scripts.filter((path) => path.includes('inspection'))).toEqual([]);
});

test('없는 공고는 다른 데이터로 바꾸지 않고 알린다', async ({ page }) => {
  await page.goto('/notice/999999');
  await expect(page.getByText('해당 번호의 공고를 찾을 수 없습니다.')).toBeVisible();
});

test('청약 일정에서 날짜를 골라 공고로 이동한다', async ({ page }) => {
  await page.goto('/calendar');
  await page.getByRole('button', { name: /^7일,/ }).click();
  await expect(page.getByRole('heading', { name: '7일 일정' })).toBeVisible();
  await page.getByRole('link', { name: '창동 리버뷰 아파트' }).click();
  await expect(page).toHaveURL('/example/1');
});

test('단지 좌표가 없는 공고는 시설이 없다고 하지 않고 위치 미확인으로 안내한다', async ({
  page,
}) => {
  await page.goto('/notice/1024');
  await expect(
    page.getByText('단지 위치를 확인하지 못해 주변 시설을 찾을 수 없습니다.'),
  ).toBeVisible();
});
