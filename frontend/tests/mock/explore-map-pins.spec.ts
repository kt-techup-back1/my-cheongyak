import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { expect, test } from '../fixtures';

/**
 * 실제 카카오맵 외부 호출 없이 브라우저에서 커스텀 핀의 렌더링·대비·키보드 이동·반응형을 검증합니다.
 */
async function setupKakaoMapStub(page: Page) {
  await page.context().route(/dapi\.kakao\.com\/v2\/maps\/sdk\.js/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/javascript',
      body: `
        (() => {
          class MockMap {
            constructor(el) {
              this.el = el;
              el.style.position = 'relative';
              el.style.background = '#e9efe9';
              // 실제 SDK처럼 안쪽 요소가 touch-action: none과 touchmove preventDefault로 스크롤을 막습니다.
              const tiles = document.createElement('div');
              tiles.style.cssText = 'position:absolute;inset:0;touch-action:none';
              tiles.addEventListener('touchmove', (event) => event.preventDefault(), { passive: false });
              el.append(tiles);
            }
            relayout() {}
            setCenter() {}
            setLevel() {}
            setBounds() {}
            setZoomable() {}
            addControl() {}
          }
          class MockBounds {
            extend() {}
          }
          class MockOverlay {
            constructor(opts) {
              this.opts = opts;
              this.wrapper = document.createElement('div');
              this.wrapper.style.position = 'absolute';
              this.wrapper.style.left = '50%';
              this.wrapper.style.top = '50%';
              this.wrapper.style.zIndex = String(opts.zIndex ?? 10);
              if (opts.content) this.wrapper.append(opts.content);
              if (opts.map && opts.map.el) opts.map.el.append(this.wrapper);
            }
            setZIndex(z) { this.wrapper.style.zIndex = String(z); }
            setMap(m) { if (m === null) this.wrapper.remove(); }
          }
          window.kakao = {
            maps: {
              load: (cb) => cb(),
              Map: MockMap,
              LatLng: function (latitude, longitude) { return { latitude, longitude }; },
              LatLngBounds: MockBounds,
              Marker: MockOverlay,
              CustomOverlay: MockOverlay,
              ZoomControl: class {},
              ControlPosition: { TOPRIGHT: 'TOPRIGHT' },
              event: {
                addListener: (_t, type, cb) => { if (type === 'tilesloaded') queueMicrotask(cb); },
                removeListener: () => {},
              },
              services: {
                Status: { OK: 'OK', ZERO_RESULT: 'ZERO_RESULT', ERROR: 'ERROR' },
                AnalyzeType: { EXACT: 'EXACT', SIMILAR: 'SIMILAR' },
                Geocoder: class {
                  addressSearch(query, cb) {
                    const table = {
                      '서울특별시 영등포구 문래동3가 27-1': [
                        {
                          address: {
                            address_name: '서울특별시 영등포구 문래동3가 27-1',
                            region_1depth_name: '서울',
                            main_address_no: '27',
                            sub_address_no: '1',
                          },
                          x: '126.895',
                          y: '37.517',
                        },
                      ],
                    };
                    const hit = table[query] ?? [];
                    cb(hit, hit.length ? 'OK' : 'ZERO_RESULT', { hasNextPage: false });
                  }
                },
                Places: class {
                  keywordSearch(_query, cb) {
                    cb([], 'ZERO_RESULT');
                  }
                },
              },
            },
          };
        })();
      `,
    });
  });

  await page.addInitScript(() => {
    const apply = () => {
      if (document.documentElement) {
        document.documentElement.dataset.kakaoMapsJsKey = 'test-e2e-js-key';
      }
    };
    apply();
    new MutationObserver(apply).observe(document, { childList: true });
  });
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`1440px ${colorScheme} 모드에서 카카오맵 커스텀 핀 가독성·키보드 상세 이동과 접근성을 확인한다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.emulateMedia({ colorScheme });
    await setupKakaoMapStub(page);

    await page.goto('/explore');
    await expect(page.getByText('카카오맵 · 표시 1건')).toBeVisible();

    const pin = page.getByRole('button', {
      name: '해링턴 플레이스 문래, 26평 최고가 17.8억~ (주택형별 최고가 17.8억~18.3억)',
    });
    await expect(pin).toContainText('26평');
    await expect(pin).toContainText('최고가 17.8억~');

    await pin.hover();
    await pin.focus();
    await page.keyboard.press('Enter');
    await expect(pin).toHaveAttribute('aria-pressed', 'true');
    const detailLink = page.getByRole('link', { name: '해링턴 플레이스 문래 상세 보기' });
    await expect(detailLink).toBeFocused();
    await expect(page.locator('.map-selection-meta')).toHaveText(
      '전용 26평 · 주택형별 최고가 17.8억~18.3억',
    );
    await expect(pin).toHaveCSS('background-color', 'rgb(28, 45, 37)');

    const accessibility = await new AxeBuilder({ page }).include('#variant-map').analyze();
    expect(accessibility.violations).toEqual([]);

    await page.keyboard.press('Escape');
    await expect(detailLink).toBeHidden();
    await expect(pin).toBeFocused();

    await page.keyboard.press('Enter');
    await page.keyboard.press('Enter');
    await expect(page).toHaveURL('/notice/1024');
  });

  test(`390px ${colorScheme} 모드에서 지도 전환 후 커스텀 핀이 잘리지 않고 상세로 이동한다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.emulateMedia({ colorScheme });
    await setupKakaoMapStub(page);

    await page.goto('/explore');
    await page.getByRole('button', { name: '지도', exact: true }).click();
    await expect(page.getByText('카카오맵 · 표시 1건')).toBeVisible();

    const pin = page.getByRole('button', {
      name: '해링턴 플레이스 문래, 26평 최고가 17.8억~ (주택형별 최고가 17.8억~18.3억)',
    });
    const box = await pin.boundingBox();
    expect(box).not.toBeNull();
    expect(box!.width).toBeGreaterThan(40);
    expect(box!.height).toBeGreaterThan(30);

    await pin.click();
    await page.getByRole('link', { name: '해링턴 플레이스 문래 상세 보기' }).click();
    await expect(page).toHaveURL('/notice/1024');
  });
}

