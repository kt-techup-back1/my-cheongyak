import {
  loadKakaoMaps,
  type Coordinates,
  type KakaoAddressResult,
  type KakaoMaps,
  type KakaoPlacePagination,
  type KakaoPlaceResult,
} from './kakao-map';

export type NoticeRegionCode = 'SEOUL' | 'GYEONGGI';

export interface AdminArea {
  sido: string;
  sigungu: string;
  /** 주소에 확인된 읍·면·동·리입니다. 존재하면 장소 검색 결과의 지번과 대조합니다. */
  locality?: string;
}

export interface NoticeComplexLocationInput {
  name?: string | null;
  address?: string | null;
}

export interface NoticeLocationInput {
  region?: NoticeRegionCode;
  noticeAddress?: string | null;
  complexes?: readonly NoticeComplexLocationInput[];
  title?: string | null;
}

export interface KeywordCandidate {
  query: string;
  candidateName: string;
  admin: AdminArea;
}

const SERVICE_TIMEOUT_MS = 8_000;
const MAX_KEYWORD_QUERIES = 2;

const REGION_SIDO: Record<NoticeRegionCode, string> = {
  SEOUL: '서울특별시',
  GYEONGGI: '경기도',
};

const SIDO_PATTERN =
  /^(서울특별시|경기도|인천광역시|부산광역시|대구광역시|대전광역시|광주광역시|울산광역시|세종특별자치시|강원특별자치도|강원도|충청북도|충청남도|전북특별자치도|전라북도|전라남도|경상북도|경상남도|제주특별자치도)(?:\s|$)/;

const EXCLUDED_PLACE_PATTERN =
  /(모델하우스|견본주택|분양사무소|분양홍보관|홍보관|주택전시관|전시관|공인중개사|부동산중개|부동산컨설팅|시청|구청|군청|주민센터|행정복지센터|읍사무소|면사무소|동사무소)/;

const NOTICE_BOILERPLATE_PATTERN =
  /(?:입주자\s*모집\s*공고|모집공고|계약취소주택|계약취소|무순위|잔여세대|임의공급|추가모집|재공급|사후|공고)/g;

function normalizeSidoPrefix(text: string): string {
  return text
    .replace(/^서울시(?:\s+|$)/, '서울특별시 ')
    .replace(/^서울(?:\s+|$)/, '서울특별시 ')
    .replace(/^경기(?:\s+|$)/, '경기도 ')
    .replace(/^인천(?:\s+|$)/, '인천광역시 ')
    .replace(/^부산(?:\s+|$)/, '부산광역시 ')
    .replace(/^대구(?:\s+|$)/, '대구광역시 ')
    .replace(/^대전(?:\s+|$)/, '대전광역시 ')
    .replace(/^광주(?:\s+|$)/, '광주광역시 ')
    .replace(/^울산(?:\s+|$)/, '울산광역시 ')
    .trim();
}

function sameText(left: string | undefined, right: string | undefined): boolean {
  if (!left || !right) return false;
  return left.replace(/\s+/g, '') === right.replace(/\s+/g, '');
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

/** 주소 문자열에서 시·도, 시·군·구, 선택적 읍·면·동·리를 추출합니다. 공고 지역과 충돌하면 빈 객체를 돌려줍니다. */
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

  let locality: string | undefined;
  if (sigungu) {
    const afterSigungu = rest.slice(sigungu.length).trim();
    const eupMyeonRi = /^([가-힣0-9]+[읍면])\s+([가-힣0-9]+리)(?:\s|$)/.exec(afterSigungu);
    if (eupMyeonRi) {
      locality = eupMyeonRi[2];
    } else {
      locality = /^([가-힣0-9]+(?:동\d*가?|가|읍|면|리))(?:\s|$)/.exec(afterSigungu)?.[1];
    }
  }

  return {
    ...(sido ? { sido } : {}),
    ...(sigungu ? { sigungu } : {}),
    ...(locality ? { locality } : {}),
  };
}

function toCoordinates(x: string, y: string): Coordinates | null {
  const latitude = Number(y);
  const longitude = Number(x);
  if (latitude > 0 && latitude <= 90 && longitude > 0 && longitude <= 180) {
    return { latitude, longitude };
  }
  return null;
}

