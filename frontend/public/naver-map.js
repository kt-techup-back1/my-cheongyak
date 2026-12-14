const sdkEndpoint = 'https://oapi.map.naver.com/openapi/v3/maps.js';
const authFailure = 'naver-map-auth-failure';
let sdk;
let invalidCredentials = false;

export async function loadNaverMaps(clientId) {
  sdk ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    const url = new URL(sdkEndpoint);
    url.searchParams.set('ncpKeyId', clientId);
    url.searchParams.set('submodules', 'geocoder');
    const timeout = setTimeout(() => fail('네이버지도 응답이 지연되고 있습니다.'), 12000);
    function fail(message) {
      clearTimeout(timeout);
      script.remove();
      reject(new Error(message));
    }
    window.navermap_authFailure = () => {
      invalidCredentials = true;
      window.dispatchEvent(new Event(authFailure));
      fail('네이버지도 인증에 실패했습니다.');
    };
    script.onload = () => {
      const maps = window.naver?.maps;
      if (!maps?.Map) { fail('네이버지도 초기화에 실패했습니다.'); return; }
      function finish() {
        clearTimeout(timeout);
        resolve(maps);
      }
      if (maps.jsContentLoaded) finish();
      else maps.onJSContentLoaded = finish;
    };
    script.onerror = () => fail('네이버지도를 불러오지 못했습니다.');
    script.src = url;
    script.async = true;
    document.head.append(script);
  });
  const maps = await sdk;
  if (invalidCredentials) throw new Error('네이버지도 인증에 실패했습니다.');
  return maps;
}

export function mountNaverMap(viewport, clientId, signal, onLateFailure, { location } = {}) {
  return new Promise((resolve, reject) => {
    let map;
    let marker;
    let tileTimeout;
    let initializing = false;
    let ready = false;
    function cleanup() {
      observer.disconnect();
      clearTimeout(tileTimeout);
      window.removeEventListener(authFailure, onAuthFailure);
      signal.removeEventListener('abort', onAbort);
      try { marker?.setMap(null); map?.destroy(); }
      catch { viewport.replaceChildren(); }
    }
    function fail(error) {
      cleanup();
      if (ready) onLateFailure(error);
      else reject(error);
    }
    const onAbort = () => fail(signal.reason);
    const onAuthFailure = () => queueMicrotask(() => {
      if (!signal.aborted) fail(new Error('네이버지도 인증에 실패했습니다.'));
    });
    const observer = new ResizeObserver(async ([entry]) => {
      if (!entry.contentRect.width || !entry.contentRect.height) return;
      if (map) {
        map.autoResize();
        return;
      }
      if (initializing) return;
      initializing = true;
      try {
        const maps = await loadNaverMaps(clientId);
        if (signal.aborted) return;
        if (!viewport.clientWidth) {
          initializing = false;
          return;
        }
        const center = location ? new maps.LatLng(location.latitude, location.longitude) : new maps.LatLng(37.5665, 126.978);
        map = new maps.Map(viewport, {
          center,
          zoom: location ? 16 : 10,
          scrollWheel: false,
          zoomControl: true
        });
        if (location) marker = new maps.Marker({ map, position: center, title: '공고 주소 위치' });
        tileTimeout = setTimeout(() => fail(new Error('네이버지도 배경을 불러오지 못했습니다.')), 12000);
        maps.Event.once(map, 'tilesloaded', () => {
          clearTimeout(tileTimeout);
          ready = true;
          resolve();
        });
      } catch (error) {
        fail(error);
      }
    });
    if (signal.aborted) { reject(signal.reason); return; }
    signal.addEventListener('abort', onAbort, { once: true });
    window.addEventListener(authFailure, onAuthFailure);
    observer.observe(viewport);
  });
}