test.describe('터치 화면', () => {
  test.use({ viewport: { width: 390, height: 844 }, hasTouch: true, isMobile: true });

  test('탭하기 전에는 쓸기가 페이지를 내리고, 핀은 첫 탭에 눌리며, 지도를 탭하면 풀린다', async ({
    page,
  }) => {
    await setupKakaoMapStub(page);
    await page.goto('/explore');
    await page.getByRole('button', { name: '지도', exact: true }).tap();
    await expect(page.getByText('카카오맵 · 표시 1건')).toBeVisible();
    const map = page.getByRole('region', { name: '카카오맵 서울·경기' });
    await expect(map).toHaveAttribute('data-touch', 'locked');

    await page.getByRole('button', { name: /^해링턴 플레이스 문래/ }).tap();
    await expect(page.getByRole('link', { name: '해링턴 플레이스 문래 상세 보기' })).toBeVisible();
    await page.getByRole('button', { name: '닫기' }).tap();

    await map.evaluate((element) => element.scrollIntoView({ block: 'center' }));
    const box = (await map.boundingBox())!;
    const before = await page.evaluate(() => scrollY);
    const session = await page.context().newCDPSession(page);
    // 손가락을 아래로 쓸어 위로 올립니다. 이 화면은 지도 아래 남은 길이가 짧습니다.
    // synthesizeScrollGesture는 리눅스 Chrome(CI)에서 touchmove를 만들지 않아 터치를 직접 보냅니다.
    const touch = (type: 'touchStart' | 'touchMove', distance: number) =>
      session.send('Input.dispatchTouchEvent', {
        type,
        touchPoints: [{ x: box.x + 40, y: box.y + 60 + distance }],
      });
    await touch('touchStart', 0);
    for (let distance = 15; distance <= 150; distance += 15) await touch('touchMove', distance);
    await session.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await expect.poll(() => page.evaluate(() => scrollY)).toBeLessThan(before);
    const hint = page.getByText('지도를 한 번 누르면 움직일 수 있어요');
    await expect(hint).toBeVisible();
    await expect(hint).toBeHidden();

    // 관성으로 지도가 화면 밖에 있으면 tap()이 스크롤한 직후 눌러, 스크롤을 멈추는 탭으로 무시됩니다.
    await map.evaluate((element) => element.scrollIntoView({ block: 'center' }));
    await page.waitForTimeout(500);
    await map.tap({ position: { x: 40, y: 60 } });
    await expect(map).toHaveAttribute('data-touch', 'open');
    await page.getByRole('heading', { name: '청약 공고 탐색' }).tap();
    await expect(map).toHaveAttribute('data-touch', 'locked');
  });
});
