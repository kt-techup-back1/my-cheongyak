import { act, screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { handlers } from '../mocks/handlers';
import { openScreen, signOutScreen } from '../mocks/open-screen';

/* 실제 네이버를 부르지 않도록 화면이 쓰는 SDK 기능만 흉내 냅니다. */
class FakeMap {
  fitBounds = vi.fn();
  setCenter = vi.fn();
  setZoom = vi.fn();
  autoResize = vi.fn();
  destroy = vi.fn();
  constructor() {
    maps.push(this);
  }
}
class FakeMarker {
  removed = false;
  click?: () => void;
  readonly options: { title: string; position: { latitude: number } };
  constructor(options: FakeMarker['options']) {
    this.options = options;
    markers.push(this);
  }
  setMap() {
    this.removed = true;
  }
}
const maps: FakeMap[] = [];
const markers: FakeMarker[] = [];
const geocoded: string[] = [];
const sdk = {
  jsContentLoaded: true,
  Map: FakeMap,
  LatLng: function (latitude: number, longitude: number) {
    return { latitude, longitude };
  },
  Marker: FakeMarker,
  Event: {
    once: (_target: object, _event: string, listener: () => void) => queueMicrotask(listener),
    addListener: (target: FakeMarker, _event: string, listener: () => void) => {
      target.click = listener;
      return target;
    },
    removeListener: (target: FakeMarker) => delete target.click,
  },
  Service: {
    Status: { OK: 'OK' },
    geocode(
      { query }: { query: string },
      callback: (status: unknown, result: object) => void,
    ): void {
      geocoded.push(query);
      const number = Number(/\d+$/.exec(query)?.[0]);
      const addresses = query.includes('없는길')
        ? []
        : [{ roadAddress: query, x: '127', y: String(37 + number / 1000) }];
      callback('OK', { v2: { addresses } });
    },
  },
};

/* jsdom은 크기를 계산하지 않으므로 지도 영역의 크기를 직접 정합니다. */
let width = 800;
const observers = new Set<FakeResizeObserver>();
class FakeResizeObserver {
  targets: Element[] = [];
  readonly callback: (entries: { contentRect: object }[]) => void;
  constructor(callback: FakeResizeObserver['callback']) {
    this.callback = callback;
  }
  observe(target: Element) {
    this.targets.push(target);
    observers.add(this);
    queueMicrotask(() => observers.has(this) && this.emit());
  }
  disconnect() {
    observers.delete(this);
  }
  emit() {
    this.callback([{ contentRect: { width, height: width && 400 } }]);
  }
}
function resize(next: number) {
  width = next;
  act(() => observers.forEach((observer) => observer.emit()));
}

const announcement = (id: string, title = `공고 ${id}번`) => ({
  id,
  title,
  region: 'SEOUL',
  supplyTypes: ['APT'],
});
const detailOf = (id: string, noticeAddress = `서울특별시 중구 시험로 ${id}`) => ({
  ...announcement(id),
  noticeAddress,
  complexes: [] as { address?: string }[],
  schedules: [],
  supplies: [],
});

let pages: ReturnType<typeof announcement>[][] = [];
let details: (id: string, request: Request) => Response | Promise<Response>;
const requested: string[] = [];
const found = (id: string, address?: string) => HttpResponse.json(detailOf(id, address));

const server = setupServer(...handlers);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  document.documentElement.dataset.naverMapClientId = 'test-client';
  width = 800;
  maps.length = markers.length = geocoded.length = requested.length = 0;
  observers.clear();
  details = (id) => found(id);
  vi.stubGlobal('ResizeObserver', FakeResizeObserver);
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockImplementation(() => width);
  window.naver = { maps: sdk as never };
  vi.spyOn(document.head, 'append').mockImplementation((...nodes) => {
    queueMicrotask(() => {
      (nodes[0] as HTMLScriptElement).onload?.(new Event('load'));
    });
  });
  server.use(
    http.get('/api/v1/announcements', ({ request }) => {
      const page = Number(new URL(request.url).searchParams.get('page'));
      return HttpResponse.json({
        items: pages[page] ?? [],
        page,
        size: 20,
        totalElements: pages.length > 1 ? 20 + (pages[1]?.length ?? 0) : (pages[0]?.length ?? 0),
      });
    }),
    http.get('/api/v1/announcements/:id', ({ params, request }) => {
      requested.push(params.id as string);
      return details(params.id as string, request);
    }),
  );
});
afterEach(() => {
  signOutScreen();
  server.resetHandlers();
  vi.unstubAllGlobals();
  delete document.documentElement.dataset.naverMapClientId;
});
afterAll(() => server.close());

