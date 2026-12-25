import { loadNaverMaps, type Coordinates, type GeocodedAddress, type NaverMaps } from './naver-map';

export type NoticeRegionCode = 'SEOUL' | 'GYEONGGI';

const REGION_SIDO: Record<NoticeRegionCode, string> = {
  SEOUL: '서울특별시',
  GYEONGGI: '경기도',
};

const SIDO_PATTERN =
  /^(서울특별시|경기도|인천광역시|부산광역시|대구광역시|대전광역시|광주광역시|울산광역시|세종특별자치시|강원특별자치도|강원도|충청북도|충청남도|전북특별자치도|전라북도|전라남도|경상북도|경상남도|제주특별자치도)(?:\s|$)/;

function normalizeSidoPrefix(text: string): string {
  return text
    .replace(/^서울시(?:\s+|$)/, '서울특별시 ')
    .replace(/^서울(?:\s+|$)/, '서울특별시 ')
    .replace(/^경기(?:\s+|$)/, '경기도 ')
    .trim();
}

/**
 * 청약홈 원문 주소의 괄호 부기, 지역 약칭, 필지·일원·번지 접미사를 정리합니다.
 * 지번이나 건물번호가 없는 지구·블록 주소(예: A3BL)는 임의로 동·시군구 중심으로 축약하지 않습니다.
 */
export function normalizeNoticeAddress(address: string): string {
  let normalized = normalizeSidoPrefix(
    address
      .replace(/\([^)]*\)/g, ' ')
      .replace(/\[[^\]]*\]/g, ' ')
      .replace(/\s+/g, ' ')
      .trim(),
  ).replace(/(\d)\s*-\s*(\d)/g, '$1-$2');

  for (;;) {
    const next = normalized
      .replace(/[,.\s]+$/, '')
      .replace(/\s+(?:외|등)(?:\s+\d+\s*필지)?$/, '')
      .replace(/\s+(?:일원|일대|일부|지상|지하)$/, '')
      .replace(/(\d)\s*번지$/, '$1')
      .trim();
    if (next === normalized) break;
    normalized = next;
  }
  return normalized;
}

function extractEntrySido(entry: GeocodedAddress): string | undefined {
  const fromElements = entry.addressElements?.find(({ types }) => types.includes('SIDO'))?.longName;
  if (fromElements) return normalizeSidoPrefix(fromElements);
  const source = normalizeNoticeAddress(entry.roadAddress || entry.jibunAddress || '');
  return SIDO_PATTERN.exec(source)?.[1];
}

function toCoordinates(entry: GeocodedAddress): Coordinates | null {
  const latitude = Number(entry.y);
  const longitude = Number(entry.x);
  if (latitude > 0 && latitude <= 90 && longitude > 0 && longitude <= 180) {
    return { latitude, longitude };
  }
  return null;
}

/** 주소가 정확히 일치하고 좌표가 하나뿐일 때만 위치로 인정합니다. */
export function matchNoticeLocation(
  query: string,
  addresses: GeocodedAddress[],
  expectedSido?: string,
): Coordinates | null {
  const points = new Map<string, Coordinates>();
  for (const entry of addresses) {
    if (expectedSido) {
      const entrySido = extractEntrySido(entry);
      if (entrySido && entrySido !== expectedSido) continue;
    }
    const road = normalizeNoticeAddress(entry.roadAddress ?? '');
    const jibun = normalizeNoticeAddress(entry.jibunAddress ?? '');
    const suffix = road.startsWith(`${query} `) ? road.slice(query.length + 1) : '';
    if (jibun !== query && road !== query && !/^[가-힣A-Z0-9]/i.test(suffix)) continue;
    const coords = toCoordinates(entry);
    if (coords) points.set(`${coords.latitude},${coords.longitude}`, coords);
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
  region?: NoticeRegionCode,
): Promise<Coordinates | null> {
  return resolveNoticeAddresses([address], clientId, signal, region);
}

/**
 * 공고·단지 원문 주소를 정규화해 중복 없이 차례로 조회합니다.
 * 네이버 Service.geocode는 주소 문자열 전용이므로 지번·건물번호가 없는 블록/장소명은 요청하지 않습니다.
 */
export async function resolveNoticeAddresses(
  addresses: readonly (string | null | undefined)[],
  clientId: string,
  signal: AbortSignal,
  region?: NoticeRegionCode,
): Promise<Coordinates | null> {
  signal.throwIfAborted();
  const candidates = new Set<string>();
  for (const raw of addresses) {
    if (!raw?.trim()) continue;
    const normalized = normalizeNoticeAddress(raw);
    if (/\d$/.test(normalized)) candidates.add(normalized);
  }
  if (!candidates.size) return null;

  const maps = await loadNaverMaps(clientId);
  signal.throwIfAborted();
  const expectedSido = region ? REGION_SIDO[region] : undefined;

  for (const query of candidates) {
    const matched = matchNoticeLocation(query, await geocode(maps, query, signal), expectedSido);
    if (matched) return matched;
  }
  return null;
}