function hasSpecificAddressNumber(roadAddress: string, jibunAddress: string): boolean {
  const road = normalizeNoticeAddress(roadAddress);
  const jibun = normalizeNoticeAddress(jibunAddress);
  const hasRoadNumber = /[가-힣0-9]+(?:로|길)\s+\d+(?:-\d+)?(?:\s|$)/.test(road);
  const hasJibunNumber = /[가-힣0-9]+(?:동|가|리)\s+(?:산\s*)?\d+(?:-\d+)?(?:\s|$)/.test(jibun);
  return hasRoadNumber || hasJibunNumber;
}

function extractAddressSido(entry: KakaoAddressResult): string | undefined {
  const raw =
    entry.road_address?.region_1depth_name ||
    entry.address?.region_1depth_name ||
    entry.road_address?.address_name ||
    entry.address?.address_name ||
    entry.address_name;
  if (!raw) return undefined;
  const normalized = normalizeSidoPrefix(raw);
  return SIDO_PATTERN.exec(normalized)?.[1] ?? normalized;
}

/** 카카오 Geocoder.addressSearch 결과에서 정확하고 구체적인 단일 좌표만 인정합니다. */
export function matchKakaoAddress(
  query: string,
  results: KakaoAddressResult[],
  expectedSido?: string,
): Coordinates | null {
  const points = new Map<string, Coordinates>();
  for (const entry of results) {
    if (expectedSido) {
      const sido = extractAddressSido(entry);
      if (sido && !sameText(sido, expectedSido)) continue;
    }
    const roadRaw = entry.road_address?.address_name ?? '';
    const jibunRaw = entry.address?.address_name ?? entry.address_name ?? '';
    const road = normalizeNoticeAddress(roadRaw);
    const jibun = normalizeNoticeAddress(jibunRaw);
    const suffix = road.startsWith(`${query} `) ? road.slice(query.length + 1) : '';
    const exactMatch = jibun === query || road === query || /^[가-힣A-Z0-9]/i.test(suffix);
    if (!exactMatch) continue;

    const hasStructuredNumber =
      /\d/.test(entry.road_address?.main_building_no ?? '') ||
      /\d/.test(entry.address?.main_address_no ?? '');
    if (
      (entry.road_address !== undefined || entry.address !== undefined) &&
      !hasStructuredNumber &&
      !hasSpecificAddressNumber(roadRaw, jibunRaw)
    ) {
      continue;
    }

    const coords = toCoordinates(entry.x, entry.y);
    if (coords) points.set(`${coords.latitude},${coords.longitude}`, coords);
  }
  const [only] = points.values();
  return points.size === 1 && only ? only : null;
}

