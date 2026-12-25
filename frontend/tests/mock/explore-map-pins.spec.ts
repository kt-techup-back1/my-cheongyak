import AxeBuilder from '@axe-core/playwright';
import type { Page } from '@playwright/test';
import { expect, test } from '../fixtures';

/**
 * 실제 네이버 지도 외부 호출 없이 브라우저에서 커스텀 핀의 렌더링·대비·키보드 이동·반응형을 검증합니다.
 */
async function setupNaverMapStub(page: Page) {
  await page.context().route(/oapi\.map\.naver\.com\/openapi\/v3\/maps\.js/, async (route) => {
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
            }
            autoResize() {}
            setCenter() {}
            setZoom() {}
            fitBounds() {}
            destroy() { this.el.replaceChildren(); }
          }
          class MockMarker {
            constructor(opts) {
              this.opts = opts;
              this.wrapper = document.createElement('div');
              this.wrapper.style.position = 'absolute';
              this.wrapper.style.left = '50%';
              this.wrapper.style.top = '50%';
              this.wrapper.style.zIndex = String(opts.zIndex ?? 10);
              if (opts.icon && opts.icon.content) {
                this.wrapper.append(opts.icon.content);
              }
              opts.map.el.append(this.wrapper);
            }
            setZIndex(z) { this.wrapper.style.zIndex = String(z); }
            setMap(m) { if (m === null) this.wrapper.remove(); }
          }
          window.naver = {
            maps: {
              jsContentLoaded: true,
              Map: MockMap,
              LatLng: function (latitude, longitude) { return { latitude, longitude }; },
              Marker: MockMarker,
              Event: {
                once: (_t, _e, cb) => queueMicrotask(cb),
                addListener: () => ({}),
                removeListener: () => {},
              },
              Service: {
                Status: { OK: 'OK' },
                geocode: ({ query }, cb) => {
                  const table = {
                    '서울특별시 영등포구 문래동3가 27-1': [
                      {
                        jibunAddress: '서울특별시 영등포구 문래동3가 27-1',
                        x: '126.895',
                        y: '37.517',
                      },
                    ],
                  };
                  cb('OK', { v2: { addresses: table[query] ?? [] } });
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
        document.documentElement.dataset.naverMapClientId = 'test-e2e-client';
      }
    };
    apply();
    new MutationObserver(apply).observe(document, { childList: true });
  });
}

for (const colorScheme of ['light', 'dark'] as const) {
  test(`1440px ${colorScheme} 모드에서 커스텀 핀 가독성·키보드 상세 이동과 접근성을 확인한다`, async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.emulateMedia({ colorScheme });
    await setupNaverMapStub(page);

    await page.goto('/explore');
    await expect(page.getByText('네이버지도 · 표시 1건')).toBeVisible();

    const pin = page.getByRole('button', {
      name: '해링턴 플레이스 문래, 26평 최저 17.8억 (분양가 17.8억~18.3억)',
    });
    await expect(pin).toContainText('26평');
    await expect(pin).toContainText('최저 17.8억');

    await pin.hover();
    await pin.focus();
    await page.keyboard.press('Enter');
    await expect(pin).toHaveAttribute('aria-pressed', 'true');
    const detailLink = page.getByRole('link', { name: '해링턴 플레이스 문래 상세 보기' });
    await expect(detailLink).toBeFocused();
    await expect(page.locator('.map-selection-meta')).toHaveText(
      '전용 26평 · 최고가 17.8억~18.3억',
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
    await setupNaverMapStub(page);

    await page.goto('/explore');
    await page.getByRole('button', { name: '지도', exact: true }).click();
    await expect(page.getByText('네이버지도 · 표시 1건')).toBeVisible();

    const pin = page.getByRole('button', {
      name: '해링턴 플레이스 문래, 26평 최저 17.8억 (분양가 17.8억~18.3억)',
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
