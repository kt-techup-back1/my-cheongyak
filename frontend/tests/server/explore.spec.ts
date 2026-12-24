import {
  box,
  expect,
  expectNoOverflow,
  failListAsUnimplemented,
  fixToday,
  LIST_API,
  test,
} from '../fixtures';

test('홈에서 지역을 검색해 탐색으로 이동하고 이름순으로 정렬한다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await fixToday(page);
  await page.goto('/');
  await expect(page.getByRole('heading', { name: '내 집을 향한 첫 청약' })).toBeVisible();
  const week = page.getByRole('region', { name: '이번 주 청약 일정' });
  await expect(week.getByText('예시 일정', { exact: true })).toBeVisible();
  await expect(week.locator('li')).toHaveCount(3);
  await expect(
    page
      .getByRole('region', { name: '내 청약 준비' })
      .getByRole('link', { name: '청약 정보 입력하기' }),
  ).toBeVisible();
  await expect(page.locator('#variant-map')).toHaveCount(0);

  await page.getByRole('searchbox', { name: '지역 검색' }).fill('서울');
  await page.getByRole('button', { name: '공고 검색', exact: true }).click();
  await expect(page).toHaveURL('/explore');
  await expect(page.getByRole('searchbox')).toHaveValue('서울');
  const rows = page.locator('.notice-row');
  const titles = page.locator('.notice-row strong');
  await expect(rows.first()).toBeVisible();
  await expect(rows.filter({ hasNotText: '서울' })).toHaveCount(0);

  const before = await titles.allInnerTexts();
  const sorted = [...before].sort((a, b) => a.localeCompare(b, 'ko'));
  expect(before).not.toEqual(sorted);
  await page.getByRole('button', { name: '정렬 서버 기본 순서' }).click();
  const order = page.getByRole('region', { name: '정렬 선택' });
  await expect(order.getByRole('button', { name: '접수 마감일순' })).toBeDisabled();
  await order.getByRole('button', { name: '이름순' }).click();
  await expect(page.getByRole('button', { name: '정렬 이름순' })).toBeVisible();
  await expect(titles).toHaveText(sorted);

  const map = await box(page.locator('#variant-map'));
  const list = await box(page.getByRole('region', { name: '공고 목록' }));
  expect(map.x).toBeLessThan(list.x);
  expect(Math.abs(map.bottom - list.bottom)).toBeLessThan(1);
});

test('목록 API가 미구현이면 예시 공고 대신 미구현 안내를 보여준다', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await failListAsUnimplemented(page);
  await page.goto('/explore');
  await expect(page.getByText('공고 목록은 아직 구현되지 않은 기능입니다.')).toBeVisible();
  // 좁은 화면에서도 안내가 지도에 가려지지 않도록 목록을 먼저 보여줍니다.
  await expect(page.getByText(/공고 번호를 알고 있다면/)).toBeVisible();
  await expect(page.locator('main a[href^="/example/"]')).toHaveCount(0);
  await expect(page.locator('.notice-row')).toHaveCount(0);
  await expectNoOverflow(page, [320, 390, 768, 1440]);
  await page.getByLabel('공고 번호').fill('1024');
  await page.getByRole('button', { name: '상세 조회' }).click();
  await expect(page.getByRole('heading', { name: '해링턴 플레이스 문래', level: 1 })).toBeVisible();
});

test('참고 지도 배경 이미지를 내려받는다', async ({ page }) => {
  const image = page.waitForResponse(/layout-map.*\.webp$/);
  await page.goto('/explore');
  const response = await image;
  expect(response.headers()['content-type']).toBe('image/webp');
  expect((await response.body()).toString('ascii', 0, 4)).toBe('RIFF');
});

test('키보드로 본문에 바로 가고 밝은 화면만 제공한다', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.goto('/explore');
  await expect(page.getByRole('heading', { name: '청약 공고 탐색' })).toBeVisible();
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: '본문 바로가기' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  await expect(page.locator('#theme')).toHaveCount(0);
  expect(await page.evaluate(() => getComputedStyle(document.documentElement).colorScheme)).toBe(
    'light',
  );
});

