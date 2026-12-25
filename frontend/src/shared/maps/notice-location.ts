import { loadNaverMaps, type Coordinates, type GeocodedAddress, type NaverMaps } from './naver-map';

export type NoticeRegionCode = 'SEOUL' | 'GYEONGGI';

export interface AdminArea {
  sido: string;
  sigungu: string;
}

export interface NoticeLocationFallbackInput {
  region?: NoticeRegionCode;
  addresses: readonly (string | null | undefined)[];
  complexNames?: readonly (string | null | undefined)[];
  title?: string | null;
}

export interface FallbackQuery {
  query: string;
  candidateName: string;
}

const REGION_SIDO: Record<NoticeRegionCode, string> = {
  SEOUL: '서울특별시',
  GYEONGGI: '경기도',
};

const SIDO_PATTERN =
  /^(서울특별시|경기도|인천광역시|부산광역시|대구광역시|대전광역시|광주광역시|울산광역시|세종특별자치시|강원특별자치도|강원도|충청북도|충청남도|전북특별자치도|전라북도|전라남도|경상북도|경상남도|제주특별자치도)(?:\s|$)/;

const ADMIN_CENTER_PATTERN = /(시청|구청|군청|주민센터|행정복지센터|읍사무소|면사무소|동사무소)/;

const NOTICE_BOILERPLATE_PATTERN =
  /(?:입주자\s*모집\s*공고|모집공고|계약취소주택|계약취소|무순위|잔여세대|임의공급|추가모집|재공급|사후|공고)/g;

function normalizeSidoPrefix(text: string): string {
  return text
    .replace(/^서울시(?:\s+|$)/, '서울특별시 ')
    .replace(/^서울(?:\s+|$)/, '서울특별시 ')
    .replace(/^경기(?:\s+|$)/, '경기도 ')
    .trim();
}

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
      .replace(/\s+(?:외|등)\s*\d+\s*필지$/, '')
      .replace(/\s+(?:일원|일대|일부|지상|지하)$/, '')
      .replace(/(\d)\s*번지$/, '$1')
      .trim();
    if (next === normalized) break;
    normalized = next;
  }
  return normalized;
}

/** 주소 문자열에서 시·도와 시·군·구를 추출합니다. 공고 지역과 시·도가 충돌하면 빈 객체를 돌려줍니다. */
export function extractAdminArea(
  address: string | null | undefined,
  region?: NoticeRegionCode,
): Partial<AdminArea> {
  const expectedSido = region ? REGION_SIDO[region] : undefined;
  const normalized = address ? normalizeNoticeAddress(address) : '';
  const sidoMatch = SIDO_PATTERN.exec(normalized);
  const parsedSido = sidoMatch?.[1];

  if (expectedSido && parsedSido && parsedSido !== expectedSido) {
    return {};
  }

  const sido = parsedSido ?? expectedSido;
  const rest = parsedSido ? normalized.slice(parsedSido.length).trim() : normalized;
  if (!rest) return sido ? { sido } : {};

  let sigungu: string | undefined;
  if (sido === '서울특별시') {
    sigungu = /^([가-힣]+구)(?:\s|$)/.exec(rest)?.[1];
  } else if (sido === '경기도' || sido?.endsWith('도')) {
    sigungu = /^([가-힣]+시\s+[가-힣]+구|[가-힣]+[시군])(?:\s|$)/.exec(rest)?.[1];
  } else {
    sigungu = /^([가-힣]+시\s+[가-힣]+구|[가-힣]+[시군구])(?:\s|$)/.exec(rest)?.[1];
  }

  return {
    ...(sido ? { sido } : {}),
    ...(sigungu ? { sigungu } : {}),
  };
}

function extractEntryAdminArea(entry: GeocodedAddress): Partial<AdminArea> {
  if (entry.addressElements?.length) {
    const sidoRaw = entry.addressElements.find(({ types }) => types.includes('SIDO'))?.longName;
    const sigunguRaw = entry.addressElements.find(({ types }) =>
      types.includes('SIGUGUN'),
    )?.longName;
    const sido = sidoRaw ? normalizeSidoPrefix(sidoRaw) : undefined;
    const sigungu = sigunguRaw?.trim().replace(/\s+/g, ' ') || undefined;
    if (sido || sigungu) return { ...(sido ? { sido } : {}), ...(sigungu ? { sigungu } : {}) };
  }
  const source = entry.roadAddress?.trim() || entry.jibunAddress?.trim();
  return extractAdminArea(source);
}

function hasSpecificLocation(entry: GeocodedAddress): boolean {
  if (entry.addressElements?.length) {
    return entry.addressElements.some(
      ({ types, longName }) =>
        (types.includes('LAND_NUMBER') || types.includes('BUILDING_NUMBER')) && /\d/.test(longName),
    );
  }
  const road = normalizeNoticeAddress(entry.roadAddress ?? '');
  const jibun = normalizeNoticeAddress(entry.jibunAddress ?? '');
  const hasRoadNumber = /[가-힣0-9]+(?:로|길)\s+\d+(?:-\d+)?(?:\s|$)/.test(road);
  const hasJibunNumber = /[가-힣0-9]+(?:동|가|리)\s+(?:산\s*)?\d+(?:-\d+)?(?:\s|$)/.test(jibun);
  return hasRoadNumber || hasJibunNumber;
}

