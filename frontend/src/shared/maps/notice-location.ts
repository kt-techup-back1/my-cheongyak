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
  /** 주소에 확인된 읍·면입니다. */
  eupMyeon?: string;
  /** 주소에 확인된 동·가·리입니다. 존재하면 장소 검색 결과의 지번과 대조합니다. */
  locality?: string;
  /** 동 없이 도로명과 건물번호만 적힌 주소의 시군구 뒤 부분입니다. 장소 검색 결과의 도로명 주소와 대조합니다. */
  roadNumber?: string;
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
 * 카카오와 같은 띄어쓰기로 맞춥니다. '창훈로 20번길 21'은 도로명을 붙이고, '오리로1165'는 번호를 띄웁니다.
 * '신길10 재정비촉진구역', '구로1 재개발'처럼 도로명이 아닌 구역·사업 이름은 그대로 둡니다.
 * '로'로 끝나는 이름은 '구로'처럼 두 글자일 때만 구역 이름으로 보고, '테헤란로10 재건축구역'은 도로명으로 읽습니다.
 */
function spaceLikeKakao(address: string): string {
  return address
    .replace(/([가-힣0-9]로) (?=\d{1,4}(?:번길|길)(?: |$))/g, '$1')
    .replace(/([가-힣0-9]{2}로)(?=\d{1,5}(?:-\d{1,5})?(?:[ ,]|$))/g, '$1 ')
    .replace(
      /([가-힣0-9][로길])(?!\d{1,5} [가-힣]{0,20}(?:구역|지구|재개발|재건축|정비사업))(?=\d{1,5}(?:-\d{1,5})?(?:[ ,]|$))/g,
      '$1 ',
    );
}

/**
 * 백엔드의 좌표 변환(`integration/kakao/NoticeAddress.java`)과 같은 규칙을 유지합니다.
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
      .replace(/(\d|번지|\s)(?:외|등)(?:\s?\d+\s*필지)?$/, '$1')
      .replace(/(\d|번지|\s)(?:일원|일대|일부|지상|지하)$/, '$1')
      .replace(/(\d)\s*번지$/, '$1')
      .trim();
    if (next === normalized) break;
    normalized = next;
  }
  // '테헤란로10일원'처럼 접미 표현을 떼어야 번호로 끝나는 주소가 있어 마지막에 맞춥니다.
  return spaceLikeKakao(normalized);
}

/** 원문 주소에 적힌 시·도, 시·군·구, 동·리를 공고 지역 필터링 없이 그대로 파싱합니다. */
export function parseRawAdminArea(address: string | null | undefined): Partial<AdminArea> {
  const normalized = address ? normalizeNoticeAddress(address) : '';
  if (!normalized) return {};
  const sidoMatch = SIDO_PATTERN.exec(normalized);
  const sido = sidoMatch?.[1];
  const rest = sido ? normalized.slice(sido.length).trim() : normalized;
  if (!rest) return sido ? { sido } : {};

  let sigungu: string | undefined;
  if (sido === '서울특별시') {
    sigungu = /^([가-힣]+구)(?:\s|$)/.exec(rest)?.[1];
  } else if (sido === '경기도' || sido?.endsWith('도')) {
    sigungu = /^([가-힣]+시\s+[가-힣]+구|[가-힣]+[시군])(?:\s|$)/.exec(rest)?.[1];
  } else {
    sigungu = /^([가-힣]+시\s+[가-힣]+구|[가-힣]+[시군구])(?:\s|$)/.exec(rest)?.[1];
  }

  let eupMyeon: string | undefined;
  let locality: string | undefined;
  if (sigungu) {
    const afterSigungu = rest.slice(sigungu.length).trim();
    const eupMyeonMatch = /^([가-힣0-9]+[읍면])(?:\s+([가-힣0-9]+리))?(?:\s|$)/.exec(afterSigungu);
    if (eupMyeonMatch) {
      eupMyeon = eupMyeonMatch[1];
      locality = eupMyeonMatch[2];
    } else {
      locality = /^([가-힣0-9]+(?:동\d*가?|가|리))(?:\s|$)/.exec(afterSigungu)?.[1];
    }
  }

  const road = withoutTrailingName(rest);
  // 번호를 둘 이상 나열한 주소는 어느 장소와도 같을 수 없으므로 대조 조건으로 쓰지 않습니다.
  const roadNumber =
    sigungu &&
    !locality &&
    ROAD_NUMBER_PATTERN.test(road) &&
    countSpecificAddressNumbers(road) === 1
      ? road.slice(sigungu.length).trim()
      : undefined;

  return {
    ...(sido ? { sido } : {}),
    ...(sigungu ? { sigungu } : {}),
    ...(eupMyeon ? { eupMyeon } : {}),
    ...(locality ? { locality } : {}),
    ...(roadNumber ? { roadNumber } : {}),
  };
}

