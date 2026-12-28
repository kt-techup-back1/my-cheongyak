import { act, screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { handlers } from '../mocks/handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import type {
  KakaoAddressResult,
  KakaoPlacePagination,
  KakaoPlaceResult,
} from '../shared/maps/kakao-map';

/* 실제 카카오맵을 부르지 않도록 화면이 쓰는 SDK 기능만 흉내 냅니다. */
class FakeMap {
  setBounds = vi.fn();
  level = 8;
  center = { latitude: 37.5665, longitude: 126.978 };
  setCenter = vi.fn((center: FakeMap['center']) => {
    this.center = center;
  });
  setLevel = vi.fn((level: number) => {
    const changed = level !== this.level;
    this.level = level;
    if (changed) this.emit('zoom_changed');
  });
  getLevel() {
    return this.level;
  }
  getCenter() {
    const { latitude, longitude } = this.center;
    return { getLat: () => latitude, getLng: () => longitude };
  }
  setZoomable = vi.fn();
  addControl = vi.fn();
  relayout = vi.fn();
  readonly element: HTMLElement;
  readonly listeners = new Map<string, Set<() => void>>();
  constructor(element: HTMLElement) {
    this.element = element;
    maps.push(this);
  }
  getProjection() {
    if (!projectionFn) return undefined as never;
    const fn = projectionFn;
    return {
      containerPointFromCoords: (latlng: { latitude: number; longitude: number }) => fn(latlng),
    };
  }
  emit(event: string) {
    for (const listener of this.listeners.get(event) ?? []) listener();
  }
}
class FakeLatLngBounds {
  readonly points: unknown[] = [];
  extend(point: unknown) {
    this.points.push(point);
  }
}
class FakeCustomOverlay {
  removed = false;
  zIndex: number;
  readonly options: {
    map?: FakeMap;
    position: { latitude: number; longitude: number };
    content?: HTMLElement;
    clickable?: boolean;
    zIndex?: number;
  };
  constructor(options: FakeCustomOverlay['options']) {
    this.options = options;
    this.zIndex = options.zIndex ?? 0;
    if (options.content && options.map?.element) {
      options.map.element.append(options.content);
    }
    overlays.push(this);
  }
  setZIndex(next: number) {
    this.zIndex = next;
  }
  setMap(target: FakeMap | null) {
    if (target === null) {
      this.removed = true;
      this.options.content?.remove();
    }
  }
}

const maps: FakeMap[] = [];
const overlays: FakeCustomOverlay[] = [];
const addressQueries: string[] = [];
const addressOptions: Array<{ analyze_type?: unknown } | undefined> = [];
const keywordQueries: string[] = [];

let addressResponder: ((query: string) => KakaoAddressResult[]) | undefined;
let keywordResponder:
  | ((query: string) => { results: KakaoPlaceResult[]; pagination?: KakaoPlacePagination })
  | undefined;
let projectionFn:
  ((latlng: { latitude: number; longitude: number }) => { x: number; y: number }) | undefined;
let failScriptLoad = false;