export function cleanComplexName(raw: string): string {
  return raw
    .replace(/\([^)]*\)/g, ' ')
    .replace(/\[[^\]]*\]/g, ' ')
    .replace(NOTICE_BOILERPLATE_PATTERN, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function normalizeComplexComparisonName(name: string): string {
  return cleanComplexName(name)
    .replace(/\s+/g, '')
    .replace(/[^\p{L}\p{N}]/gu, '')
    .replace(/아파트$/, '')
    .toLowerCase();
}

/**
 * 공고 주소와 단지 주소들에 확인된 시·군·구가 2개 이상 서로 충돌하는지 검사합니다.
 * 서로 다른 시·군·구의 여러 단지나 공고·단지 시·군·구 충돌을 공고 단위 단일 핀으로 대표하지 않습니다.
 */
export function hasConflictingSigungu(input: NoticeLocationInput): boolean {
  const sigungus = new Set<string>();
  const addSigungu = (address: string | null | undefined) => {
    const sigungu = extractAdminArea(address, input.region).sigungu;
    if (sigungu) sigungus.add(sigungu.replace(/\s+/g, ''));
  };
  addSigungu(input.noticeAddress);
  for (const complex of input.complexes ?? []) {
    addSigungu(complex.address);
  }
  return sigungus.size > 1;
}

/**
 * 블록·동 주소만 있는 공고에 대해 `{ 시도 시군구 단지명 }` 키워드 검색 후보를 만듭니다.
 * 다중 단지 또는 공고·단지 간 시군구가 충돌하면 단일 공고 핀 후보를 만들지 않습니다.
 */
export function buildKeywordCandidates(input: NoticeLocationInput): KeywordCandidate[] {
  if (hasConflictingSigungu(input)) return [];

  const noticeAdmin = extractAdminArea(input.noticeAddress, input.region);
  const complexes = input.complexes ?? [];
  const complexAdmins = complexes.map((complex) => ({
    name: complex.name,
    ownAdmin: complex.address ? extractAdminArea(complex.address, input.region) : undefined,
  }));

  const candidates: KeywordCandidate[] = [];
  const seen = new Set<string>();

  const pushCandidate = (rawName: string | null | undefined, parsed: Partial<AdminArea>) => {
    if (candidates.length >= MAX_KEYWORD_QUERIES) return;
    if (!rawName || !parsed.sido || !parsed.sigungu) return;
    const candidateName = cleanComplexName(rawName);
    if (candidateName.length < 2) return;
    const admin: AdminArea = {
      sido: parsed.sido,
      sigungu: parsed.sigungu,
      ...(parsed.locality ? { locality: parsed.locality } : {}),
    };
    const query = candidateName.startsWith(admin.sido)
      ? candidateName
      : candidateName.startsWith(admin.sigungu)
        ? `${admin.sido} ${candidateName}`
        : `${admin.sido} ${admin.sigungu} ${candidateName}`;
    const key = `${admin.sido}|${admin.sigungu}|${normalizeComplexComparisonName(candidateName)}`;
    if (seen.has(key)) return;
    seen.add(key);
    candidates.push({ query, candidateName, admin });
  };

  for (const complex of complexAdmins) {
    pushCandidate(complex.name, complex.ownAdmin ?? noticeAdmin);
  }
  pushCandidate(input.title, noticeAdmin);

  return candidates;
}

/**
 * 카카오 Places.keywordSearch 결과는 페이지가 모호하지 않고, 분양사무소·모델하우스·행정기관을 제외한 뒤
 * 도로명/지번, 시·도·시군구(및 확인된 동·리), 단지명이 모두 일치하고 좌표가 하나로 좁혀질 때만 채택합니다.
 */
export function matchKakaoPlace(
  expected: AdminArea,
  candidateName: string,
  results: KakaoPlaceResult[],
  pagination?: KakaoPlacePagination,
): Coordinates | null {
  if (pagination?.hasNextPage) return null;
  const expectedName = normalizeComplexComparisonName(candidateName);
  if (expectedName.length < 2) return null;

  const points = new Map<string, Coordinates>();
  for (const place of results) {
    const placeName = place.place_name?.trim() ?? '';
    const categoryName = place.category_name?.trim() ?? '';
    const excludedMatch = EXCLUDED_PLACE_PATTERN.exec(`${placeName} ${categoryName}`);
    if (excludedMatch && !candidateName.includes(excludedMatch[1]!)) continue;

    if (normalizeComplexComparisonName(placeName) !== expectedName) continue;

    const roadAddress = place.road_address_name?.trim() ?? '';
    const jibunAddress = place.address_name?.trim() ?? '';
    if (!hasSpecificAddressNumber(roadAddress, jibunAddress)) continue;

    const parsedAddress = extractAdminArea(jibunAddress || roadAddress);
    const parsedRoad = roadAddress ? extractAdminArea(roadAddress) : undefined;
    const actualSido = parsedAddress.sido ?? parsedRoad?.sido;
    const actualSigungu = parsedAddress.sigungu ?? parsedRoad?.sigungu;
    if (!sameText(actualSido, expected.sido) || !sameText(actualSigungu, expected.sigungu)) {
      continue;
    }
    if (expected.locality && !sameText(parsedAddress.locality, expected.locality)) {
      continue;
    }

    const coords = toCoordinates(place.x, place.y);
    if (coords) points.set(`${coords.latitude},${coords.longitude}`, coords);
  }
  const [only] = points.values();
  return points.size === 1 && only ? only : null;
}

function searchAddress(maps: KakaoMaps, query: string, signal: AbortSignal) {
  const services = maps.services;
  if (!services) throw new Error('카카오맵 주소 검색을 사용할 수 없습니다.');
  return new Promise<KakaoAddressResult[]>((resolve, reject) => {
    const onAbort = () => finish(() => reject(signal.reason));
    const timeout = setTimeout(
      () => finish(() => reject(new Error('카카오맵 주소 검색이 지연되고 있습니다.'))),
      SERVICE_TIMEOUT_MS,
    );
    function finish(settle: () => void) {
      clearTimeout(timeout);
      signal.removeEventListener('abort', onAbort);
      settle();
    }
    signal.addEventListener('abort', onAbort, { once: true });
    try {
      const geocoder = new services.Geocoder();
      geocoder.addressSearch(query, (result, status) =>
        finish(() => {
          if (status === services.Status.OK) resolve(result ?? []);
          else if (status === services.Status.ZERO_RESULT) resolve([]);
          else reject(new Error('카카오맵에서 주소를 조회하지 못했습니다.'));
        }),
      );
    } catch (error) {
      finish(() => reject(error));
    }
  });
}

function searchKeyword(maps: KakaoMaps, query: string, signal: AbortSignal) {
  const services = maps.services;
  if (!services) throw new Error('카카오맵 장소 검색을 사용할 수 없습니다.');
  return new Promise<{ results: KakaoPlaceResult[]; pagination?: KakaoPlacePagination }>(
    (resolve, reject) => {
      const onAbort = () => finish(() => reject(signal.reason));
      const timeout = setTimeout(
        () => finish(() => reject(new Error('카카오맵 장소 검색이 지연되고 있습니다.'))),
        SERVICE_TIMEOUT_MS,
      );
      function finish(settle: () => void) {
        clearTimeout(timeout);
        signal.removeEventListener('abort', onAbort);
        settle();
      }
      signal.addEventListener('abort', onAbort, { once: true });
      try {
        const places = new services.Places();
        places.keywordSearch(query, (result, status, pagination) =>
          finish(() => {
            if (status === services.Status.OK) resolve({ results: result ?? [], pagination });
            else if (status === services.Status.ZERO_RESULT) resolve({ results: [] });
            else reject(new Error('카카오맵에서 장소를 조회하지 못했습니다.'));
          }),
        );
      } catch (error) {
        finish(() => reject(error));
      }
    },
  );
}

/** 단건 주소(공고 상세)의 위치를 찾습니다. 좌표는 호출 화면 표시에만 사용합니다. */
export async function resolveNoticeLocation(
  address: string,
  appKey: string,
  signal: AbortSignal,
  region?: NoticeRegionCode,
): Promise<Coordinates | null> {
  return resolveNoticeLocationWithPlaces(
    { noticeAddress: address, region, complexes: [] },
    appKey,
    signal,
  );
}

/**
 * 1) 정규화한 원문 주소로 Geocoder.addressSearch를 호출해 정확·구체적 결과만 채택합니다.
 * 2) 지번·건물번호 주소로 못 찾은 블록·동 주소 공고에 한해 Places.keywordSearch로
 *    확인된 시·도·시군구와 단지명을 검증해 단일 좌표만 반환합니다.
 */
export async function resolveNoticeLocationWithPlaces(
  input: NoticeLocationInput,
  appKey: string,
  signal: AbortSignal,
): Promise<Coordinates | null> {
  signal.throwIfAborted();
  if (hasConflictingSigungu(input)) return null;
  const rawAddresses = [
    input.noticeAddress,
    ...(input.complexes ?? []).map(({ address }) => address),
  ];
  const addressQueries = new Set<string>();
  for (const raw of rawAddresses) {
    if (!raw?.trim()) continue;
    const normalized = normalizeNoticeAddress(raw);
    if (/\d$/.test(normalized)) addressQueries.add(normalized);
  }
  const keywordCandidates = buildKeywordCandidates(input);
  if (!addressQueries.size && !keywordCandidates.length) return null;

  const maps = await loadKakaoMaps(appKey);
  signal.throwIfAborted();
  const expectedSido = input.region ? REGION_SIDO[input.region] : undefined;

  for (const query of addressQueries) {
    const matched = matchKakaoAddress(
      query,
      await searchAddress(maps, query, signal),
      expectedSido,
    );
    if (matched) return matched;
  }

  for (const { query, candidateName, admin } of keywordCandidates) {
    const { results, pagination } = await searchKeyword(maps, query, signal);
    const matched = matchKakaoPlace(admin, candidateName, results, pagination);
    if (matched) return matched;
  }

  return null;
}