/** 주소 문자열에서 시·도, 시·군·구, 선택적 읍·면과 동·리를 추출합니다. 공고 지역과 충돌하면 빈 객체를 돌려줍니다. */
export function extractAdminArea(
  address: string | null | undefined,
  region?: NoticeRegionCode,
): Partial<AdminArea> {
  const expectedSido = region ? REGION_SIDO[region] : undefined;
  const parsed = parseRawAdminArea(address);

  if (expectedSido && parsed.sido && parsed.sido !== expectedSido) {
    return {};
  }

  const sido = parsed.sido ?? expectedSido;
  return {
    ...(sido ? { sido } : {}),
    ...(parsed.sigungu ? { sigungu: parsed.sigungu } : {}),
    ...(parsed.eupMyeon ? { eupMyeon: parsed.eupMyeon } : {}),
    ...(parsed.locality ? { locality: parsed.locality } : {}),
    ...(parsed.roadNumber ? { roadNumber: parsed.roadNumber } : {}),
  };
}

/**
 * 공고 지역(`region`), 공고 주소(`noticeAddress`), 단지 주소(`complexes[].address`) 간
 * 시·도, 시·군·구, 읍·면, 동·리(`locality`) 충돌 여부를 검사합니다.
 */
export function hasConflictingAdminArea(input: NoticeLocationInput): boolean {
  const expectedSido = input.region ? REGION_SIDO[input.region] : undefined;
  const sidos = new Set<string>();
  const sigungus = new Set<string>();
  const eupMyeons = new Set<string>();
  const localities = new Set<string>();
  let hasUrbanDong = false;

  if (expectedSido) sidos.add(expectedSido);

  const inspect = (address: string | null | undefined) => {
    if (!address?.trim()) return;
    const raw = parseRawAdminArea(address);
    if (raw.sido) sidos.add(raw.sido.replace(/\s+/g, ''));
    if (raw.sigungu) sigungus.add(raw.sigungu.replace(/\s+/g, ''));
    if (raw.eupMyeon) eupMyeons.add(raw.eupMyeon.replace(/\s+/g, ''));
    if (raw.locality) {
      const normalized = raw.locality.replace(/\s+/g, '');
      localities.add(normalized);
      if (/(?:동\d*가?|가)$/.test(normalized)) hasUrbanDong = true;
    }
  };

  inspect(input.noticeAddress);
  for (const complex of input.complexes ?? []) {
    inspect(complex.address);
  }

  return (
    sidos.size > 1 ||
    sigungus.size > 1 ||
    eupMyeons.size > 1 ||
    localities.size > 1 ||
    (eupMyeons.size > 0 && hasUrbanDong)
  );
}

/** 하위 호환용 별칭입니다. 시·도·시군구·동·리 충돌을 모두 검사합니다. */
export const hasConflictingSigungu = hasConflictingAdminArea;

function toCoordinates(x: string, y: string): Coordinates | null {
  const latitude = Number(y);
  const longitude = Number(x);
  if (latitude > 0 && latitude <= 90 && longitude > 0 && longitude <= 180) {
    return { latitude, longitude };
  }
  return null;
}

