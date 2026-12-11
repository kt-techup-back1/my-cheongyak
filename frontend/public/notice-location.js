import { loadNaverMaps } from './naver-map.js';

export function normalizeNoticeAddress(address) {
  return address.trim().replace(/\s+/g, ' ').replace(/\s+(일원|일대)$/, '').replace(/(\d)\s*번지$/, '$1')
    .replace(/^서울 /, '서울특별시 ').replace(/^경기 /, '경기도 ');
}

export function matchNoticeLocation(query, addresses) {
  const points = new Map();
  for (const entry of addresses) {
    const road = normalizeNoticeAddress(entry.roadAddress ?? '');
    const jibun = normalizeNoticeAddress(entry.jibunAddress ?? '');
    const suffix = road.startsWith(`${query} `) ? road.slice(query.length + 1) : '';
    if (jibun !== query && road !== query && !/^[가-힣A-Z]/i.test(suffix)) continue;
    const latitude = Number(entry.y);
    const longitude = Number(entry.x);
    if (latitude > 0 && latitude <= 90 && longitude > 0 && longitude <= 180) {
      points.set(`${latitude},${longitude}`, { latitude, longitude });
    }
  }
  return points.size === 1 ? points.values().next().value : null;
}

async function geocodeNotice(maps, address, signal) {
  const query = normalizeNoticeAddress(address);
  if (!/\d$/.test(query)) return Promise.resolve(null);
  if (!maps.Service?.geocode) return Promise.reject(new Error('네이버지도 주소 검색을 사용할 수 없습니다.'));
  return new Promise((resolve, reject) => {
    const timeout = setTimeout(() => finish(reject, new Error('네이버지도 주소 검색이 지연되고 있습니다.')), 8000);
    const onAbort = () => finish(reject, signal.reason);
    function finish(settle, value) {
      clearTimeout(timeout);
      signal.removeEventListener('abort', onAbort);
      settle(value);
    }
    signal.addEventListener('abort', onAbort, { once: true });
    try {
      maps.Service.geocode({ query }, (status, result) => {
        if (status !== maps.Service.Status.OK) {
          finish(reject, new Error('네이버지도에서 주소를 조회하지 못했습니다.'));
          return;
        }
        const addresses = result?.v2?.addresses;
        finish(resolve, Array.isArray(addresses) ? matchNoticeLocation(query, addresses) : null);
      });
    } catch (error) {
      finish(reject, error);
    }
  });
}

// Replace this lookup with the confirmed backend unit coordinates once available.
/** @returns {Promise<{latitude: number, longitude: number} | null>} */
export async function resolveNoticeLocation({ address, clientId, signal }) {
  signal.throwIfAborted();
  const maps = await loadNaverMaps(clientId);
  signal.throwIfAborted();
  return geocodeNotice(maps, address, signal);
}
