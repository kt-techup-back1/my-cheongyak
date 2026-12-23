import { loadNaverMaps, type Coordinates, type GeocodedAddress, type NaverMaps } from './naver-map';

export function normalizeNoticeAddress(address: string): string {
  return address
    .trim()
    .replace(/\s+/g, ' ')
    .replace(/\s+(일원|일대)$/, '')
    .replace(/(\d)\s*번지$/, '$1')
    .replace(/^서울 /, '서울특별시 ')
    .replace(/^경기 /, '경기도 ');
}

/** 주소가 정확히 일치하고 좌표가 하나뿐일 때만 위치로 인정합니다. */
export function matchNoticeLocation(
  query: string,
  addresses: GeocodedAddress[],
): Coordinates | null {
  const points = new Map<string, Coordinates>();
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
  const [only] = points.values();
  return points.size === 1 && only ? only : null;
}

function geocode(maps: NaverMaps, query: string, signal: AbortSignal) {
  const service = maps.Service;
  if (!service) throw new Error('네이버지도 주소 검색을 사용할 수 없습니다.');
  return new Promise<GeocodedAddress[]>((resolve, reject) => {
    const onAbort = () => finish(() => reject(signal.reason));
    const timeout = setTimeout(
      () => finish(() => reject(new Error('네이버지도 주소 검색이 지연되고 있습니다.'))),
      8000,
    );
    function finish(settle: () => void) {
      clearTimeout(timeout);
      signal.removeEventListener('abort', onAbort);
      settle();
    }
    signal.addEventListener('abort', onAbort, { once: true });
    try {
      service.geocode({ query }, (status, result) =>
        finish(() => {
          if (status === service.Status.OK) resolve(result?.v2?.addresses ?? []);
          else reject(new Error('네이버지도에서 주소를 조회하지 못했습니다.'));
        }),
      );
    } catch (error) {
      finish(() => reject(error));
    }
  });
}

/** 백엔드가 단지 좌표를 제공하면 이 조회를 그 값으로 바꿉니다. */
export async function resolveNoticeLocation(
  address: string,
  clientId: string,
  signal: AbortSignal,
): Promise<Coordinates | null> {
  signal.throwIfAborted();
  const maps = await loadNaverMaps(clientId);
  signal.throwIfAborted();
  const query = normalizeNoticeAddress(address);
  if (!/\d$/.test(query)) return null;
  return matchNoticeLocation(query, await geocode(maps, query, signal));
}