const ROAD_NAME_TOKEN = '[가-힣0-9]+(?:[.·][가-힣0-9]+)*(?:로|길)';
const BUILDING_NUMBER_TOKEN = '\\d+(?:-\\d+)?';
const JIBUN_LOCALITY_TOKEN = '[가-힣0-9]+(?:동\\d*가?|가|리)';
const ROAD_NUMBER_END_PATTERN = new RegExp(
  `(?:^|\\s)${ROAD_NAME_TOKEN}\\s+${BUILDING_NUMBER_TOKEN}$`,
);
const ROAD_NUMBER_CONTAINS_PATTERN = new RegExp(
  `(?:^|\\s)${ROAD_NAME_TOKEN}\\s+${BUILDING_NUMBER_TOKEN}(?:\\s|$)`,
);
const ROAD_NUMBER_PATTERN = new RegExp(
  `(?:^|[^가-힣0-9])${ROAD_NAME_TOKEN}\\s+${BUILDING_NUMBER_TOKEN}(?=$|[^가-힣0-9-])`,
);
const ROAD_NUMBER_MATCH_PATTERN = new RegExp(ROAD_NUMBER_PATTERN, 'g');
/** 건물번호 뒤에 덧붙인 단지명입니다. '10 ~ 20'이나 '10 인근'의 번호는 공고의 위치라고 볼 수 없어 제외합니다. */
const TRAILING_NAME_PATTERN =
  /^[ ,]+(?!(?:인근|부근|주변|옆|앞|뒤|[동서남북앞뒤][쪽측편]|맞은편|건너편|일원|일대|및|외|등)(?![가-힣]))[가-힣A-Za-z]/;
const JIBUN_AFTER =
  '(?:(?=$|[^가-힣0-9-])(?![.·]\\d)|(?=번지|(?:외|등) ?\\d{1,5} ?필지|일원|일대))';
const JIBUN_NUMBER_END_PATTERN = new RegExp(
  `(?:^|\\s)${JIBUN_LOCALITY_TOKEN}\\s+(?:산\\s*)?${BUILDING_NUMBER_TOKEN}$`,
);
const JIBUN_NUMBER_PATTERN = new RegExp(
  `(?:^|[^가-힣0-9])${JIBUN_LOCALITY_TOKEN}\\s+(?:산\\s*)?${BUILDING_NUMBER_TOKEN}${JIBUN_AFTER}`,
);
const JIBUN_NUMBER_MATCH_PATTERN = new RegExp(JIBUN_NUMBER_PATTERN, 'g');
/** 지번 뒤에 붙는 필지·일원 표현입니다. '외 537번지'처럼 다른 지번이 이어지면 떼지 않습니다. */
const JIBUN_SUFFIX_PATTERN =
  /^(?: ?번지)?(?: ?(?:외|등)(?: ?\d{1,5} ?필지|(?!(?: ?,? ?)\d)))?(?: ?(?:일원|일대|일부|지상|지하))?/;
/** 지번 뒤 부기가 택지지구·구역·블록 설명인지 확인합니다. 일반 단지명이나 동·호는 제외합니다. */
const JIBUN_DISTRICT_OR_BLOCK_PATTERN = /(?:지구|구역|신도시|블록|블럭|BL(?![A-Za-z]))/i;
/** 지번 뒤 지구·블록 부기에 다른 지번·범위·인접 표현이 섞여 있으면 대표 좌표로 쓰지 않습니다. */
const JIBUN_TAIL_DISQUALIFIER_PATTERN =
  /\d ?번지|~|(?:^|[ ,])\d{1,5}(?:-\d{1,5})?$|(?:^|[^가-힣])(?:인근|부근|주변|맞은편|건너편|[동서남북앞뒤][쪽측편]|앞|뒤|옆)(?![가-힣])/;

function countSpecificAddressNumbers(trimmed: string): number {
  const roadCount = trimmed.match(ROAD_NUMBER_MATCH_PATTERN)?.length ?? 0;
  const jibunCount = trimmed.match(JIBUN_NUMBER_MATCH_PATTERN)?.length ?? 0;
  return roadCount + jibunCount;
}