const sdk = {
  load: (callback: () => void) => callback(),
  Map: FakeMap,
  LatLng: function (latitude: number, longitude: number) {
    return { latitude, longitude };
  },
  LatLngBounds: FakeLatLngBounds,
  Marker: FakeCustomOverlay,
  CustomOverlay: FakeCustomOverlay,
  ZoomControl: class {},
  ControlPosition: { TOPRIGHT: 'TOPRIGHT' },
  event: {
    addListener: (target: FakeMap, event: string, listener: () => void) => {
      if (event === 'tilesloaded') {
        queueMicrotask(listener);
        return;
      }
      const set = target.listeners.get(event) ?? new Set<() => void>();
      set.add(listener);
      target.listeners.set(event, set);
    },
    removeListener: (target: FakeMap, event: string, listener: () => void) => {
      target.listeners.get(event)?.delete(listener);
    },
  },
  services: {
    Status: { OK: 'OK', ZERO_RESULT: 'ZERO_RESULT', ERROR: 'ERROR' },
    AnalyzeType: { EXACT: 'EXACT', SIMILAR: 'SIMILAR' },
    Geocoder: class {
      addressSearch(
        query: string,
        callback: (
          results: KakaoAddressResult[],
          status: string,
          pagination?: KakaoPlacePagination,
        ) => void,
        options?: { analyze_type?: unknown },
      ): void {
        addressQueries.push(query);
        addressOptions.push(options);
        if (addressResponder) {
          const results = addressResponder(query);
          callback(results, results.length ? 'OK' : 'ZERO_RESULT', { hasNextPage: false });
          return;
        }
        const number = Number(/\d+$/.exec(query)?.[0]);
        if (query.includes('없는길') || !Number.isFinite(number)) {
          callback([], 'ZERO_RESULT');
          return;
        }
        callback(
          [
            {
              road_address: {
                address_name: query,
                region_1depth_name: query.startsWith('경기도') ? '경기' : '서울',
                main_building_no: String(number),
              },
              x: '127',
              y: String(37 + number / 1000),
            },
          ],
          'OK',
          { hasNextPage: false },
        );
      }
    },
    Places: class {
      keywordSearch(
        query: string,
        callback: (
          results: KakaoPlaceResult[],
          status: string,
          pagination?: KakaoPlacePagination,
        ) => void,
      ): void {
        keywordQueries.push(query);
        if (keywordResponder) {
          const { results, pagination } = keywordResponder(query);
          callback(results, results.length ? 'OK' : 'ZERO_RESULT', pagination);
          return;
        }
        callback([], 'ZERO_RESULT');
      }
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
const detailOf = (
  id: string,
  noticeAddress = `서울특별시 중구 시험로 ${id}`,
  overrides: Record<string, unknown> = {},
) => ({
  ...announcement(id),
  noticeAddress,
  complexes: [] as { name?: string; address?: string | null; housingModels?: unknown[] }[],
  unassignedHousingModels: [] as unknown[],
  schedules: [],
  supplies: [],
  ...overrides,
});

let pages: ReturnType<typeof announcement>[][] = [];
let details: (id: string, request: Request) => Response | Promise<Response>;
const requested: string[] = [];
const found = (id: string, address?: string) => HttpResponse.json(detailOf(id, address));

const server = setupServer(...handlers);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  document.documentElement.dataset.kakaoMapsJsKey = 'test-js-key';
  width = 800;
  maps.length =
    overlays.length =
    addressQueries.length =
    addressOptions.length =
    keywordQueries.length =
    requested.length =
      0;
  addressResponder = undefined;
  keywordResponder = undefined;
  projectionFn = undefined;
  failScriptLoad = false;
  observers.clear();
  details = (id) => found(id);
  vi.stubGlobal('ResizeObserver', FakeResizeObserver);
  vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockImplementation(() => width);
  window.kakao = { maps: sdk as never };
  vi.spyOn(document.head, 'append').mockImplementation((...nodes) => {
    const script = nodes[0] as HTMLScriptElement;
    queueMicrotask(() => {
      if (failScriptLoad) script.onerror?.(new Event('error'));
      else script.onload?.(new Event('load'));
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
  delete document.documentElement.dataset.kakaoMapsJsKey;
});
afterAll(() => server.close());

const shown = () => overlays.filter((overlay) => !overlay.removed);
/** 포인터를 쓰기 전의 휠이 SDK가 듣는 지도 안쪽까지 가는지 봅니다. */
function sdkReceivesWheel(viewport: HTMLElement): boolean {
  const inner = viewport.appendChild(document.createElement('div'));
  const listener = vi.fn();
  inner.addEventListener('wheel', listener);
  inner.dispatchEvent(new WheelEvent('wheel', { bubbles: true }));
  inner.remove();
  return listener.mock.calls.length > 0;
}
/** 문구는 렌더에서, 핀과 범위는 그 뒤의 effect에서 바뀌므로 남은 effect까지 실행하고 돌아옵니다. */
async function status(text: string) {
  await waitFor(() => expect(screen.getByText(/^카카오맵 ·/)).toHaveTextContent(text));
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

// SDK 모듈 캐시가 생기기 전에 실패→참고 지도 대체와 다음 시도의 복구를 먼저 확인합니다.
it('카카오맵 SDK를 불러오지 못하면 참고 지도로 대체한다', async () => {
  failScriptLoad = true;
  open(announcement('1'));
  expect(await screen.findByText(/카카오맵을 불러오지 못했습니다/)).toBeVisible();
  expect(screen.getByText(/참고 지도 · 공고 위치를 표시하지 않습니다/)).toBeVisible();
  expect(shown()).toHaveLength(0);
});

it('목록의 공고 위치를 핀으로 찍고 모두 보이게 맞춘 뒤, 핀에서 상세로 간다', async () => {
  const { router, user } = open(announcement('1'), announcement('2'));
  await status('카카오맵 · 표시 2건');
  expect(shown()).toHaveLength(2);
  expect(maps).toHaveLength(1);
  expect(maps[0]!.setZoomable).toHaveBeenLastCalledWith(true);
  expect(sdkReceivesWheel(maps[0]!.element)).toBe(false);
  expect(maps[0]!.element.dataset.touch).toBe('locked');
  const [bounds] = maps[0]!.setBounds.mock.lastCall as [FakeLatLngBounds];
  expect(bounds.points).toHaveLength(2);

  await user.click(screen.getByRole('button', { name: '공고 1번, 미확인' }));
  await user.click(screen.getByRole('button', { name: '공고 2번, 미확인' }));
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
  expect(maps[0]!.setLevel).toHaveBeenLastCalledWith(3);
  expect(maps[0]!.setBounds).not.toHaveBeenCalled();
});

it('같은 좌표의 공고는 핀 하나에 모아 모두 고를 수 있다', async () => {
  details = (id) => found(id, '서울특별시 중구 시험로 7');
  const { user } = open(announcement('1'), announcement('2'));
  await status('표시 2건');
  expect(shown()).toHaveLength(1);
  await user.click(screen.getByRole('button', { name: /공고 1번 외 1건/ }));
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
  expect(addressQueries).toEqual(['서울특별시 중구 없는길 1', '서울특별시 중구 시험로 3']);
});

it('못 찾은 공고에는 핀을 만들지 않고, 일부 조회가 실패하면 건수를 알리고 다시 조회한다', async () => {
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
  await user.click(screen.getByRole('button', { name: '위치 다시 조회' }));
  await status('표시 2건 · 위치를 못 찾은 1건');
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

it('필터를 바꾸면 이전 조회를 취소하고 이전 핀을 지우며, 카카오 좌표를 재사용 캐시에 남기지 않는다', async () => {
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
  await waitFor(() => expect(addressQueries).toHaveLength(1));
  const query = screen.getByRole('searchbox', { name: '공고 검색' });
  await user.type(query, '가람');
  await waitFor(() => expect(slow?.aborted).toBe(true));
  gate.release();
  await status('표시 1건');
  expect(shown()).toHaveLength(1);

  await user.type(query, '없음');
  await status('표시할 공고가 없습니다');
  expect(shown()).toHaveLength(0);

  addressQueries.length = 0;
  await user.clear(query);
  await status('표시 2건');
  expect(addressQueries).toContain('서울특별시 중구 시험로 1');
  expect(addressQueries).toContain('서울특별시 중구 시험로 2');
  expect(maps).toHaveLength(1);
});

it('페이지를 넘기면 이전 페이지의 핀을 지운다', async () => {
  pages = [[announcement('1')], [announcement('2')]];
  const { user } = openScreen('/explore');
  await status('표시 1건');
  await user.click(screen.getByRole('button', { name: '다음' }));
  await waitFor(() => expect(requested).toContain('2'));
  await status('표시 1건');
  expect(shown().map((overlay) => overlay.options.position.latitude)).toEqual([37.002]);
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

it('공고 이름은 HTML로 해석하지 않고 DOM 텍스트로만 넣는다', async () => {
  const title = '<img src=x onerror=alert(1)>';
  const { user } = open(announcement('1', title));
  await status('표시 1건');
  await user.click(screen.getByRole('button', { name: `${title}, 미확인` }));
  expect(screen.getByRole('link', { name: `${title} 상세 보기` })).toBeInTheDocument();
  expect(document.querySelector('img[src="x"]')).toBeNull();
});

it('단일·다중 주택형과 미확인 공고를 정해진 가격·평수 규칙으로 핀에 표시한다', async () => {
  details = (id) => {
    if (id === '1') {
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 1', {
          complexes: [
            {
              id: '101',
              name: '단일단지',
              address: null,
              associationStatus: 'VERIFIED',
              housingModels: [
                {
                  id: '1001',
                  name: '84A',
                  exclusiveAreaM2: 84.94,
                  topPriceWon: 700_000_000,
                  specialHouseholdTotal: null,
                  supplyQuantities: [],
                },
              ],
            },
          ],
        }),
      );
    }
    if (id === '2') {
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 2', {
          complexes: [
            {
              id: '102',
              name: '다중단지',
              address: null,
              associationStatus: 'VERIFIED',
              housingModels: [
                {
                  id: '1002',
                  name: '59A',
                  exclusiveAreaM2: 59.92,
                  topPriceWon: 520_000_000,
                  specialHouseholdTotal: null,
                  supplyQuantities: [],
                },
                {
                  id: '1003',
                  name: '114A',
                  exclusiveAreaM2: 114.8,
                  topPriceWon: 980_000_000,
                  specialHouseholdTotal: null,
                  supplyQuantities: [],
                },
              ],
            },
          ],
        }),
      );
    }
    return HttpResponse.json(detailOf(id, '서울특별시 중구 시험로 3'));
  };

  open(
    announcement('1', '단일 공고'),
    announcement('2', '다중 공고'),
    announcement('3', '미확인 공고'),
  );
  await status('표시 3건');

  const pin1 = screen.getByRole('button', {
    name: '단일 공고, 26평 최고가 7억 (주택형별 최고가 7억)',
  });
  expect(pin1).toHaveTextContent('26평 최고가 7억');
  expect(pin1).toHaveAttribute('data-state', 'priced');

  const pin2 = screen.getByRole('button', {
    name: '다중 공고, 18~35평 최고가 5.2억~ (주택형별 최고가 5.2억~9.8억)',
  });
  expect(pin2).toHaveTextContent('18~35평 최고가 5.2억~');
  expect(pin2).toHaveAttribute('data-state', 'priced');

  const pin3 = screen.getByRole('button', { name: '미확인 공고, 미확인' });
  expect(pin3).toHaveTextContent('미확인');
  expect(pin3).toHaveAttribute('data-state', 'unknown');
  expect(addressOptions).toContainEqual({ analyze_type: 'EXACT' });
});

it('블록·동 주소 공고는 카카오 Places.keywordSearch로 검증된 단지만 표시하고, 모델하우스·타지역·모호한 결과는 거부한다', async () => {
  keywordResponder = (query) => {
    if (query === '경기도 김포시 고촌센트럴자이') {
      return {
        results: [
          {
            place_name: '고촌센트럴자이',
            address_name: '경기 김포시 고촌읍 신곡리 1068',
            road_address_name: '경기 김포시 고촌읍 수기로 100',
            x: '126.768',
            y: '37.601',
          },
          {
            place_name: '고촌센트럴자이 모델하우스',
            address_name: '경기 김포시 고촌읍 신곡리 999',
            x: '126.770',
            y: '37.602',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    if (query === '서울특별시 강서구 강서 아파트') {
      return {
        results: [
          {
            place_name: '강서 아파트',
            address_name: '부산 강서구 명지동 1234',
            x: '128.9',
            y: '35.1',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    if (query === '경기도 화성시 동탄2 센트럴파크') {
      return {
        results: [
          {
            place_name: '동탄2 센트럴파크',
            address_name: '경기 화성시 산척동 123',
            x: '127.1',
            y: '37.17',
          },
        ],
        pagination: { hasNextPage: true },
      };
    }
    return { results: [] };
  };
  details = (id) => {
    if (id === '1') {
      return HttpResponse.json(
        detailOf(id, '경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL', {
          region: 'GYEONGGI',
          title: '고촌센트럴자이 무순위 입주자모집공고',
          complexes: [{ id: '1', name: '고촌센트럴자이', address: null, housingModels: [] }],
        }),
      );
    }
    if (id === '2') {
      return HttpResponse.json(
        detailOf(id, '서울특별시 강서구 화곡동 일원', {
          region: 'SEOUL',
          title: '강서 아파트',
          complexes: [],
        }),
      );
    }
    return HttpResponse.json(
      detailOf(id, '경기도 화성시 동탄2신도시 A104BL', {
        region: 'GYEONGGI',
        title: '동탄2 센트럴파크',
        complexes: [{ id: '3', name: '동탄2 센트럴파크', address: null, housingModels: [] }],
      }),
    );
  };

  open(
    { ...announcement('1', '고촌센트럴자이'), region: 'GYEONGGI' },
    announcement('2', '강서 아파트'),
    { ...announcement('3', '동탄2 센트럴파크'), region: 'GYEONGGI' },
  );
  await status('표시 1건 · 위치를 못 찾은 2건');
  expect(shown()).toHaveLength(1);
  expect(shown()[0]!.options.position.latitude).toBe(37.601);
});

it('서로 다른 시군구의 다중 단지나 공고·단지 시군구 충돌은 주소·장소 검색 모두 단일 핀으로 대표하지 않는다', async () => {
  keywordResponder = () => ({
    results: [
      {
        place_name: '김포단지',
        address_name: '경기 김포시 고촌읍 신곡리 1068',
        x: '126.768',
        y: '37.601',
      },
    ],
    pagination: { hasNextPage: false },
  });
  details = (id) => {
    if (id === '1') {
      // 주소 검색 가능하지만 공고 주소(중구)와 단지 주소(강남구)의 시군구가 충돌
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 1', {
          region: 'SEOUL',
          title: '시군구 충돌 주소 공고',
          complexes: [
            {
              id: '11',
              name: '강남단지',
              address: '서울특별시 강남구 테헤란로 10',
              housingModels: [],
            },
          ],
        }),
      );
    }
    if (id === '2') {
      // 블록 주소이며 두 단지의 시군구(김포시 vs 파주시)가 다름
      return HttpResponse.json(
        detailOf(id, '경기도 김포시 고촌읍 신곡리 A3BL', {
          region: 'GYEONGGI',
          title: '다중 지역 블록 공고',
          complexes: [
            {
              id: '21',
              name: '김포단지',
              address: '경기도 김포시 고촌읍 신곡리 A3BL',
              housingModels: [],
            },
            { id: '22', name: '파주단지', address: '경기도 파주시 운정동 B1BL', housingModels: [] },
          ],
        }),
      );
    }
    // 정상: 같은 시군구(중구) 공고
    return HttpResponse.json(detailOf(id, '서울특별시 중구 시험로 3'));
  };

  open(
    announcement('1', '시군구 충돌 주소 공고'),
    { ...announcement('2', '다중 지역 블록 공고'), region: 'GYEONGGI' },
    announcement('3', '정상 단일 지역 공고'),
  );
  await status('표시 1건 · 위치를 못 찾은 2건');
  expect(shown()).toHaveLength(1);
  expect(addressQueries).toEqual(['서울특별시 중구 시험로 3']);
  expect(keywordQueries).toEqual([]);
});

it('커스텀 핀을 키보드로 선택하면 상세 링크로 초점이 옮겨지고, Escape로 닫으면 핀으로 돌아온다', async () => {
  const { router, user } = open(announcement('1', '키보드 공고'));
  await status('표시 1건');
  const pin = screen.getByRole('button', { name: '키보드 공고, 미확인' });
  const initialZIndex = shown()[0]!.zIndex;

  pin.focus();
  await user.keyboard('{Enter}');
  expect(pin).toHaveAttribute('aria-pressed', 'true');
  expect(pin).toHaveAttribute('data-selected', 'true');
  expect(shown()[0]!.zIndex).toBeGreaterThan(initialZIndex);

  const link = screen.getByRole('link', { name: '키보드 공고 상세 보기' });
  expect(link).toHaveFocus();

  await user.keyboard('{Escape}');
  expect(screen.queryByRole('link', { name: '키보드 공고 상세 보기' })).not.toBeInTheDocument();
  expect(pin).toHaveFocus();
  expect(pin).toHaveAttribute('aria-pressed', 'false');

  await user.keyboard('{Enter}');
  await user.keyboard('{Enter}');
  expect(router.state.location.pathname).toBe('/notice/1');
});

it('공고 대표 주소가 없거나 비구체 블록·동 주소인 다중 단지는 모든 단지가 동일 좌표로 검증될 때만 표시한다', async () => {
  keywordResponder = (query) => {
    if (query === '경기도 김포시 블록1단지') {
      return {
        results: [
          {
            place_name: '블록1단지',
            address_name: '경기 김포시 고촌읍 신곡리 1068',
            x: '126.768',
            y: '37.601',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    if (query === '경기도 김포시 블록2단지') {
      return {
        results: [
          {
            place_name: '블록2단지',
            address_name: '경기 김포시 고촌읍 신곡리 1099',
            x: '126.771',
            y: '37.604',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    return { results: [] };
  };
  details = (id) => {
    if (id === '1') {
      return HttpResponse.json(
        detailOf(id, undefined, {
          noticeAddress: null,
          complexes: [
            { id: '11', name: '1단지', address: '서울특별시 중구 시험로 1', housingModels: [] },
            { id: '12', name: '2단지', address: '서울특별시 중구 시험로 2', housingModels: [] },
          ],
        }),
      );
    }
    if (id === '2') {
      return HttpResponse.json(
        detailOf(id, '경기도 김포시 고촌읍 신곡리 A3BL', {
          region: 'GYEONGGI',
          complexes: [
            { id: '21', name: '블록1단지', address: null, housingModels: [] },
            { id: '22', name: '블록2단지', address: null, housingModels: [] },
          ],
        }),
      );
    }
    return HttpResponse.json(
      detailOf(id, undefined, {
        noticeAddress: null,
        complexes: [
          { id: '31', name: '같은좌표1', address: '서울특별시 중구 시험로 5', housingModels: [] },
          { id: '32', name: '같은좌표2', address: '서울특별시 중구 시험로 5', housingModels: [] },
        ],
      }),
    );
  };

  open(
    announcement('1', '서로다른 다중단지'),
    { ...announcement('2', '비구체주소 서로다른 다중단지'), region: 'GYEONGGI' },
    announcement('3', '동일좌표 다중단지'),
  );
  await status('표시 1건 · 위치를 못 찾은 2건');
  expect(shown()).toHaveLength(1);
  expect(shown()[0]!.options.position.latitude).toBe(37.005);
});

it('조회 진행 중 먼저 선택한 핀의 강조 상태를 오버레이 재생성 뒤에도 유지하고, 필터로 숨겼다 복귀하면 이전 상세 패널을 다시 열지 않는다', async () => {
  const gate = deferred();
  details = async (id) => {
    if (id === '2') await gate.promise;
    return found(id);
  };

  const { user } = open(announcement('1', '가람 공고'), announcement('2', '나루 공고'));
  await waitFor(() =>
    expect(screen.getByRole('button', { name: '가람 공고, 미확인' })).toBeInTheDocument(),
  );

  const pin1 = screen.getByRole('button', { name: '가람 공고, 미확인' });
  await user.click(pin1);
  expect(screen.getByRole('link', { name: '가람 공고 상세 보기' })).toBeVisible();

  const searchBox = screen.getByRole('searchbox', { name: '공고 검색' });
  searchBox.focus();
  gate.release();
  await status('표시 2건');

  const rebuiltPin1 = screen.getByRole('button', { name: '가람 공고, 미확인' });
  expect(rebuiltPin1).toHaveAttribute('aria-pressed', 'true');
  expect(rebuiltPin1).toHaveAttribute('data-selected', 'true');
  expect(screen.getByRole('link', { name: '가람 공고 상세 보기' })).toBeVisible();
  expect(searchBox).toHaveFocus();

  await user.type(searchBox, '없음');
  await status('표시할 공고가 없습니다');
  expect(screen.queryByRole('link', { name: '가람 공고 상세 보기' })).not.toBeInTheDocument();

  await user.clear(searchBox);
  await status('표시 2건');
  expect(screen.queryByRole('link', { name: '가람 공고 상세 보기' })).not.toBeInTheDocument();
});

it('현재 축척에서 픽셀이 겹치는 서로 다른 좌표 핀은 겹침 핀으로 묶고, 줌 변경으로 떨어지면 분리한다', async () => {
  let spread = false;
  projectionFn = ({ latitude }) =>
    spread
      ? { x: latitude > 37.0015 ? 300 : 100, y: 100 }
      : { x: latitude > 37.0015 ? 120 : 100, y: 105 };

  const { user } = open(announcement('1', '가까운 공고 1'), announcement('2', '가까운 공고 2'));
  await status('표시 2건');
  expect(shown()).toHaveLength(1);
  const clusteredPin = screen.getByRole('button', { name: /가까운 공고 1 외 1건, 2건/ });
  await user.click(clusteredPin);
  expect(screen.getByRole('link', { name: '가까운 공고 1 상세 보기' })).toBeVisible();
  expect(screen.getByRole('link', { name: '가까운 공고 2 상세 보기' })).toBeVisible();

  maps[0]!.setBounds.mockClear();
  spread = true;
  act(() => maps[0]!.emit('zoom_changed'));
  await waitFor(() => expect(shown()).toHaveLength(2));
  expect(maps[0]!.setBounds).not.toHaveBeenCalled();
});

it('공고 상세에서 공고 대표 주소가 비어 있어도 단지 주소로 위치를 찾아 지도를 표시한다', async () => {
  details = (id) =>
    HttpResponse.json(
      detailOf(id, undefined, {
        noticeAddress: null,
        complexes: [
          {
            id: '101',
            name: '문래단지',
            address: '서울특별시 중구 시험로 7',
            associationStatus: 'VERIFIED',
            housingModels: [],
          },
        ],
      }),
    );

  openScreen('/notice/1');
  await waitFor(() => expect(screen.getByText('카카오맵 · 단지 주소 기준 위치')).toBeVisible());
  expect(maps[0]!.setZoomable).toHaveBeenLastCalledWith(true);
  expect(sdkReceivesWheel(maps[0]!.element)).toBe(false);
  expect(maps[0]!.element.dataset.touch).toBe('locked');
  expect(screen.getByRole('link', { name: /카카오맵에서 주소 검색/ })).toHaveAttribute(
    'href',
    'https://map.kakao.com/link/search/%EC%84%9C%EC%9A%B8%ED%8A%B9%EB%B3%84%EC%8B%9C%20%EC%A4%91%EA%B5%AC%20%EC%8B%9C%ED%97%98%EB%A1%9C%207',
  );
});

it('공고 상세에서 대표 주소 없이 서로 다른 단지 주소가 여러 개면 단일 검색 링크 대신 안내 문구를 표시한다', async () => {
  details = (id) =>
    HttpResponse.json(
      detailOf(id, undefined, {
        noticeAddress: null,
        complexes: [
          {
            id: '101',
            name: '1단지',
            address: '서울특별시 중구 시험로 1',
            associationStatus: 'VERIFIED',
            housingModels: [],
          },
          {
            id: '102',
            name: '2단지',
            address: '서울특별시 중구 시험로 2',
            associationStatus: 'VERIFIED',
            housingModels: [],
          },
        ],
      }),
    );

  openScreen('/notice/1');
  await waitFor(() =>
    expect(screen.getByText('여러 단지 주소(하단 단지 목록 확인)')).toBeVisible(),
  );
  expect(screen.queryByRole('link', { name: /카카오맵에서 주소 검색/ })).not.toBeInTheDocument();
});

it('공고 대표 주소가 검색돼도 다중 단지에서 주소 없는 단지는 대표 주소를 상속하지 않고 독립 검증하며, 동일 구체 주소는 1회만 조회한다', async () => {
  keywordResponder = (query) => {
    if (query === '서울특별시 중구 독립검증B단지') {
      return {
        results: [
          {
            place_name: '독립검증B단지',
            road_address_name: '서울특별시 중구 시험로 6',
            address_name: '서울특별시 중구 을지로1가 6',
            x: '127',
            y: '37.006',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    return { results: [] };
  };
  details = (id) => {
    if (id === '1') {
      // 서로 다른 구체 주소의 2개 단지 -> 미표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 1', {
          complexes: [
            { id: '11', name: '1단지', address: '서울특별시 중구 시험로 1', housingModels: [] },
            { id: '12', name: '2단지', address: '서울특별시 중구 시험로 2', housingModels: [] },
          ],
        }),
      );
    }
    if (id === '2') {
      // B단지 address=null이고 keywordSearch도 미확인 -> 대표 주소 상속 금지, 미표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 5', {
          complexes: [
            { id: '21', name: 'A단지', address: '서울특별시 중구 시험로 5', housingModels: [] },
            { id: '22', name: '미확인B단지', address: null, housingModels: [] },
          ],
        }),
      );
    }
    if (id === '3') {
      // B단지 address=null이지만 keywordSearch가 독립적으로 같은 좌표로 검증 -> 수렴 표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 중구 시험로 6', {
          complexes: [
            { id: '31', name: 'A단지', address: '서울특별시 중구 시험로 6', housingModels: [] },
            { id: '32', name: '독립검증B단지', address: null, housingModels: [] },
          ],
        }),
      );
    }
    // 모든 단지가 대표 주소와 동일한 구체 주소 -> 수렴 표시 & searchAddress 1회만 호출
    return HttpResponse.json(
      detailOf(id, '서울특별시 중구 시험로 7', {
        complexes: [
          { id: '41', name: '동일1단지', address: '서울특별시 중구 시험로 7', housingModels: [] },
          { id: '42', name: '동일2단지', address: '서울특별시 중구 시험로 7', housingModels: [] },
        ],
      }),
    );
  };

  open(
    announcement('1', '서로다른 구체주소 다중단지'),
    announcement('2', '주소없는 미확인 B단지'),
    announcement('3', '장소검색 독립수렴 B단지'),
    announcement('4', '동일 구체주소 다중단지'),
  );
  await status('표시 2건 · 위치를 못 찾은 2건');
  expect(shown()).toHaveLength(2);
  expect(shown().map((overlay) => overlay.options.position.latitude)).toEqual([37.006, 37.007]);
  expect(addressQueries.filter((q) => q === '서울특별시 중구 시험로 7')).toHaveLength(1);
});

it('숫자로 끝나는 블록 주소는 addressSearch로 중단되지 않고 단일·다중 단지 모두 단지 주소와 장소 검색으로 정상 조회한다', async () => {
  keywordResponder = (query) => {
    if (
      query === '서울특별시 영등포구 문래블록1단지' ||
      query === '서울특별시 영등포구 문래블록2단지'
    ) {
      return {
        results: [
          {
            place_name: query.replace('서울특별시 영등포구 ', ''),
            address_name: '서울특별시 영등포구 문래동3가 27-1',
            x: '126.895',
            y: '37.517',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    return { results: [] };
  };
  details = (id) => {
    if (id === '1') {
      // 단일 단지: 공고 주소가 '블록 3'이지만 단지 주소로 정상 조회
      return HttpResponse.json(
        detailOf(id, '서울특별시 영등포구 문래동3가 블록 3', {
          complexes: [
            {
              id: '11',
              name: '문래단일단',
              address: '서울특별시 영등포구 문래로 10',
              housingModels: [],
            },
          ],
        }),
      );
    }
    // 다중 단지: 공고 주소가 '블록 3'이지만 두 단지가 장소 검색으로 동일 좌표에 수렴
    return HttpResponse.json(
      detailOf(id, '서울특별시 영등포구 문래동3가 블록 3', {
        complexes: [
          { id: '21', name: '문래블록1단지', address: null, housingModels: [] },
          { id: '22', name: '문래블록2단지', address: null, housingModels: [] },
        ],
      }),
    );
  };

  open(announcement('1', '블록 단일단지'), announcement('2', '블록 다중단지'));
  await status('표시 2건');
  expect(shown()).toHaveLength(2);
  expect(addressQueries).not.toContain('서울특별시 영등포구 문래동3가 블록 3');
  expect(addressQueries).toContain('서울특별시 영등포구 문래로 10');
  expect(keywordQueries).toContain('서울특별시 영등포구 문래블록1단지');
  expect(keywordQueries).toContain('서울특별시 영등포구 문래블록2단지');
});

it('후속 공고 조회로 오버레이가 재생성돼도 선택 전 키보드 포커스만 둔 핀의 포커스를 유지하고 상세 패널은 열지 않는다', async () => {
  const gate = deferred();
  details = async (id) => {
    if (id === '2') await gate.promise;
    return found(id);
  };

  open(announcement('1', '가람 공고'), announcement('2', '나루 공고'));
  await waitFor(() =>
    expect(screen.getByRole('button', { name: '가람 공고, 미확인' })).toBeInTheDocument(),
  );

  const pin1 = screen.getByRole('button', { name: '가람 공고, 미확인' });
  pin1.focus();
  expect(pin1).toHaveFocus();
  expect(pin1).toHaveAttribute('aria-pressed', 'false');

  gate.release();
  await status('표시 2건');

  const rebuiltPin1 = screen.getByRole('button', { name: '가람 공고, 미확인' });
  expect(rebuiltPin1).toHaveFocus();
  expect(rebuiltPin1).toHaveAttribute('aria-pressed', 'false');
  expect(screen.queryByRole('link', { name: '가람 공고 상세 보기' })).not.toBeInTheDocument();
});

it('폭이 긴 가격 핀 2개는 가로 100px 간격에서 겹침 핀으로 묶이고, 220px 간격에서는 분리된다', async () => {
  let gap = 100;
  projectionFn = ({ latitude }) => ({
    x: latitude > 37.0015 ? 100 + gap : 100,
    y: 100,
  });
  const pricedComplex = (id: string) => [
    {
      id,
      name: `단지${id}`,
      address: null,
      associationStatus: 'VERIFIED',
      housingModels: [
        {
          id: `${id}1`,
          name: '59A',
          exclusiveAreaM2: 59.92,
          topPriceWon: 520_000_000,
          specialHouseholdTotal: null,
          supplyQuantities: [],
        },
        {
          id: `${id}2`,
          name: '114A',
          exclusiveAreaM2: 114.8,
          topPriceWon: 980_000_000,
          specialHouseholdTotal: null,
          supplyQuantities: [],
        },
      ],
    },
  ];
  details = (id) =>
    HttpResponse.json(
      detailOf(id, `서울특별시 중구 시험로 ${id}`, { complexes: pricedComplex(id) }),
    );

  open(announcement('1', '긴핀 공고 1'), announcement('2', '긴핀 공고 2'));
  await status('표시 2건');
  expect(shown()).toHaveLength(1);
  expect(screen.getByRole('button', { name: /긴핀 공고 1 외 1건, 2건/ })).toBeInTheDocument();

  gap = 220;
  act(() => maps[0]!.emit('zoom_changed'));
  await waitFor(() => expect(shown()).toHaveLength(2));
});

it('마침표가 든 도로명 단건 공고는 해당 주소로 addressSearch를 호출해 핀을 표시한다', async () => {
  details = (id) => HttpResponse.json(detailOf(id, '서울특별시 강북구 4.19로 114'));

  open(announcement('1', '강북 4.19로 단건 공고'));
  await status('표시 1건');
  expect(addressQueries).toEqual(['서울특별시 강북구 4.19로 114']);
  expect(shown()).toHaveLength(1);
});

it('마침표가 든 도로명 대표 주소의 다중 단지는 두 단지가 대표 주소와 다른 좌표면 미표시하고, 대표 주소와 같으면 표시한다', async () => {
  details = (id) => {
    if (id === '1') {
      // 대표 주소(114 -> 37.114)와 두 단지(200 -> 37.200)가 서로 다른 좌표 -> 미표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 강북구 4.19로 114', {
          complexes: [
            { id: '11', name: '1단지', address: '서울특별시 강북구 4.19로 200', housingModels: [] },
            { id: '12', name: '2단지', address: '서울특별시 강북구 4.19로 200', housingModels: [] },
          ],
        }),
      );
    }
    // 대표 주소와 두 단지가 모두 114(37.114)로 일치 -> 표시
    return HttpResponse.json(
      detailOf(id, '서울특별시 강북구 4.19로 114', {
        complexes: [
          {
            id: '21',
            name: '일치1단지',
            address: '서울특별시 강북구 4.19로 114',
            housingModels: [],
          },
          {
            id: '22',
            name: '일치2단지',
            address: '서울특별시 강북구 4.19로 114',
            housingModels: [],
          },
        ],
      }),
    );
  };

  open(
    announcement('1', '4.19로 대표주소 불일치 다중단지'),
    announcement('2', '4.19로 대표주소 일치 다중단지'),
  );
  await status('표시 1건 · 위치를 못 찾은 1건');
  expect(shown()).toHaveLength(1);
  expect(shown()[0]!.options.position.latitude).toBe(37.114);
});

it('나열 주소 대표 공고는 단지별 검색으로 넘어가 모든 단지가 같은 좌표일 때만 핀을 표시하고 다르거나 미확인이면 표시하지 않는다', async () => {
  addressResponder = (query) => {
    if (query === '서울특별시 영등포구 문래로 10') {
      return [
        {
          road_address: {
            address_name: query,
            region_1depth_name: '서울',
            main_building_no: '10',
          },
          x: '126.895',
          y: '37.517',
        },
      ];
    }
    if (query === '서울특별시 영등포구 문래로 20') {
      return [
        {
          road_address: {
            address_name: query,
            region_1depth_name: '서울',
            main_building_no: '20',
          },
          x: '126.901',
          y: '37.521',
        },
      ];
    }
    return [];
  };
  keywordResponder = (query) => {
    if (query === '서울특별시 영등포구 문래2단지') {
      return {
        results: [
          {
            place_name: '문래2단지',
            road_address_name: '서울특별시 영등포구 문래로 10',
            address_name: '서울특별시 영등포구 문래동3가 27-1',
            x: '126.895',
            y: '37.517',
          },
        ],
        pagination: { hasNextPage: false },
      };
    }
    return { results: [] };
  };
  details = (id) => {
    if (id === '1') {
      // 공백 없는 가운뎃점 나열 주소: 1단지(주소)와 2단지(장소 검색)가 같은 좌표로 수렴 -> 표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 영등포구 문래로 1·문래로 2', {
          complexes: [
            {
              id: '11',
              name: '문래1단지',
              address: '서울특별시 영등포구 문래로 10',
              housingModels: [],
            },
            { id: '12', name: '문래2단지', address: null, housingModels: [] },
          ],
        }),
      );
    }
    if (id === '2') {
      // 공백 없는 마침표 나열 주소: 두 단지가 서로 다른 좌표 -> 미표시
      return HttpResponse.json(
        detailOf(id, '서울특별시 영등포구 문래로 1.문래로 2', {
          complexes: [
            {
              id: '21',
              name: '다른1단지',
              address: '서울특별시 영등포구 문래로 10',
              housingModels: [],
            },
            {
              id: '22',
              name: '다른2단지',
              address: '서울특별시 영등포구 문래로 20',
              housingModels: [],
            },
          ],
        }),
      );
    }
    // 공백이 있는 가운뎃점 나열 주소: 한 단지가 미확인 -> 미표시
    return HttpResponse.json(
      detailOf(id, '서울특별시 영등포구 문래로 1 · 문래로 2', {
        complexes: [
          {
            id: '31',
            name: '확인단지',
            address: '서울특별시 영등포구 문래로 10',
            housingModels: [],
          },
          { id: '32', name: '미확인단지', address: null, housingModels: [] },
        ],
      }),
    );
  };

  open(
    announcement('1', '나열 주소 동일좌표 공고'),
    announcement('2', '나열 주소 서로다른좌표 공고'),
    announcement('3', '나열 주소 미확인 공고'),
  );
  await status('표시 1건 · 위치를 못 찾은 2건');
  expect(shown()).toHaveLength(1);
  expect(shown()[0]!.options.position.latitude).toBe(37.517);
  expect(addressQueries).not.toContain('서울특별시 영등포구 문래로 1·문래로 2');
  expect(addressQueries).not.toContain('서울특별시 영등포구 문래로 1.문래로 2');
  expect(addressQueries).not.toContain('서울특별시 영등포구 문래로 1 · 문래로 2');
});

/* #419: 멀리서 보면 핀 대신 지역별 공고 수를 보여준다. */
const summary = {
  asOf: '2026-12-28',
  closingWithinDays: 3,
  regions: [
    { region: 'SEOUL', openCount: 2, upcomingCount: 4, closingSoonCount: 1, unknownCount: 0 },
    { region: 'GYEONGGI', openCount: 0, upcomingCount: 0, closingSoonCount: 0, unknownCount: 0 },
  ],
};
const seoul = '3일 내 마감 1건 서울 접수 중 2건 예정 4건, 이 지역 공고 보기';
const gyeonggi = '경기 접수 중 0건 예정 0건, 이 지역 공고 보기';
const bubble = (name: string) => screen.queryByRole('button', { name });
const serveSummary = () =>
  server.use(http.get('/api/v1/announcements/map/summary', () => HttpResponse.json(summary)));
const viewport = () => screen.getByRole('region', { name: '카카오맵 서울·경기' });
/** 사용자가 확대·축소 버튼을 누른 것처럼 축척만 바꿉니다. */
async function zoom(level: number) {
  act(() => {
    maps[0]!.level = level;
    maps[0]!.emit('zoom_changed');
  });
  await act(async () => {});
}

it('멀리서는 지역 말풍선을, 가까이에서는 핀을 보여주고 지도 범위를 유지한다', async () => {
  serveSummary();
  open(announcement('1'), announcement('2'));
  await status('표시 2건');
  expect(bubble(seoul)).not.toBeInTheDocument();

  await zoom(11);
  expect(await screen.findByRole('button', { name: seoul })).toHaveTextContent('접수 중 2건');
  expect(bubble(gyeonggi)).toHaveTextContent('접수 중 0건');
  expect(viewport()).toHaveAttribute('data-regions', 'true');
  await status('지역별 접수 중·예정 공고 수');

  await zoom(9);
  expect(bubble(seoul)).not.toBeInTheDocument();
  expect(viewport()).not.toHaveAttribute('data-regions');
  expect(maps[0]!.setBounds).toHaveBeenCalledOnce();
});

it('집계를 받지 못하면 0건으로 보이지 않고 핀을 유지한 채 다시 조회한다', async () => {
  let failed = true;
  server.use(
    http.get('/api/v1/announcements/map/summary', () =>
      failed
        ? HttpResponse.json({ code: 'INTERNAL_ERROR', message: '오류' }, { status: 500 })
        : HttpResponse.json(summary),
    ),
  );
  const { user } = open(announcement('1'));
  await status('표시 1건');
  await zoom(11);

  expect(await screen.findByText(/지역별 공고 수를 불러오지 못했습니다/)).toBeVisible();
  expect(bubble(seoul)).not.toBeInTheDocument();
  expect(screen.queryByText(/접수 중 0건/)).not.toBeInTheDocument();
  expect(viewport()).not.toHaveAttribute('data-regions');

  failed = false;
  await user.click(screen.getByRole('button', { name: '공고 수 다시 조회' }));
  expect(await screen.findByRole('button', { name: seoul })).toBeVisible();
});

it('말풍선을 누르면 그 지역으로 확대하고 목록의 지역 필터를 바꾼다', async () => {
  serveSummary();
  const regions: (string | null)[] = [];
  server.use(
    http.get('/api/v1/announcements', ({ request }) => {
      const region = new URL(request.url).searchParams.get('region');
      regions.push(region);
      const items = region === 'GYEONGGI' ? [announcement('7')] : [announcement('1')];
      const shownItems = items.map((item) => ({ ...item, region: region ?? 'SEOUL' }));
      return HttpResponse.json({ items: shownItems, page: 0, size: 20, totalElements: 1 });
    }),
  );
  const { user } = openScreen('/explore');
  await status('표시 1건');
  await zoom(11);
  const fitted = maps[0]!.setCenter.mock.calls.length;

  await user.click(await screen.findByRole('button', { name: gyeonggi }));
  await waitFor(() => expect(regions).toContain('GYEONGGI'));
  await waitFor(() => expect(requested).toContain('7'));
  await act(async () => {});

  expect(maps[0]!.setLevel).toHaveBeenLastCalledWith(9);
  // 새 지역의 핀에 맞춰 누른 범위를 덮어쓰지 않습니다.
  expect(maps[0]!.setCenter).toHaveBeenCalledTimes(fitted + 1);
  expect(bubble(gyeonggi)).not.toBeInTheDocument();
  expect(document.getElementById('region')).toHaveValue('경기');

  // 지역 필터만 걸린 상태로 다시 멀어지면 말풍선을 유지합니다.
  await zoom(11);
  expect(bubble(seoul)).toBeVisible();
});

it('지역 외 필터가 걸리면 핀을 유지하고, 풀면 지도 범위를 둔 채 말풍선으로 돌아온다', async () => {
  serveSummary();
  const { user } = open(announcement('1'), announcement('2'));
  await status('표시 2건');
  await zoom(11);
  expect(await screen.findByRole('button', { name: seoul })).toBeVisible();

  await user.type(screen.getByRole('searchbox', { name: '공고 검색' }), '1번');
  await status('표시 1건');
  expect(bubble(seoul)).not.toBeInTheDocument();
  expect(viewport()).not.toHaveAttribute('data-regions');

  await user.clear(screen.getByRole('searchbox', { name: '공고 검색' }));
  await status('지역별 접수 중·예정 공고 수');
  expect(bubble(seoul)).toBeVisible();
  expect(maps[0]!.level).toBe(11);
  expect(maps[0]!.setBounds).toHaveBeenCalledOnce();
  expect(maps[0]!.setCenter).not.toHaveBeenCalled();
});

it('맞춤 추천을 보는 중에는 멀리서도 말풍선 없이 핀을 유지한다', async () => {
  serveSummary();
  signInScreen();
  openScreen('/explore');
  await status('표시 1건');
  await zoom(11);

  expect(bubble(seoul)).not.toBeInTheDocument();
  expect(viewport()).not.toHaveAttribute('data-regions');
});
