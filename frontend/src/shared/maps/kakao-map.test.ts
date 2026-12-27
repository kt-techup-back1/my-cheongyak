import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { loadKakaoMaps as load } from './kakao-map';
import { holdMapWhileScrolling } from './scroll-guard';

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
    holdMapWhileScrolling(viewport, controller.signal);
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

describe('터치는 지도를 탭하기 전까지 페이지를 스크롤한다', () => {
  let viewport: HTMLDivElement;
  let received: string[];
  let controller: AbortController;
  let now: number;

  /** jsdom에는 Touch 생성자가 없어 좌표 목록만 붙입니다. */
  function touch(type: string, points: [number, number][], target: Element = viewport) {
    const event = new Event(type, { bubbles: true, cancelable: true });
    const touches = points.map(([clientX, clientY]) => ({ clientX, clientY }));
    Object.defineProperties(event, {
      touches: { value: type === 'touchend' || type === 'touchcancel' ? [] : touches },
      changedTouches: { value: touches },
    });
    target.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(false);
  }
  const inner = () => viewport.firstElementChild!;
  const swipe = () => {
    touch('touchstart', [[50, 50]], inner());
    touch('touchmove', [[50, 10]], inner());
    touch('touchcancel', [[50, 10]], inner());
  };
  const tap = () => {
    touch('touchstart', [[50, 50]], inner());
    touch('touchend', [[50, 50]], inner());
  };
  /** SDK처럼 안쪽 요소가 한 손가락 이동을 받는지 봅니다. */
  const sdkDrags = () => {
    received = [];
    touch('touchmove', [[20, 20]], inner());
    return received.length > 0;
  };
  const hint = () => viewport.querySelector<HTMLElement>('.map-touch-hint');

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    now = 1000;
    vi.spyOn(performance, 'now').mockImplementation(() => now);
    viewport = document.createElement('div');
    const tiles = document.createElement('div');
    tiles.addEventListener('touchmove', () => received.push('move'));
    viewport.append(tiles);
    document.body.append(viewport);
    controller = new AbortController();
    received = [];
    holdMapWhileScrolling(viewport, controller.signal);
  });
  afterEach(() => {
    controller.abort();
    viewport.remove();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it('탭하기 전 한 손가락 이동은 SDK에 가지 않고, 두 손가락 이동은 간다', () => {
    expect(viewport.dataset.touch).toBe('locked');
    expect(sdkDrags()).toBe(false);
    received = [];
    touch(
      'touchmove',
      [
        [20, 20],
        [60, 60],
      ],
      inner(),
    );
    expect(received).toHaveLength(1);
  });

  it('탭하면 끌 수 있고, 지도 바깥을 만지면 다시 잠근다', () => {
    tap();
    expect(viewport.dataset.touch).toBe('open');
    expect(sdkDrags()).toBe(true);
    touch('touchstart', [[5, 5]], document.body);
    expect(viewport.dataset.touch).toBe('locked');
    expect(sdkDrags()).toBe(false);
  });

  it('페이지를 스크롤하면 다시 잠그고, 지도와 무관한 목록 스크롤은 상관없다', () => {
    tap();
    const list = document.body.appendChild(document.createElement('ul'));
    list.dispatchEvent(new Event('scroll'));
    expect(viewport.dataset.touch).toBe('open');
    document.dispatchEvent(new Event('scroll'));
    expect(viewport.dataset.touch).toBe('locked');
    list.remove();
  });

  it('쓸기·두 손가락·스크롤을 멈추는 탭은 잠금을 풀지 않는다', () => {
    swipe();
    touch('touchstart', [[50, 50]], inner());
    touch(
      'touchstart',
      [
        [50, 50],
        [80, 80],
      ],
      inner(),
    );
    touch('touchend', [[80, 80]], inner());
    touch('touchend', [[50, 50]], inner());
    expect(viewport.dataset.touch).toBe('locked');
    document.dispatchEvent(new Event('scroll'));
    now += 100;
    tap();
    expect(viewport.dataset.touch).toBe('locked');
    now += 300;
    tap();
    expect(viewport.dataset.touch).toBe('open');
  });

  it.each([
    [10, 'open'],
    [11, 'locked'],
  ])('한 손가락이 %ipx 움직이고 떨어지면 %s 상태가 된다', (distance, expected) => {
    touch('touchstart', [[50, 50]], inner());
    touch('touchmove', [[50, 50 + distance]], inner());
    touch('touchend', [[50, 50 + distance]], inner());
    expect(viewport.dataset.touch).toBe(expected);
  });

  it('지도 밖에 닿은 손가락과의 두 손가락 조작도 탭이 아니다', () => {
    touch('touchstart', [[50, 50]], inner());
    touch(
      'touchmove',
      [
        [50, 50],
        [400, 400],
      ],
      inner(),
    );
    touch('touchend', [[50, 50]], inner());
    expect(viewport.dataset.touch).toBe('locked');
  });

  it('잠긴 지도를 쓸면 화면 읽기에서 감춘 안내를 잠깐 보여 준다', () => {
    tap();
    swipe();
    expect(hint()).toBeNull();
    document.dispatchEvent(new Event('scroll'));
    swipe();
    expect(hint()).toHaveTextContent('지도를 한 번 누르면 움직일 수 있어요');
    expect(hint()).toHaveAttribute('aria-hidden', 'true');
    expect(hint()).toHaveAttribute('data-shown');
    vi.advanceTimersByTime(2000);
    expect(hint()).not.toHaveAttribute('data-shown');
  });

  it('지도를 떠날 때 안내와 잠금 표시, 리스너를 정리한다', () => {
    swipe();
    controller.abort();
    expect(hint()).toBeNull();
    expect(viewport.dataset.touch).toBeUndefined();
    expect(sdkDrags()).toBe(true);
  });
});
