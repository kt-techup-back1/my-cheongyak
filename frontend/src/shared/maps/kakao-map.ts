import { holdWheelWhileScrolling } from './scroll-guard';

const SDK_ENDPOINT = 'https://dapi.kakao.com/v2/maps/sdk.js';
const TIMEOUT_MS = 12_000;
const SINGLE_LEVEL = 3;
const DEFAULT_LEVEL = 8;

export interface Coordinates {
  latitude: number;
  longitude: number;
}

export interface KakaoAddressResult {
  address_name?: string;
  x: string;
  y: string;
  address?: {
    address_name?: string;
    region_1depth_name?: string;
    region_2depth_name?: string;
    region_3depth_name?: string;
    main_address_no?: string;
    sub_address_no?: string;
  } | null;
  road_address?: {
    address_name?: string;
    region_1depth_name?: string;
    region_2depth_name?: string;
    road_name?: string;
    main_building_no?: string;
    sub_building_no?: string;
    building_name?: string;
  } | null;
}

export interface KakaoPlaceResult {
  place_name?: string;
  category_group_code?: string;
  category_name?: string;
  address_name?: string;
  road_address_name?: string;
  x: string;
  y: string;
}

export interface KakaoPlacePagination {
  totalCount?: number;
  hasNextPage?: boolean;
  current?: number;
  last?: number;
}

export interface KakaoPoint {
  x: number;
  y: number;
}

export interface KakaoProjection {
  containerPointFromCoords?(latlng: object): KakaoPoint;
  pointFromCoords?(latlng: object): KakaoPoint;
}

export interface KakaoMap {
  relayout(): void;
  setCenter(center: object): void;
  setLevel(level: number): void;
  getLevel?(): number;
  getCenter?(): { getLat(): number; getLng(): number };
  setBounds(
    bounds: object,
    paddingTop?: number,
    paddingRight?: number,
    paddingBottom?: number,
    paddingLeft?: number,
  ): void;
  setZoomable?(zoomable: boolean): void;
  addControl?(control: object, position: unknown): void;
  getProjection?(): KakaoProjection;
}

export interface KakaoOverlay {
  setMap(map: KakaoMap | null): void;
  setZIndex?(zIndex: number): void;
}

export interface KakaoLatLngBounds {
  extend(latlng: object): void;
}

/** 화면에서 쓰는 카카오맵 웹 SDK 기능만 적은 타입입니다. */
export interface KakaoMaps {
  load(callback: () => void): void;
  Map: new (element: HTMLElement, options: object) => KakaoMap;
  LatLng: new (latitude: number, longitude: number) => object;
  LatLngBounds: new () => KakaoLatLngBounds;
  Marker: new (options: object) => KakaoOverlay;
  CustomOverlay: new (options: object) => KakaoOverlay;
  ZoomControl?: new () => object;
  ControlPosition?: { TOPRIGHT: unknown };
  event: {
    addListener(target: object, type: string, handler: () => void): void;
    removeListener(target: object, type: string, handler: () => void): void;
  };
  services?: {
    Status: { OK: unknown; ZERO_RESULT: unknown; ERROR: unknown };
    AnalyzeType?: { EXACT: unknown; SIMILAR?: unknown };
    Geocoder: new () => {
      addressSearch(
        address: string,
        callback: (
          result: KakaoAddressResult[],
          status: unknown,
          pagination?: KakaoPlacePagination,
        ) => void,
        options?: { analyze_type?: unknown },
      ): void;
    };
    Places: new () => {
      keywordSearch(
        keyword: string,
        callback: (
          result: KakaoPlaceResult[],
          status: unknown,
          pagination?: KakaoPlacePagination,
        ) => void,
      ): void;
    };
  };
}

declare global {
  interface Window {
    kakao?: { maps?: KakaoMaps };
  }
}

let sdk: Promise<KakaoMaps> | undefined;

/**
 * 카카오맵 웹 SDK를 autoload=false, libraries=services로 불러옵니다.
 * 불러오기에 실패하거나 시간이 초과되면 상태를 비워 다음 시도에서 다시 요청할 수 있습니다.
 */
