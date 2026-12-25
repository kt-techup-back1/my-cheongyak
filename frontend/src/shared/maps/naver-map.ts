const SDK_ENDPOINT = 'https://oapi.map.naver.com/openapi/v3/maps.js';
const AUTH_FAILURE = 'naver-map-auth-failure';
const AUTH_FAILURE_MESSAGE = '네이버지도 인증에 실패했습니다.';
const TIMEOUT_MS = 12_000;

export interface Coordinates {
  latitude: number;
  longitude: number;
}

export interface GeocodedAddressElement {
  types: string[];
  longName: string;
  shortName?: string;
}

export interface GeocodedAddress {
  roadAddress?: string;
  jibunAddress?: string;
  addressElements?: GeocodedAddressElement[];
  x: string;
  y: string;
}

export interface NaverMarker {
  setMap(map: null): void;
  setZIndex?(zIndex: number): void;
}

export interface NaverMap {
  autoResize(): void;
  setCenter(center: object): void;
  setZoom(zoom: number): void;
  fitBounds(
    positions: object[],
    margin: { top: number; right: number; bottom: number; left: number; maxZoom: number },
  ): void;
  destroy(): void;
}

/** 화면에서 쓰는 SDK 기능만 적은 타입입니다. */
export interface NaverMaps {
  Map: new (element: HTMLElement, options: object) => NaverMap;
  LatLng: new (latitude: number, longitude: number) => object;
  Marker: new (options: object) => NaverMarker;
  Event: {
    once(target: object, event: string, listener: () => void): void;
    addListener(target: object, event: string, listener: () => void): object;
    removeListener(listener: object): void;
  };
  Service?: {
    Status: { OK: unknown };
    geocode(
      options: { query: string },
      callback: (status: unknown, result?: { v2?: { addresses?: GeocodedAddress[] } }) => void,
    ): void;
  };
  jsContentLoaded?: boolean;
  onJSContentLoaded?: () => void;
}

declare global {
  interface Window {
    naver?: { maps?: NaverMaps };
    navermap_authFailure?: () => void;
  }
}

let sdk: Promise<NaverMaps> | undefined;
let invalidCredentials = false;

/** 불러오기에 실패하면 다음 호출에서 새로 시도합니다. 거절된 키는 다시 요청해도 같으므로 바로 알립니다. */
export async function loadNaverMaps(clientId: string): Promise<NaverMaps> {
  if (invalidCredentials) throw new Error(AUTH_FAILURE_MESSAGE);
  sdk ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    const url = new URL(SDK_ENDPOINT);
    url.searchParams.set('ncpKeyId', clientId);
    url.searchParams.set('submodules', 'geocoder');
    const timeout = setTimeout(() => fail('네이버지도 응답이 지연되고 있습니다.'), TIMEOUT_MS);
    function fail(message: string) {
      clearTimeout(timeout);
      script.onload = null;
      script.remove();
      sdk = undefined;
      reject(new Error(message));
    }
    window.navermap_authFailure = () => {
      invalidCredentials = true;
      window.dispatchEvent(new Event(AUTH_FAILURE));
      fail(AUTH_FAILURE_MESSAGE);
    };
    script.onload = () => {
      const maps = window.naver?.maps;
      if (!maps?.Map) {
        fail('네이버지도 초기화에 실패했습니다.');
        return;
      }
      const finish = () => {
        clearTimeout(timeout);
        resolve(maps);
      };
      if (maps.jsContentLoaded) finish();
      else maps.onJSContentLoaded = finish;
    };
    script.onerror = () => fail('네이버지도를 불러오지 못했습니다.');
    script.src = url.href;
    script.async = true;
    document.head.append(script);
  });
  const maps = await sdk;
  if (invalidCredentials) throw new Error(AUTH_FAILURE_MESSAGE);
  return maps;
}

interface MountOptions {
  clientId: string;
  signal: AbortSignal;
  location?: Coordinates;
  /** 지도가 뜬 뒤 인증이 거절되는 경우를 알립니다. */
  onLateFailure: (error: unknown) => void;
}

export interface MountedMap {
  maps: NaverMaps;
  map: NaverMap;
}

/** 지도 배경이 실제로 그려질 때까지 기다립니다. 숨은 영역에서는 크기가 생길 때 시작합니다. */
export function mountNaverMap(
  viewport: HTMLElement,
  { clientId, signal, location, onLateFailure }: MountOptions,
): Promise<MountedMap> {
  return new Promise((resolve, reject) => {
    let map: NaverMap | undefined;
    let marker: { setMap(map: null): void } | undefined;
    let tileTimeout: ReturnType<typeof setTimeout> | undefined;
    let initializing = false;
    let ready = false;

    const onAbort = () => fail(signal.reason);
    const onAuthFailure = () =>
      queueMicrotask(() => {
        if (!signal.aborted) fail(new Error(AUTH_FAILURE_MESSAGE));
      });

    function fail(error: unknown) {
      observer.disconnect();
      clearTimeout(tileTimeout);
      window.removeEventListener(AUTH_FAILURE, onAuthFailure);
      signal.removeEventListener('abort', onAbort);
      try {
        marker?.setMap(null);
        map?.destroy();
      } catch {
        viewport.replaceChildren();
      }
      if (ready) onLateFailure(error);
      else reject(error);
    }

    async function initialize() {
      const maps = await loadNaverMaps(clientId);
      if (signal.aborted) return;
      if (!viewport.clientWidth) {
        initializing = false;
        return;
      }
      const center = new maps.LatLng(location?.latitude ?? 37.5665, location?.longitude ?? 126.978);
      map = new maps.Map(viewport, {
        center,
        zoom: location ? 16 : 10,
        scrollWheel: false,
        zoomControl: true,
      });
      if (location) marker = new maps.Marker({ map, position: center, title: '공고 주소 위치' });
      tileTimeout = setTimeout(
        () => fail(new Error('네이버지도 배경을 불러오지 못했습니다.')),
        TIMEOUT_MS,
      );
      const mounted = { maps, map };
      maps.Event.once(map, 'tilesloaded', () => {
        clearTimeout(tileTimeout);
        ready = true;
        resolve(mounted);
      });
    }

    const observer = new ResizeObserver(([entry]) => {
      if (!entry?.contentRect.width || !entry.contentRect.height) return;
      if (map) {
        map.autoResize();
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
    window.addEventListener(AUTH_FAILURE, onAuthFailure);
    observer.observe(viewport);
  });
}