const BLOCK_TOKEN = '[A-Za-z]{0,3}-?\\d+(?:-\\d+)? ?(?:블록|블럭|[Bb][Ll](?![A-Za-z]))';
const BLOCK_PATTERN = new RegExp(
  `(?:^|[^A-Za-z0-9-])(${BLOCK_TOKEN}|[A-Za-z]{0,3}-?\\d+(?:-\\d+)? ?단지)`,
  'g',
);
/** 'A1·A2블록', '1, 2단지'처럼 단위를 한 번만 적은 나열입니다. */
const SHARED_UNIT_PATTERN = new RegExp(
  `\\d ?(?:[,·ㆍ/&~]|및) ?[A-Za-z]{0,3}-?\\d+ ?(?:블록|블럭|단지|[Bb][Ll](?![A-Za-z]))`,
);
/** '목감9단지 B5블록'처럼 같은 단지의 번호와 블록을 이어 적은 표기에서 앞의 단지 번호입니다. */
const NUMBER_BEFORE_BLOCK_PATTERN = new RegExp(`(\\d+단지)(?= ?${BLOCK_TOKEN})`, 'g');
const LOCALITY_PATTERN = /(?:^|[^가-힣0-9])([가-힣][가-힣0-9]*(?:동\d*가?|가|리))(?![가-힣0-9])/g;

const distinctCount = (pattern: RegExp, text: string) =>
  new Set(Array.from(text.matchAll(pattern), (match) => match[1] ?? match[0].trim())).size;

/** 이름이나 주소가 블록·단지를 둘 이상 나열하는지 확인합니다. */
function listsSeveralBlocks(text: string): boolean {
  return (
    SHARED_UNIT_PATTERN.test(text) ||
    distinctCount(NUMBER_BEFORE_BLOCK_PATTERN, text) > 1 ||
    distinctCount(BLOCK_PATTERN, text.replace(NUMBER_BEFORE_BLOCK_PATTERN, '')) > 1
  );
}

/** 동·번호·블록을 둘 이상 나열한 주소입니다. 한 좌표가 공고 전체를 대표할 수 없습니다. */
export function listsSeveralPlaces(address: string | null | undefined): boolean {
  const normalized = normalizeNoticeAddress(address ?? '');
  return (
    distinctCount(LOCALITY_PATTERN, normalized) > 1 ||
    countSpecificAddressNumbers(normalized) > 1 ||
    listsSeveralBlocks(normalized)
  );
}

function hasDroppableJibunTail(tail: string): boolean {
  const suffix = JIBUN_SUFFIX_PATTERN.exec(tail);
  const afterSuffix = suffix ? tail.slice(suffix[0].length) : tail;
  return (
    TRAILING_NAME_PATTERN.test(afterSuffix) &&
    JIBUN_DISTRICT_OR_BLOCK_PATTERN.test(afterSuffix) &&
    !JIBUN_TAIL_DISQUALIFIER_PATTERN.test(afterSuffix)
  );
}

/** 도로명 건물번호 뒤의 단지명이나 단일 지번 뒤의 지구·블록 부기를 뺍니다. 인접·범위·일반 단지명은 그대로 둡니다. */
function withoutTrailingName(normalized: string): string {
  if (listsSeveralPlaces(normalized) || countSpecificAddressNumbers(normalized) !== 1) {
    return normalized;
  }
  const road = ROAD_NUMBER_PATTERN.exec(normalized);
  if (road) {
    const end = road.index + road[0].length;
    if (TRAILING_NAME_PATTERN.test(normalized.slice(end))) return normalized.slice(0, end);
  }
  const jibun = JIBUN_NUMBER_PATTERN.exec(normalized);
  if (jibun) {
    const end = jibun.index + jibun[0].length;
    if (hasDroppableJibunTail(normalized.slice(end))) return normalized.slice(0, end);
  }
  return normalized;
}

/** 원문 주소를 addressSearch에 보낼 문자열로 바꿉니다. 번호 하나로 좁혀지지 않으면 null입니다. */
export function toAddressQuery(raw: string | null | undefined): string | null {
  if (listsSeveralPlaces(raw)) return null;
  const query = withoutTrailingName(normalizeNoticeAddress(raw ?? ''));
  return isSpecificAddressQuery(query) ? query : null;
}