const shown = () => markers.filter((marker) => !marker.removed);
/** 문구는 렌더에서, 핀과 범위는 그 뒤의 effect에서 바뀌므로 남은 effect까지 실행하고 돌아옵니다. */
async function status(text: string) {
  await waitFor(() => expect(screen.getByText(/^네이버지도 ·/)).toHaveTextContent(text));
  await act(async () => {});
}
const open = (...items: ReturnType<typeof announcement>[]) => {
  pages = [items];
  return openScreen('/explore');
};
function deferred() {
  let release!: () => void;
  const promise = new Promise<void>((resolve) => (release = resolve));
  return { promise, release };
}

it('목록의 공고 위치를 핀으로 찍고 모두 보이게 맞춘 뒤, 핀에서 상세로 간다', async () => {
  const { router, user } = open(announcement('1'), announcement('2'));
  await status('네이버지도 · 표시 2건');
  expect(shown()).toHaveLength(2);
  expect(maps).toHaveLength(1);
  const [positions, options] = maps[0]!.fitBounds.mock.lastCall as [unknown[], object];
  expect(positions).toHaveLength(2);
  expect(options).toMatchObject({ maxZoom: 16 });

  act(() => shown()[0]!.click!());
  act(() => shown()[1]!.click!());
  const link = screen.getByRole('link', { name: '공고 2번 상세 보기' });
  expect(link).toHaveAttribute('href', '/notice/2');
  expect(document.querySelector('[data-notice="2"]')).toHaveClass('notice-highlight');
  await user.click(link);
  expect(router.state.location.pathname).toBe('/notice/2');
});

it('핀이 하나면 그 위치를 확대해 보여준다', async () => {
  open(announcement('5'));
  await status('표시 1건');
  expect(maps[0]!.setCenter).toHaveBeenLastCalledWith({ latitude: 37.005, longitude: 127 });
  expect(maps[0]!.setZoom).toHaveBeenLastCalledWith(16);
  expect(maps[0]!.fitBounds).not.toHaveBeenCalled();
});

it('같은 좌표의 공고는 핀 하나에 모아 모두 고를 수 있다', async () => {
  details = (id) => found(id, '서울특별시 중구 시험로 7');
  open(announcement('1'), announcement('2'));
  await status('표시 2건');
  expect(shown()).toHaveLength(1);
  act(() => shown()[0]!.click!());
  expect(screen.getAllByRole('link', { name: /상세 보기$/ })).toHaveLength(2);
});

it('공고 주소로 못 찾으면 단지 주소로 찾는다', async () => {
  details = (id) =>
    HttpResponse.json({
      ...detailOf(id, '서울특별시 중구 없는길 1'),
      complexes: [{ address: '서울특별시 중구 시험로 3' }],
    });
  open(announcement('1'));
  await status('표시 1건');
  expect(geocoded).toEqual(['서울특별시 중구 없는길 1', '서울특별시 중구 시험로 3']);
});

it('못 찾은 공고에는 핀을 만들지 않고, 일부 조회가 실패하면 건수를 알리고 그 공고만 다시 조회한다', async () => {
  let broken = true;
  details = (id) => {
    if (id === '2') return found(id, '서울특별시 중구 없는길 2');
    if (id === '3' && broken) return HttpResponse.json({ code: 'INTERNAL' }, { status: 500 });
    return found(id);
  };
  const { user } = open(announcement('1'), announcement('2'), announcement('3'));
  await status('표시 1건 · 위치를 못 찾은 1건 · 조회 실패 1건');
  expect(shown()).toHaveLength(1);

  broken = false;
  requested.length = 0;
  await user.click(screen.getByRole('button', { name: '위치 다시 조회' }));
  await status('표시 2건 · 위치를 못 찾은 1건');
  expect(requested).toEqual(['3']);
});

it('요청 제한에 걸리면 남은 공고를 더 조회하지 않는다', async () => {
  details = () => HttpResponse.json({ code: 'RATE_LIMITED' }, { status: 429 });
  open(...Array.from({ length: 12 }, (_, index) => announcement(String(index + 1))));
  await status('조회 실패 12건');
  expect(requested.length).toBeLessThanOrEqual(4);
});