test('검증 패널을 여닫아도 검색을 유지하고 너비마다 배치를 바꾼다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.goto('/explore');
  await page.getByRole('searchbox').fill('서울');
  await expect(page.locator('.notice-row').first()).toBeVisible();
  const main = page.getByRole('main');
  const before = await box(main);
  const panel = page.getByRole('complementary', { name: 'API 검증 패널' });
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  for (const width of [1440, 1080, 864, 390, 320]) {
    await page.setViewportSize({ width, height: 900 });
    const content = await box(main);
    const bounds = await box(panel);
    // 넓은 화면은 오른쪽 고정 패널만큼 본문을 비우고, 좁은 화면은 하단 고정 패널로 띄웁니다.
    if (width >= 864) {
      expect(content.width).toBeLessThan(before.width);
      expect(content.right).toBeLessThanOrEqual(bounds.x);
      expect(bounds.y).toBeLessThanOrEqual(60);
    } else {
      expect(bounds.x).toBeGreaterThanOrEqual(0);
      expect(Math.abs(bounds.bottom - 888)).toBeLessThanOrEqual(1);
    }
    expect(bounds.right).toBeLessThanOrEqual(width);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(
      true,
    );
  }
  await panel.getByRole('button', { name: '검증 닫기' }).click();
  await expect(panel).toBeHidden();
  await expect(page.getByRole('button', { name: 'API 검증', exact: true })).toBeFocused();
  await page.setViewportSize({ width: 1440, height: 1000 });
  await page.getByRole('button', { name: 'API 검증', exact: true }).click();
  await page.getByRole('button', { name: '서비스 모드', exact: true }).click();
  await expect(page.getByRole('searchbox')).toHaveValue('서울');
  expect((await box(main)).width).toBe(before.width);
});

test('화면을 옮길 때 200ms만 움직이고, 움직임 줄이기에서는 움직이지 않는다', async ({ page }) => {
  await page.goto('/explore');
  await page.getByRole('searchbox').fill('서울');
  /**
   * 화면을 옮긴 직후 본문의 애니메이션 길이입니다. 앱은 새 화면을 그린 뒤 본문에 초점을 옮기고 이어서
   * 움직이므로, 주소나 프레임 수가 아니라 초점을 기다립니다.
   */
  const motion = (name: string) =>
    page
      .getByRole('link', { name, exact: true })
      .first()
      .evaluate(async (link: HTMLElement) => {
        const main = document.querySelector('main')!;
        main.blur();
        await new Promise((resolve) => {
          main.addEventListener('focus', resolve, { once: true });
          link.click();
        });
        return main.getAnimations().map((animation) => animation.effect?.getTiming().duration);
      });
  expect(await motion('청약 캘린더')).toEqual([200]);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  expect(await motion('공고 탐색')).toEqual([]);
  await expect(page.getByRole('searchbox')).toHaveValue('서울');
});

test('필터를 적용할 때만 반영하고 좁은 화면 안에 펼친다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 844 });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/explore');
  const rows = page.locator('.notice-row');
  await expect(rows.first()).toBeVisible();
  const all = await rows.count();
  const supply = page.getByRole('region', { name: '공급 방식 필터' });
  await page.getByRole('button', { name: '공급 방식 전체' }).click();
  await supply.getByRole('checkbox', { name: '신혼부부', exact: true }).check();
  await expect(rows).toHaveCount(all);
  await supply.getByRole('button', { name: '적용' }).click();
  await expect(rows.filter({ hasNotText: '신혼부부' })).toHaveCount(0);
  expect(await rows.count()).toBeGreaterThan(0);
  expect(await rows.count()).toBeLessThan(all);
  await page.getByRole('button', { name: '조건 초기화' }).click();
  await expect(rows).toHaveCount(all);
  await expectNoOverflow(page, [320, 390, 768, 1440]);

  await page.setViewportSize({ width: 390, height: 844 });
  const regions: (string | null)[] = [];
  page.on('request', (request) => {
    if (LIST_API.test(request.url()))
      regions.push(new URL(request.url()).searchParams.get('region'));
  });
  const trigger = page.getByRole('button', { name: '지역 전체' });
  const region = page.getByRole('region', { name: '지역 필터' });
  await trigger.press('Enter');
  await region.getByRole('checkbox', { name: '서울', exact: true }).check();
  const menu = await box(region);
  expect(menu.x).toBeGreaterThanOrEqual(0);
  expect(menu.right).toBeLessThanOrEqual(390);
  expect(menu.bottom).toBeLessThanOrEqual(844);
  expect(menu.y).toBeGreaterThanOrEqual((await box(trigger)).bottom);
  expect(regions).toEqual([]);
  await region.getByRole('button', { name: '적용' }).click();
  await expect(rows.first()).toBeVisible();
  await expect(rows.filter({ hasNotText: '서울' })).toHaveCount(0);
  expect(regions).toEqual(['SEOUL']);

  const applied = page.getByRole('button', { name: '지역 서울' });
  await applied.press('Enter');
  await region.getByRole('checkbox', { name: '경기', exact: true }).check();
  await region.getByRole('button', { name: '적용' }).click();
  const both = page.getByRole('button', { name: '지역 서울 외 1개' });
  await both.press('Enter');
  await region.getByRole('button', { name: '초기화' }).click();
  await region.getByRole('checkbox', { name: '전체', exact: true }).press('Escape');
  await expect(region).toBeHidden();
  await expect(both).toBeVisible();
  await both.press('Enter');
  await region.getByRole('button', { name: '초기화' }).click();
  await region.getByRole('button', { name: '적용' }).click();
  await expect(trigger).toBeVisible();
  await expect(rows).toHaveCount(all);

  await page.getByRole('button', { name: '지도', exact: true }).click();
  await expect(page.locator('#variant-map')).toBeVisible();
  await expect(page.getByRole('region', { name: '공고 목록' })).toBeHidden();
});