/** 도로명 건물번호 또는 지번 하나로 끝나는 구체적 주소 문자열인지 판별합니다. */
export function isSpecificAddressQuery(normalized: string): boolean {
  const trimmed = normalized.trim();
  const endsWithSpecificNumber =
    ROAD_NUMBER_END_PATTERN.test(trimmed) || JIBUN_NUMBER_END_PATTERN.test(trimmed);
  return endsWithSpecificNumber && countSpecificAddressNumbers(trimmed) === 1;
}

function hasSpecificAddressNumber(roadAddress: string, jibunAddress: string): boolean {
  const road = normalizeNoticeAddress(roadAddress);
  const jibun = normalizeNoticeAddress(jibunAddress);
  const hasRoadNumber = ROAD_NUMBER_CONTAINS_PATTERN.test(road);
  const hasJibunNumber = /[가-힣0-9]+(?:동|가|리)\s+(?:산\s*)?\d+(?:-\d+)?(?:\s|$)/.test(jibun);
  return hasRoadNumber || hasJibunNumber;
}

function extractTrailingNumber(query: string): { main: string; sub: string } | null {
  const match = /(?:^|\s)산?\s*(\d+)(?:-(\d+))?$/.exec(query.trim());
  if (!match) return null;
  return { main: match[1]!, sub: match[2] ?? '' };
}

function normalizeSubNumber(value: string | undefined): string {
  const trimmed = value?.trim() ?? '';
  return trimmed === '0' ? '' : trimmed;
}

