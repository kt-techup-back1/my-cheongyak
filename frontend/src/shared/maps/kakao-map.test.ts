import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { loadKakaoMaps as load } from './kakao-map';
import { holdWheelWhileScrolling } from './scroll-guard';

const sdkScript = () => document.head.querySelector<HTMLScriptElement>('script[src*="sdk.js"]');
let loadKakaoMaps: typeof load;

beforeEach(async () => {
  vi.resetModules();
  ({ loadKakaoMaps } = await import('./kakao-map'));
});
afterEach(() => {
  sdkScript()?.remove();
  delete window.kakao;
});

it('autoload=false, libraries=services로 불러오고 실패 뒤 다시 열면 새로 요청한다', async () => {
  const first = loadKakaoMaps('js-key');
  const firstScript = sdkScript();
  expect(firstScript?.src).toContain('appkey=js-key');
  expect(firstScript?.src).toContain('libraries=services');
  expect(firstScript?.src).toContain('autoload=false');
  firstScript!.onerror!(new Event('error'));
  await expect(first).rejects.toThrow('카카오맵을 불러오지 못했습니다.');

  const second = loadKakaoMaps('js-key');
  const maps = {
    Map: class {},
    load: (callback: () => void) => callback(),
  };
  window.kakao = { maps: maps as never };
  sdkScript()!.onload!(new Event('load'));
  await expect(second).resolves.toBe(maps);
});

it('maps.load가 없거나 초기화에 실패하면 오류를 돌려주고 다음 호출에서 재시도할 수 있다', async () => {
  const first = loadKakaoMaps('js-key');
  window.kakao = {};
  sdkScript()!.onload!(new Event('load'));
  await expect(first).rejects.toThrow('카카오맵 초기화에 실패했습니다.');
  expect(sdkScript()).toBeNull();
});

describe('페이지를 내리는 휠은 지도가 가로채지 않는다', () => {
  let viewport: HTMLDivElement;
  let zoomed: number;
  let controller: AbortController;
  let now: number;

  const pointer = (type: string, x = 0, y = 0) =>
    viewport.dispatchEvent(new MouseEvent(type, { clientX: x, clientY: y }));
  /** SDK처럼 지도 안쪽 요소에서 받은 휠만 셉니다. 페이지 스크롤(기본 동작)을 막으면 안 됩니다. */
  const wheel = () => {
    const event = new WheelEvent('wheel', { bubbles: true, cancelable: true, deltaY: 100 });
    viewport.firstElementChild!.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(false);
  };
  const pageScroll = () => document.dispatchEvent(new Event('scroll'));
  const wait = (ms: number) => (now += ms);

  beforeEach(() => {
    now = 1000;
    zoomed = 0;
    vi.spyOn(performance, 'now').mockImplementation(() => now);
    viewport = document.createElement('div');
    const tiles = document.createElement('div');
    tiles.addEventListener('wheel', () => zoomed++);
    viewport.append(tiles);
    document.body.append(viewport);
    controller = new AbortController();
    holdWheelWhileScrolling(viewport, controller.signal);
  });
  afterEach(() => {
    controller.abort();
    viewport.remove();
    vi.restoreAllMocks();
  });

  it('스크롤 중에 지도가 포인터 밑으로 들어오면, 좌표가 같은 이동 이벤트가 와도 확대하지 않는다', () => {
    pageScroll();
    pointer('pointerenter', 10, 10);
    wait(1000);
    pointer('pointermove', 10, 10);
    wheel();
    expect(zoomed).toBe(0);
  });

  it('지도 위에서 포인터를 움직이거나 누르면 휠이 지도로 간다', () => {
    pointer('pointerenter', 10, 10);
    pointer('pointermove', 12, 10);
    wheel();
    expect(zoomed).toBe(1);
    pointer('pointerleave');
    wheel();
    expect(zoomed).toBe(1);
    pointer('pointerdown');
    wheel();
    expect(zoomed).toBe(2);
  });

  it('지도 안 요소가 바뀌며 생긴 leave는 포인터가 지도 안에 있으면 무시한다', () => {
    vi.spyOn(viewport, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 0, 100, 100));
    pointer('pointerdown', 10, 10);
    pointer('pointerleave', 10, 10);
    wheel();
    expect(zoomed).toBe(1);
    pointer('pointerleave', 100, 10);
    wheel();
    expect(zoomed).toBe(1);
  });

  it('스크롤 직후의 작은 흔들림은 켜지 않고, 잠시 뒤 움직이면 켠다', () => {
    pointer('pointerenter', 10, 10);
    pageScroll();
    wait(100);
    pointer('pointermove', 11, 10);
    wheel();
    // 페이지 끝에서는 scroll이 더 오지 않아도 이어지는 휠(트랙패드 관성)을 스크롤로 봅니다.
    wait(200);
    pointer('pointermove', 12, 10);
    wheel();
    expect(zoomed).toBe(0);
    wait(300);
    pointer('pointermove', 13, 10);
    wheel();
    expect(zoomed).toBe(1);
  });

  it('다시 페이지를 스크롤하면 처음 상태로 돌아가고, 지도와 무관한 목록 스크롤은 상관없다', () => {
    pointer('pointerdown');
    const list = document.body.appendChild(document.createElement('ul'));
    list.dispatchEvent(new Event('scroll'));
    wheel();
    expect(zoomed).toBe(1);
    pageScroll();
    wheel();
    expect(zoomed).toBe(1);
    list.remove();
  });

  it('지도를 떠날 때 리스너를 모두 정리한다', () => {
    const removed = vi.fn();
    viewport.firstElementChild!.addEventListener('wheel', removed);
    controller.abort();
    wheel();
    expect(removed).toHaveBeenCalledOnce();
  });
});