test('실제 목록 API의 공고를 보여주고 상세로 연결한다', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 1000 });
  const list = page.waitForResponse(LIST_API);
  await page.goto('/explore');
  const body = (await (await list).json()) as { items: { id: string }[]; totalElements: number };
  expect(body.totalElements).toBeGreaterThan(0);
  await expect(page.locator('#count')).toContainText(`조회된 공고 ${body.totalElements}건`);
  await expect(page.locator('.notice-row')).toHaveCount(body.items.length);
  await expect(page.locator('.notice-row').first()).toHaveAttribute(
    'href',
    `/notice/${body.items[0]?.id}`,
  );
  await expect(page.locator('#variant-map .map-pin')).toHaveCount(0);
});

test('목록의 다음 페이지·빈 결과·오류·재조회와 상세 요청 취소를 처리한다', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  let mode: 'page' | 'empty' | 'error' = 'page';
  await page.route(LIST_API, async (route) => {
    if (mode === 'error') {
      await route.fulfill({ status: 502, json: { code: 'UPSTREAM_UNAVAILABLE' } });
      return;
    }
    const number = Number(new URL(route.request().url()).searchParams.get('page'));
    const item = {
      id: number ? '1025' : '1024',
      title: number ? '두 번째 페이지 공고' : '서버 응답 확인용 공고',
      region: 'SEOUL',
      supplyTypes: ['GENERAL'],
      noticeDate: '2026-12-01',
    };
    const items = mode === 'empty' ? [] : [item];
    await route.fulfill({
      json: { items, page: number, size: 20, totalElements: items.length ? 21 : 0 },
    });
  });
  await page.goto('/explore');
  const first = page.getByRole('link', { name: /서버 응답 확인용 공고/ });
  await expect(first).toHaveAttribute('href', '/notice/1024');
  await page
    .getByRole('navigation', { name: '공고 결과 페이지' })
    .getByRole('button', { name: '다음' })
    .click();
  await expect(page.getByRole('link', { name: /두 번째 페이지 공고/ })).toBeVisible();
  mode = 'empty';
  await page.reload();
  await expect(page.getByText('이 페이지에는 검색 조건에 맞는 공고가 없습니다.')).toBeVisible();
  await expect(page.locator('#results .notice-row')).toHaveCount(0);
  mode = 'error';
  await page.reload();
  const retry = page.getByRole('button', { name: '목록 다시 조회' });
  await expect(retry).toBeVisible();
  await expect(page.locator('#results .notice-row')).toHaveCount(0);
  mode = 'page';
  await retry.click();
  await expect(first).toBeVisible();

  let release = () => {};
  const pending = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(/\/api\/v1\/announcements\/1024$/, async (route) => {
    await pending;
    await route.fulfill({ status: 502, json: { code: 'UPSTREAM_UNAVAILABLE' } }).catch(() => {});
  });
  await first.click();
  await expect(
    page.getByRole('status').filter({ hasText: '공고를 불러오고 있습니다.' }),
  ).toBeVisible();
  await expect(page.locator('.skeleton-list')).toBeVisible();
  await page.getByRole('link', { name: '홈', exact: true }).click();
  await expect(page.getByRole('heading', { name: '내 집을 향한 첫 청약' })).toBeVisible();
  release();
  await page.unrouteAll({ behavior: 'wait' });
  await expect(page.getByRole('button', { name: '다시 조회', exact: true })).toHaveCount(0);
});