function matchesStructuredNumber(
  queryNum: { main: string; sub: string } | null,
  mainNo: string | undefined,
  subNo: string | undefined,
): boolean {
  if (!queryNum || !mainNo?.trim()) return false;
  return (
    mainNo.trim() === queryNum.main &&
    normalizeSubNumber(subNo) === normalizeSubNumber(queryNum.sub)
  );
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
  pagination?: KakaoPlacePagination,
): Coordinates | null {
  if (pagination?.hasNextPage) return null;
  const queryNum = extractTrailingNumber(query);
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

    const roadSuffix = road.startsWith(`${query} `) ? road.slice(query.length + 1) : '';
    const roadTextMatches = road === query || /^[가-힣A-Z]/i.test(roadSuffix);
    const hasRoadStructured = Boolean(entry.road_address?.main_building_no?.trim());
    const roadMatches =
      roadTextMatches &&
      (hasRoadStructured
        ? matchesStructuredNumber(
            queryNum,
            entry.road_address?.main_building_no,
            entry.road_address?.sub_building_no,
          )
        : !entry.road_address);

    const jibunTextMatches = jibun === query;
    const hasJibunStructured = Boolean(entry.address?.main_address_no?.trim());
    const jibunMatches =
      jibunTextMatches &&
      (hasJibunStructured
        ? matchesStructuredNumber(
            queryNum,
            entry.address?.main_address_no,
            entry.address?.sub_address_no,
          )
        : !entry.address && hasSpecificAddressNumber('', jibunRaw));

    if (!roadMatches && !jibunMatches) continue;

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

function mergeAdminArea(
  primary: Partial<AdminArea>,
  fallback: Partial<AdminArea>,
): Partial<AdminArea> {
  const sido = primary.sido ?? fallback.sido;
  const sigungu = primary.sigungu ?? fallback.sigungu;
  const eupMyeon = primary.eupMyeon ?? fallback.eupMyeon;
  const locality = primary.locality ?? fallback.locality;
  const roadNumber = primary.roadNumber ?? (primary.locality ? undefined : fallback.roadNumber);
  return {
    ...(sido ? { sido } : {}),
    ...(sigungu ? { sigungu } : {}),
    ...(eupMyeon ? { eupMyeon } : {}),
    ...(locality ? { locality } : {}),
    ...(roadNumber ? { roadNumber } : {}),
  };
}

/**
 * 블록·동 주소만 있는 공고에 대해 `{ 시도 시군구 단지명 }` 키워드 검색 후보를 만듭니다.
 * 공고·단지 간 시·도, 시군구, 동·리가 충돌하면 단일 공고 핀 후보를 만들지 않습니다.
 */
export function buildKeywordCandidates(
  input: NoticeLocationInput,
  fallbackAdmin?: Partial<AdminArea>,
): KeywordCandidate[] {
  if (hasConflictingAdminArea(input)) return [];

  const noticeAdmin = mergeAdminArea(
    extractAdminArea(input.noticeAddress, input.region),
    fallbackAdmin ?? {},
  );
  const complexes = input.complexes ?? [];
  const complexAdmins = complexes.map((complex) => ({
    name:
      listsSeveralPlaces(complex.address ?? input.noticeAddress) ||
      listsSeveralBlocks(cleanComplexName(complex.name ?? ''))
        ? null
        : complex.name,
    admin: mergeAdminArea(
      complex.address ? extractAdminArea(complex.address, input.region) : {},
      noticeAdmin,
    ),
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
      ...(parsed.eupMyeon ? { eupMyeon: parsed.eupMyeon } : {}),
      ...(parsed.locality ? { locality: parsed.locality } : {}),
      ...(parsed.roadNumber ? { roadNumber: parsed.roadNumber } : {}),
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
    pushCandidate(complex.name, complex.admin);
  }
  if (!listsSeveralPlaces(input.noticeAddress)) pushCandidate(input.title, noticeAdmin);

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

    const parsedAddress = parseRawAdminArea(jibunAddress || roadAddress);
    const parsedRoad = roadAddress ? parseRawAdminArea(roadAddress) : undefined;
    const actualSido = parsedAddress.sido ?? parsedRoad?.sido;
    const actualSigungu = parsedAddress.sigungu ?? parsedRoad?.sigungu;
    if (!sameText(actualSido, expected.sido) || !sameText(actualSigungu, expected.sigungu)) {
      continue;
    }
    if (expected.eupMyeon && !sameText(parsedAddress.eupMyeon, expected.eupMyeon)) {
      continue;
    }
    if (expected.locality && !sameText(parsedAddress.locality, expected.locality)) {
      continue;
    }
    // 동이 없는 도로명 공고는 도로명과 건물번호가 다르면 이름만 같은 다른 단지일 수 있습니다.
    if (
      !expected.locality &&
      expected.roadNumber &&
      !sameText(parsedRoad?.roadNumber, expected.roadNumber)
    ) {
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
  return new Promise<{ results: KakaoAddressResult[]; pagination?: KakaoPlacePagination }>(
    (resolve, reject) => {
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
        const options =
          services.AnalyzeType?.EXACT !== undefined
            ? { analyze_type: services.AnalyzeType.EXACT }
            : undefined;
        geocoder.addressSearch(
          query,
          (result, status, pagination) =>
            finish(() => {
              if (status === services.Status.OK) resolve({ results: result ?? [], pagination });
              else if (status === services.Status.ZERO_RESULT) resolve({ results: [] });
              else reject(new Error('카카오맵에서 주소를 조회하지 못했습니다.'));
            }),
          options,
        );
      } catch (error) {
        finish(() => reject(error));
      }
    },
  );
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

type AddressSearchFn = (
  query: string,
) => Promise<{ results: KakaoAddressResult[]; pagination?: KakaoPlacePagination }>;

async function resolveSingleInput(
  input: NoticeLocationInput,
  maps: KakaoMaps,
  signal: AbortSignal,
  searchAddressOnce: AddressSearchFn,
  fallbackAdmin?: Partial<AdminArea>,
): Promise<Coordinates | null> {
  const expectedSido = input.region ? REGION_SIDO[input.region] : undefined;
  const rawAddresses = [
    input.noticeAddress,
    ...(input.complexes ?? []).map(({ address }) => address),
  ];
  const addressQueries = new Set<string>();
  for (const raw of rawAddresses) {
    const query = toAddressQuery(raw);
    if (query) addressQueries.add(query);
  }

  for (const query of addressQueries) {
    const { results, pagination } = await searchAddressOnce(query);
    const matched = matchKakaoAddress(query, results, expectedSido, pagination);
    if (matched) return matched;
  }

  for (const { query, candidateName, admin } of buildKeywordCandidates(input, fallbackAdmin)) {
    const { results, pagination } = await searchKeyword(maps, query, signal);
    const matched = matchKakaoPlace(admin, candidateName, results, pagination);
    if (matched) return matched;
  }

  return null;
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

function hasResolvableCandidates(
  input: NoticeLocationInput,
  fallbackAdmin?: Partial<AdminArea>,
): boolean {
  const rawAddresses = [
    input.noticeAddress,
    ...(input.complexes ?? []).map(({ address }) => address),
  ];
  const hasAddressQuery = rawAddresses.some((raw) => toAddressQuery(raw) !== null);
  return hasAddressQuery || buildKeywordCandidates(input, fallbackAdmin).length > 0;
}

/**
 * 1) 공고·단지 행정구역(시·도, 시군구, 읍·면, 동·리) 충돌이 있으면 단일 핀을 만들지 않습니다.
 * 2) 여러 단지가 있으면 공고 대표 주소(구체 주소인 경우)와 모든 단지가 각자 자기 주소 또는
 *    자기 단지명 장소 검색으로 독립 검증되어 하나의 동일 좌표로 수렴할 때만 채택합니다.
 * 3) 정규화 원문 주소로 EXACT addressSearch를 호출하고, 블록·동 주소에 한해 검증된 keywordSearch를 사용합니다.
 */
export async function resolveNoticeLocationWithPlaces(
  input: NoticeLocationInput,
  appKey: string,
  signal: AbortSignal,
): Promise<Coordinates | null> {
  signal.throwIfAborted();
  if (hasConflictingAdminArea(input)) return null;

  const complexes = input.complexes ?? [];
  const noticeAddressQuery = toAddressQuery(input.noticeAddress);

  if (complexes.length > 1) {
    const noticeAdmin = extractAdminArea(input.noticeAddress, input.region);
    // 주소가 없는 단지는 공고 대표 주소를 addressSearch용으로 상속하지 않고, 행정구역만 참고해 단지명 장소 검색으로 독립 검증합니다.
    const complexInputs: NoticeLocationInput[] = complexes.map((complex) => ({
      region: input.region,
      noticeAddress: null,
      complexes: [complex],
      title: null,
    }));
    if (!complexInputs.every((item) => hasResolvableCandidates(item, noticeAdmin))) return null;

    const maps = await loadKakaoMaps(appKey);
    signal.throwIfAborted();
    const expectedSido = input.region ? REGION_SIDO[input.region] : undefined;
    const addressCache = new Map<
      string,
      Promise<{ results: KakaoAddressResult[]; pagination?: KakaoPlacePagination }>
    >();
    const searchAddressOnce: AddressSearchFn = (query) => {
      let pending = addressCache.get(query);
      if (!pending) {
        pending = searchAddress(maps, query, signal);
        addressCache.set(query, pending);
      }
      return pending;
    };

    const resolved = new Map<string, Coordinates>();
    if (noticeAddressQuery) {
      const { results, pagination } = await searchAddressOnce(noticeAddressQuery);
      const direct = matchKakaoAddress(noticeAddressQuery, results, expectedSido, pagination);
      if (!direct) return null;
      resolved.set(`${direct.latitude},${direct.longitude}`, direct);
    }

    for (const complexInput of complexInputs) {
      const coords = await resolveSingleInput(
        complexInput,
        maps,
        signal,
        searchAddressOnce,
        noticeAdmin,
      );
      if (!coords) return null;
      resolved.set(`${coords.latitude},${coords.longitude}`, coords);
      if (resolved.size > 1) return null;
    }
    const [only] = resolved.values();
    return resolved.size === 1 && only ? only : null;
  }

  if (!hasResolvableCandidates(input)) return null;

  const maps = await loadKakaoMaps(appKey);
  signal.throwIfAborted();
  const addressCache = new Map<
    string,
    Promise<{ results: KakaoAddressResult[]; pagination?: KakaoPlacePagination }>
  >();
  const searchAddressOnce: AddressSearchFn = (query) => {
    let pending = addressCache.get(query);
    if (!pending) {
      pending = searchAddress(maps, query, signal);
      addressCache.set(query, pending);
    }
    return pending;
  };
  return resolveSingleInput(input, maps, signal, searchAddressOnce);
}
