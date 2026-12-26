import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { expect, test } from '../fixtures';

/**
 * 실제 카카오맵 대신 축척과 중심으로 위경도를 화면 좌표에 옮기는 대역입니다. 지역 말풍선의 위치·겹침·글자 잘림을
 * 브라우저에서 확인합니다. SHOT_DIR을 지정하면 화면을 저장합니다.
 */
async function setupProjectedMap(page: Page) {
  await page.context().route(/dapi\.kakao\.com\/v2\/maps\/sdk\.js/, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: 'application/javascript',
      body: `
        (() => {
          const overlays = new Set();
          class MockMap {
            constructor(el, options) {
              this.el = el;
              this.center = options.center;
              this.level = options.level;
              this.listeners = {};
              el.style.position = 'relative';
              el.style.overflow = 'hidden';
              el.style.background = '#e9efe9';
              window.__map = this;
            }
            draw() { overlays.forEach((overlay) => overlay.place()); }
            relayout() { this.draw(); }
            setCenter(center) { this.center = center; this.draw(); }
            getCenter() {
              return { getLat: () => this.center.latitude, getLng: () => this.center.longitude };
            }
            setLevel(level) {
              this.level = level;
              this.draw();
              (this.listeners.zoom_changed ?? []).forEach((listener) => listener());
            }
            getLevel() { return this.level; }
            setBounds() {}
            setZoomable() {}
            addControl() {}
          }
          class MockOverlay {
            constructor(options) {
              this.options = options;
              this.wrapper = document.createElement('div');
              this.wrapper.style.position = 'absolute';
              this.wrapper.style.transform = 'translate(' + -100 * (options.xAnchor ?? 0.5) + '%, '
                + -100 * (options.yAnchor ?? 1) + '%)';
              this.wrapper.append(options.content);
              options.map.el.append(this.wrapper);
              overlays.add(this);
              this.place();
            }
            place() {
              const { map, position } = this.options;
              const metersPerPixel = 0.25 * 2 ** (map.level - 1);
              const x = (position.longitude - map.center.longitude) * 88000 / metersPerPixel;
              const y = (map.center.latitude - position.latitude) * 111000 / metersPerPixel;
              this.wrapper.style.left = 'calc(50% + ' + x + 'px)';
              this.wrapper.style.top = 'calc(50% + ' + y + 'px)';
            }
            setZIndex(z) { this.wrapper.style.zIndex = String(z); }
            setMap(map) { if (map === null) { overlays.delete(this); this.wrapper.remove(); } }
          }
          window.kakao = {
            maps: {
              load: (callback) => callback(),
              Map: MockMap,
              LatLng: function (latitude, longitude) { return { latitude, longitude }; },
              LatLngBounds: class { extend() {} },
              CustomOverlay: MockOverlay,
              event: {
                addListener: (target, type, listener) => {
                  if (type === 'tilesloaded') queueMicrotask(listener);
                  else (target.listeners[type] ??= []).push(listener);
                },
                removeListener: (target, type, listener) => {
                  target.listeners[type] = (target.listeners[type] ?? []).filter((it) => it !== listener);
                },
              },
              services: {
                Status: { OK: 'OK', ZERO_RESULT: 'ZERO_RESULT', ERROR: 'ERROR' },
                Geocoder: class {
                  addressSearch(query, callback) {
                    callback([{
                      address: { address_name: query, region_1depth_name: '서울',
                        main_address_no: '27', sub_address_no: '1' },
                      x: '126.895', y: '37.517',
                    }], 'OK', { hasNextPage: false });
                  }
                },
                Places: class { keywordSearch(_query, callback) { callback([], 'ZERO_RESULT'); } },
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

const zoom = (page: Page, level: number) =>
  page.evaluate((next) => {
    const map = (window as unknown as { __map: MapStub }).__map;
    map.setCenter({ latitude: 37.49, longitude: 127.0 });
    map.setLevel(next);
  }, level);
interface MapStub {
  setCenter(center: { latitude: number; longitude: number }): void;
  setLevel(level: number): void;
  getLevel(): number;
}

for (const [width, height] of [
  [390, 844],
  [1440, 900],
] as const) {
  test(`${width}px에서 지역 말풍선이 잘리거나 겹치지 않고 키보드로 지역을 고른다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width, height });
    await setupProjectedMap(page);
    await page.goto('/explore');
    if (width < 700) await page.getByRole('button', { name: '지도', exact: true }).click();
    await expect(page.getByText('카카오맵 · 표시 1건')).toBeVisible();

    // 핀에 맞춘 범위 조정이 끝난 뒤 축척을 바꿉니다.
    await expect
      .poll(() => page.evaluate(() => (window as unknown as { __map: MapStub }).__map.getLevel()))
      .toBe(3);
    await zoom(page, 11);
    const seoul = page.getByRole('button', {
      name: '3일 내 마감 1건 서울 접수 중 2건 예정 4건, 이 지역 공고 보기',
    });
    const gyeonggi = page.getByRole('button', {
      name: '경기 접수 중 0건 예정 0건, 이 지역 공고 보기',
    });
    await expect(seoul).toBeVisible();
    await expect(gyeonggi).toBeVisible();
    await expect(page.locator('.notice-pin')).toBeHidden();

    const stage = (await page.locator('.kakao-map').boundingBox())!;
    const boxes = [(await seoul.boundingBox())!, (await gyeonggi.boundingBox())!] as const;
    for (const box of boxes) {
      expect(box.x).toBeGreaterThanOrEqual(stage.x);
      expect(box.y).toBeGreaterThanOrEqual(stage.y);
      expect(box.x + box.width).toBeLessThanOrEqual(stage.x + stage.width);
      expect(box.y + box.height).toBeLessThanOrEqual(stage.y + stage.height);
    }
    expect(boxes[0].y + boxes[0].height).toBeLessThanOrEqual(boxes[1].y);
    expect(
      await page
        .locator('.region-bubble, .region-bubble span')
        .evaluateAll((elements) =>
          elements.every((element) => element.scrollWidth <= element.clientWidth + 1),
        ),
    ).toBe(true);
    const accessibility = await new AxeBuilder({ page }).include('#variant-map').analyze();
    expect(accessibility.violations).toEqual([]);
    const shots = process.env.SHOT_DIR;
    if (shots)
      await page.locator('#variant-map').screenshot({ path: `${shots}/419-bubbles-${width}.png` });

    await seoul.focus();
    await page.keyboard.press('Enter');
    await expect(page.locator('.notice-pin')).toBeVisible();
    await expect(page.locator('.kakao-map')).toBeFocused();
    await expect(page.locator('#notice-filters #region')).toContainText('서울');
    if (shots)
      await page.locator('#variant-map').screenshot({ path: `${shots}/419-pins-${width}.png` });
  });
}