export async function loadKakaoMaps(appKey: string): Promise<KakaoMaps> {
  sdk ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    const url = new URL(SDK_ENDPOINT);
    url.searchParams.set('appkey', appKey);
    url.searchParams.set('libraries', 'services');
    url.searchParams.set('autoload', 'false');
    const timeout = setTimeout(() => fail('카카오맵 응답이 지연되고 있습니다.'), TIMEOUT_MS);
    function fail(message: string) {
      clearTimeout(timeout);
      script.onload = null;
      script.onerror = null;
      script.remove();
      sdk = undefined;
      reject(new Error(message));
    }
    script.onload = () => {
      const maps = window.kakao?.maps;
      if (!maps?.load) {
        fail('카카오맵 초기화에 실패했습니다.');
        return;
      }
      try {
        maps.load(() => {
          clearTimeout(timeout);
          const loaded = window.kakao?.maps;
          if (!loaded?.Map) {
            fail('카카오맵 초기화에 실패했습니다.');
            return;
          }
          resolve(loaded);
        });
      } catch {
        fail('카카오맵 초기화에 실패했습니다.');
      }
    };
    script.onerror = () => fail('카카오맵을 불러오지 못했습니다.');
    script.src = url.href;
    script.async = true;
    document.head.append(script);
  });
  return sdk;
}

interface MountOptions {
  appKey: string;
  signal: AbortSignal;
  location?: Coordinates;
  /** 지도가 뜬 뒤 지연 실패가 생기면 알립니다. */
  onLateFailure: (error: unknown) => void;
}

export interface MountedMap {
  maps: KakaoMaps;
  map: KakaoMap;
}

/** 지도 배경이 실제로 그려질 때까지 기다립니다. 숨은 영역에서는 크기가 생길 때 시작합니다. */
export function mountKakaoMap(
  viewport: HTMLElement,
  { appKey, signal, location, onLateFailure }: MountOptions,
): Promise<MountedMap> {
  return new Promise((resolve, reject) => {
    let map: KakaoMap | undefined;
    let mapsRef: KakaoMaps | undefined;
    let marker: KakaoOverlay | undefined;
    let tilesListener: (() => void) | undefined;
    let tileTimeout: ReturnType<typeof setTimeout> | undefined;
    let initializing = false;
    let ready = false;
    const listeners = new AbortController();

    const onAbort = () => fail(signal.reason);

    function fail(error: unknown) {
      observer.disconnect();
      listeners.abort();
      clearTimeout(tileTimeout);
      signal.removeEventListener('abort', onAbort);
      try {
        if (mapsRef && map && tilesListener) {
          mapsRef.event.removeListener(map, 'tilesloaded', tilesListener);
        }
        marker?.setMap(null);
      } finally {
        viewport.replaceChildren();
      }
      if (ready) onLateFailure(error);
      else reject(error);
    }

    async function initialize() {
      const maps = await loadKakaoMaps(appKey);
      if (signal.aborted) return;
      if (!viewport.clientWidth) {
        initializing = false;
        return;
      }
      mapsRef = maps;
      const center = new maps.LatLng(location?.latitude ?? 37.5665, location?.longitude ?? 126.978);
      map = new maps.Map(viewport, {
        center,
        level: location ? SINGLE_LEVEL : DEFAULT_LEVEL,
      });
      // 탐색·상세 지도 모두 마우스 휠과 두 손가락으로 확대·축소합니다.
      map.setZoomable?.(true);
      holdWheelWhileScrolling(viewport, listeners.signal);
      if (maps.ZoomControl && maps.ControlPosition) {
        map.addControl?.(new maps.ZoomControl(), maps.ControlPosition.TOPRIGHT);
      }
      if (location) {
        marker = new maps.Marker({ map, position: center });
      }
      tileTimeout = setTimeout(
        () => fail(new Error('카카오맵 배경을 불러오지 못했습니다.')),
        TIMEOUT_MS,
      );
      const mounted = { maps, map };
      tilesListener = () => {
        clearTimeout(tileTimeout);
        if (tilesListener && map) {
          maps.event.removeListener(map, 'tilesloaded', tilesListener);
          tilesListener = undefined;
        }
        ready = true;
        resolve(mounted);
      };
      maps.event.addListener(map, 'tilesloaded', tilesListener);
    }

    const observer = new ResizeObserver(([entry]) => {
      if (!entry?.contentRect.width || !entry.contentRect.height) return;
      if (map) {
        map.relayout();
        return;
      }
      if (initializing) return;
      initializing = true;
      initialize().catch(fail);
    });

    if (signal.aborted) {
      reject(signal.reason);
      return;
    }
    signal.addEventListener('abort', onAbort, { once: true });
    observer.observe(viewport);
  });
}