function isAdministrativeCenter(entry: GeocodedAddress, candidateName: string): boolean {
  const buildingName =
    entry.addressElements?.find(({ types }) => types.includes('BUILDING_NAME'))?.longName ?? '';
  const text = `${entry.roadAddress ?? ''} ${entry.jibunAddress ?? ''} ${buildingName}`;
  const match = ADMIN_CENTER_PATTERN.exec(text);
  if (!match) return false;
  return !candidateName.includes(match[1]!);
}

function toCoordinates(entry: GeocodedAddress): Coordinates | null {
  const latitude = Number(entry.y);
  const longitude = Number(entry.x);
  if (latitude > 0 && latitude <= 90 && longitude > 0 && longitude <= 180) {
    return { latitude, longitude };
  }
  return null;
}

function sameAdminName(left: string | undefined, right: string | undefined): boolean {
  if (!left || !right) return false;
  return left.replace(/\s+/g, '') === right.replace(/\s+/g, '');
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
      const admin = extractEntryAdminArea(entry);
      if (admin.sido && !sameAdminName(admin.sido, expectedSido)) continue;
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

/** 보조 검색 결과는 시·도·시군구 일치, 구체적 지번·건물번호, 행정기관 중심 제외, 단일 좌표만 채택합니다. */
export function matchFallbackLocation(
  expected: AdminArea,
  addresses: GeocodedAddress[],
  candidateName: string,
): Coordinates | null {
  const points = new Map<string, Coordinates>();
  for (const entry of addresses) {
    const admin = extractEntryAdminArea(entry);
    if (
      !sameAdminName(admin.sido, expected.sido) ||
      !sameAdminName(admin.sigungu, expected.sigungu)
    ) {
      continue;
    }
    if (!hasSpecificLocation(entry)) continue;
    if (isAdministrativeCenter(entry, candidateName)) continue;
    const coords = toCoordinates(entry);
    if (coords) points.set(`${coords.latitude},${coords.longitude}`, coords);
  }
  const [only] = points.values();
  return points.size === 1 && only ? only : null;
}

export function cleanFallbackName(raw: string): string {
  return raw
    .replace(/\([^)]*\)/g, ' ')
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(NOTICE_BOILERPLATE_PATTERN, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

/** 정규 주소 검색이 실패했을 때 쓸 `{ 시군구 } { 단지명/공고명 }` 보조 검색어 목록을 만듭니다. */
export function buildFallbackQueries(input: NoticeLocationFallbackInput): {
  admin: AdminArea | null;
  queries: FallbackQuery[];
} {
  let admin: AdminArea | null = null;
  for (const address of input.addresses) {
    const parsed = extractAdminArea(address, input.region);
    if (parsed.sido && parsed.sigungu) {
      admin = { sido: parsed.sido, sigungu: parsed.sigungu };
      break;
    }
  }
  if (!admin) return { admin: null, queries: [] };

  const names = new Set<string>();
  for (const raw of [...(input.complexNames ?? []), input.title]) {
    if (!raw) continue;
    const cleaned = cleanFallbackName(raw);
    if (cleaned.length >= 2) names.add(cleaned);
  }

  const queries: FallbackQuery[] = [];
  const seen = new Set<string>();
  for (const candidateName of names) {
    const query =
      candidateName.startsWith(admin.sigungu) || candidateName.startsWith(admin.sido)
        ? candidateName
        : `${admin.sigungu} ${candidateName}`;
    if (seen.has(query)) continue;
    seen.add(query);
    queries.push({ query, candidateName });
  }
  return { admin, queries };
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
  signal.throwIfAborted();
  const maps = await loadNaverMaps(clientId);
  signal.throwIfAborted();
  const query = normalizeNoticeAddress(address);
  if (!/\d$/.test(query)) return null;
  const expectedSido = region ? REGION_SIDO[region] : undefined;
  return matchNoticeLocation(query, await geocode(maps, query, signal), expectedSido);
}

/**
 * 공고·단지 원문 주소를 정규화해 먼저 찾고, 모두 실패하면 `{ 시군구 } { 단지명/공고명 }`으로
 * 보조 검색합니다. 보조 검색은 시·도·시군구 일치와 구체적 주소를 검증한 결과만 채택합니다.
 */
export async function resolveNoticeLocationWithFallback(
  input: NoticeLocationFallbackInput,
  clientId: string,
  signal: AbortSignal,
): Promise<Coordinates | null> {
  signal.throwIfAborted();
  const maps = await loadNaverMaps(clientId);
  signal.throwIfAborted();

  const expectedSido = input.region ? REGION_SIDO[input.region] : undefined;
  const normalizedAddresses = new Set<string>();
  for (const raw of input.addresses) {
    if (!raw?.trim()) continue;
    const normalized = normalizeNoticeAddress(raw);
    if (normalized) normalizedAddresses.add(normalized);
  }

  for (const query of normalizedAddresses) {
    if (!/\d$/.test(query)) continue;
    const matched = matchNoticeLocation(query, await geocode(maps, query, signal), expectedSido);
    if (matched) return matched;
  }

  const { admin, queries } = buildFallbackQueries(input);
  if (!admin) return null;

  for (const { query, candidateName } of queries) {
    const matched = matchFallbackLocation(admin, await geocode(maps, query, signal), candidateName);
    if (matched) return matched;
  }
  return null;
}