it('상세 조회는 동시에 4건까지만 보낸다', async () => {
  const gate = deferred();
  details = async (id) => {
    await gate.promise;
    return found(id);
  };
  open(...Array.from({ length: 9 }, (_, index) => announcement(String(index + 1))));
  await status('위치를 찾는 중');
  await waitFor(() => expect(requested).toHaveLength(4));
  await new Promise((resolve) => setTimeout(resolve, 30));
  expect(requested).toHaveLength(4);
  gate.release();
  await status('표시 9건');
});

it('필터를 바꾸면 이전 조회를 취소하고, 이전 핀을 지우며, 찾은 공고는 다시 조회하지 않는다', async () => {
  const gate = deferred();
  let slow: AbortSignal | undefined;
  details = async (id, request) => {
    if (id === '2' && !slow) {
      slow = request.signal;
      await gate.promise;
    }
    return found(id);
  };
  const { user } = open(announcement('1', '가람 공고'), announcement('2', '나루 공고'));
  await waitFor(() => expect(geocoded).toHaveLength(1));
  const query = screen.getByRole('searchbox', { name: '공고 검색' });
  await user.type(query, '가람');
  await waitFor(() => expect(slow?.aborted).toBe(true));
  gate.release();
  await status('표시 1건');
  expect(shown()).toHaveLength(1);

  await user.type(query, '없음');
  await status('표시할 공고가 없습니다');
  expect(shown()).toHaveLength(0);

  requested.length = 0;
  await user.clear(query);
  await status('표시 2건');
  expect(requested).toEqual(['2']);
  expect(maps).toHaveLength(1);
});

it('페이지를 넘기면 이전 페이지의 핀을 지운다', async () => {
  pages = [[announcement('1')], [announcement('2')]];
  const { user } = openScreen('/explore');
  await status('표시 1건');
  await user.click(screen.getByRole('button', { name: '다음' }));
  await waitFor(() => expect(requested).toContain('2'));
  await status('표시 1건');
  expect(shown().map((marker) => marker.options.position.latitude)).toEqual([37.002]);
});

it('숨은 동안 바뀐 핀은 지도가 다시 보일 때 범위를 맞춘다', async () => {
  const { user } = open(announcement('1', '가람 공고'), announcement('2', '나루 공고'));
  await status('표시 2건');
  resize(0);
  maps[0]!.setCenter.mockClear();
  await user.type(screen.getByRole('searchbox', { name: '공고 검색' }), '나루');
  await status('표시 1건');
  expect(maps[0]!.setCenter).not.toHaveBeenCalled();
  resize(390);
  expect(maps[0]!.setCenter).toHaveBeenLastCalledWith({ latitude: 37.002, longitude: 127 });

  // 사용자가 지도를 옮긴 뒤 크기가 바뀌어도 다시 끌어오지 않습니다.
  resize(380);
  expect(maps[0]!.setCenter).toHaveBeenCalledTimes(1);
});

it('지도가 보이기 전에는 위치를 조회하지 않는다', async () => {
  width = 0;
  open(announcement('1'));
  await screen.findByRole('link', { name: /공고 1번/ });
  await new Promise((resolve) => setTimeout(resolve, 30));
  expect(requested).toEqual([]);
  resize(390);
  await status('표시 1건');
});

it('공고 이름은 HTML로 해석하지 않고 SDK에 넘기지 않는다', async () => {
  const title = '<img src=x onerror=alert(1)>';
  open(announcement('1', title));
  await status('표시 1건');
  expect(shown()[0]!.options.title).not.toContain('<');
  act(() => shown()[0]!.click!());
  expect(screen.getByRole('link', { name: `${title} 상세 보기` })).toBeInTheDocument();
  expect(document.querySelector('img[src="x"]')).toBeNull();
});

// 거절된 키는 모듈에 남으므로 마지막에 확인합니다.
it('지도 인증이 거절되면 핀을 지우고 참고 지도로 바꾼다', async () => {
  open(announcement('1'));
  await status('표시 1건');
  act(() => window.navermap_authFailure!());
  expect(await screen.findByText(/인증에 실패했습니다/)).toBeVisible();
  expect(screen.getByText(/참고 지도 · 공고 위치를 표시하지 않습니다/)).toBeVisible();
  expect(shown()).toHaveLength(0);
});
