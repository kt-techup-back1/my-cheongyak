import { describe, expect, it } from 'vitest';
import {
  buildKeywordCandidates,
  extractAdminArea,
  hasConflictingAdminArea,
  hasConflictingSigungu,
  isSpecificAddressQuery,
  listsSeveralPlaces,
  matchKakaoAddress,
  matchKakaoPlace,
  normalizeNoticeAddress,
  parseRawAdminArea,
  toAddressQuery,
} from './notice-location';

describe('normalizeNoticeAddress', () => {
  it('청약홈 원문 지번의 접미사·필지·괄호·지역 약칭·하이픈 공백을 정리한다', () => {
    expect(normalizeNoticeAddress(' 서울  영등포구 문래동3가 27-1번지 일원 ')).toBe(
      '서울특별시 영등포구 문래동3가 27-1',
    );
    expect(
      normalizeNoticeAddress('서울시 동대문구 청량리동 199번지 외 3필지 일원 (청량리 롯데캐슬)'),
    ).toBe('서울특별시 동대문구 청량리동 199');
    expect(normalizeNoticeAddress('경기 수원시 영통구 원천동 123 - 4번지 등 2필지')).toBe(
      '경기도 수원시 영통구 원천동 123-4',
    );
    expect(normalizeNoticeAddress('서울특별시 강남구 역삼동 123-4번지 외')).toBe(
      '서울특별시 강남구 역삼동 123-4',
    );
  });

  it('지번이나 건물번호가 없는 지구·블록 주소는 임의로 동·시군구 중심으로 축약하지 않는다', () => {
    expect(
      normalizeNoticeAddress('경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL'),
    ).toBe('경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL');
    expect(normalizeNoticeAddress('경기도 화성시 동탄2신도시 A104BL')).toBe(
      '경기도 화성시 동탄2신도시 A104BL',
    );
  });

  it('숫자로 끝나는 블록·지구 주소는 구체적 도로명·지번 주소로 오인하지 않는다', () => {
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래동3가 27-1')).toBe(true);
    expect(isSpecificAddressQuery('경기도 성남시 분당구 불정로 6')).toBe(true);
    expect(isSpecificAddressQuery('경기도 김포시 고촌읍 신곡리 산 12-3')).toBe(true);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래동3가 블록 3')).toBe(false);
    expect(isSpecificAddressQuery('경기도 화성시 동탄2신도시 A-10')).toBe(false);
    expect(
      isSpecificAddressQuery('경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL'),
    ).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래동3가')).toBe(false);
  });

  it('마침표·가운뎃점이 든 도로명은 구체적 주소로 인정하고 번호나 로·길이 없으면 제외한다', () => {
    expect(isSpecificAddressQuery('서울특별시 강북구 4.19로 114')).toBe(true);
    expect(isSpecificAddressQuery('서울특별시 강북구 4.19로 114-2')).toBe(true);
    expect(isSpecificAddressQuery('서울특별시 강북구 4.19로12길 3')).toBe(true);
    expect(isSpecificAddressQuery('경기도 수원시 팔달구 3·15대로 5')).toBe(true);
    expect(isSpecificAddressQuery('서울특별시 강북구 4.19로')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 강북구 4.19 114')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 강북구 .19로 114')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 강북구 4..19로 114')).toBe(false);
  });

  it('건물번호가 붙은 도로명이나 지번이 둘 이상 나열된 주소는 구체적 주소로 보지 않는다', () => {
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로 1·문래로 2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로 1.문래로 2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로 1 · 문래로 2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로1길 1·문래로2길 2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로1길 1 · 문래로2길 2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로 1-2 · 문래로 3-4')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래동3가 27-1·문래동3가 27-2')).toBe(false);
    expect(isSpecificAddressQuery('서울특별시 영등포구 문래동3가 27-1 · 문래동3가 27-2')).toBe(
      false,
    );
    expect(isSpecificAddressQuery('경기도 김포시 고촌읍 신곡리 1068, 신곡리 1069')).toBe(false);

    expect(isSpecificAddressQuery('서울특별시 영등포구 문래로 1-2')).toBe(true);
    expect(isSpecificAddressQuery('서울특별시 강북구 수유동 4.19로 114')).toBe(true);
    expect(
      isSpecificAddressQuery(normalizeNoticeAddress('서울특별시 영등포구 문래로 1 (문래동3가)')),
    ).toBe(true);
    expect(
      isSpecificAddressQuery(normalizeNoticeAddress('서울특별시 강북구 4.19로 114 (수유동)')),
    ).toBe(true);
  });
});

describe('도로명 주소 정규화 (백엔드 NoticeAddressTest와 같은 사례)', () => {
  it.each([
    ['서울특별시 구로구 오리로1165', '서울특별시 구로구 오리로 1165'],
    ['경기도 시흥시 장현천로155, 시흥장현 LH', '경기도 시흥시 장현천로 155, 시흥장현 LH'],
    ['경기도 수원시 장안구 창훈로 20번길 21-18', '경기도 수원시 장안구 창훈로20번길 21-18'],
    ['서울특별시 강서구 공항대로 42길 11', '서울특별시 강서구 공항대로42길 11'],
    ['서울특별시 강남구 테헤란로10길 5', '서울특별시 강남구 테헤란로10길 5'],
    ['서울특별시 종로구 종로1가 10', '서울특별시 종로구 종로1가 10'],
    ['서울특별시 영등포구 신길1 재정비촉진구역', '서울특별시 영등포구 신길1 재정비촉진구역'],
    ['서울특별시 강남구 테헤란로10일원', '서울특별시 강남구 테헤란로 10'],
    ['서울특별시 강남구 테헤란로10외 2필지', '서울특별시 강남구 테헤란로 10'],
    ['서울특별시 영등포구 신길10 재정비촉진구역', '서울특별시 영등포구 신길10 재정비촉진구역'],
    ['서울특별시 강남구 테헤란로10 재건축구역', '서울특별시 강남구 테헤란로 10 재건축구역'],
    ['서울특별시 영등포구 신길1 재개발', '서울특별시 영등포구 신길1 재개발'],
    ['서울특별시 구로구 구로1 재건축', '서울특별시 구로구 구로1 재건축'],
    ['서울특별시 구로구 구로12 주택정비사업', '서울특별시 구로구 구로12 주택정비사업'],
    ['경기도 수원시 영통구 원천동 41-3일원', '경기도 수원시 영통구 원천동 41-3'],
    ['경기도 수원시 영통구 원천동 41-3외 2필지', '경기도 수원시 영통구 원천동 41-3'],
    ['경기도 수원시 영통구 원천동 41번지외 2필지', '경기도 수원시 영통구 원천동 41'],
  ])('%s', (raw, expected) => {
    expect(normalizeNoticeAddress(raw)).toBe(expected);
  });

  it.each([
    ['경기도 오산시 죽담로 11 중흥S-클래스 에듀파크', '경기도 오산시 죽담로 11'],
    ['서울특별시 용산구 한강대로 66, 호반써밋 에이디션', '서울특별시 용산구 한강대로 66'],
    ['경기도 시흥시 시청로 79(장현동), LH 트리플센텀', '경기도 시흥시 시청로 79'],
    ['서울특별시 강남구 테헤란로 10 인근', null],
    ['서울특별시 강남구 테헤란로 10 ~ 20', null],
    ['서울특별시 강남구 테헤란로 10 동쪽', null],
    ['서울특별시 강남구 테헤란로 10 북측', null],
    ['서울특별시 강남구 테헤란로 10 앞', null],
    ['서울특별시 강남구 테헤란로 10, 뒤', null],
    ['서울특별시 강남구 테헤란로 10 앞산마을', '서울특별시 강남구 테헤란로 10'],
    ['서울특별시 강남구 테헤란로 10 및 밤고개로 99', null],
    ['서울특별시 강남구 테헤란로 10 A1블록 B5블록', null],
    ['서울특별시 강남구 테헤란로 10, 12', null],
    ['서울특별시 영등포구 문래로 1, 문래로 2', null],
    ['서울특별시 강남구 역삼동 700 테스트 단지', null],
    [
      '경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S3블록',
      '경기도 의정부시 고산동 536',
    ],
    [
      '경기도 의정부시 고산동 698번지 일원 의정부법조타운 공공주택지구 내 S1블록',
      '경기도 의정부시 고산동 698',
    ],
    [
      '경기도 용인시 처인구 양지면 남곡리 147-19외 12필지 용인남곡2지구 H2BL',
      '경기도 용인시 처인구 양지면 남곡리 147-19',
    ],
    ['경기도 광주시 탄벌동 203-4번지 일원 탄벌A지구 A5블럭', '경기도 광주시 탄벌동 203-4'],
    [
      '서울특별시 강동구 강일동 174 일원 고덕강일공공주택지구 3단지',
      '서울특별시 강동구 강일동 174',
    ],
    [
      '경기도 의정부시 고산동 536번지 외 12필지 일원 의정부법조타운 공공주택지구 내 S3블록',
      '경기도 의정부시 고산동 536',
    ],
    [
      '경기도 의정부시 고산동 536번지 의정부법조타운 공공주택지구 내 S3블록',
      '경기도 의정부시 고산동 536',
    ],
    [
      '경기도 김포시 고촌읍 신곡리 산 12-3번지 일원 김포신곡6지구 A3BL',
      '경기도 김포시 고촌읍 신곡리 산 12-3',
    ],
    [
      '서울특별시 영등포구 문래동3가 27-1번지 일원, 문래재개발구역',
      '서울특별시 영등포구 문래동3가 27-1',
    ],
    ['서울특별시 강남구 역삼동 700, 역삼지구 A1블록', '서울특별시 강남구 역삼동 700'],
    ['경기도 의정부시 고산동 536번지 인근 의정부법조타운 공공주택지구 내 S3블록', null],
    ['경기도 의정부시 고산동 536번지 동쪽 의정부법조타운 공공주택지구 내 S3블록', null],
    ['경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 인근', null],
    ['경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 앞', null],
    ['경기도 의정부시 고산동 536, 537번지 일원 의정부법조타운 공공주택지구 내 S3블록', null],
    ['경기도 의정부시 고산동 536 ~ 540번지 일원 의정부법조타운 공공주택지구 내 S3블록', null],
    ['경기도 의정부시 고산동 536번지 외 537번지 의정부법조타운 공공주택지구 내 S3블록', null],
    ['경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 537번지', null],
    ['경기도 의정부시 고산동 536번지 일원, 고산동 698번지 일원 의정부법조타운 공공주택지구', null],
    ['경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S1블록, S3블록', null],
    [null, null],
  ])('단지명을 뺀 조회 주소: %s', (raw, expected) => {
    expect(toAddressQuery(raw)).toBe(expected);
  });
});

describe('matchKakaoAddress', () => {
  it('도로명·지번이 정확히 일치하는 단일 좌표만 채택하고 부번 0은 부번 없음과 같게 처리한다', () => {
    const query = '경기도 성남시 분당구 불정로 6';
    expect(
      matchKakaoAddress(
        query,
        [
          {
            road_address: {
              address_name: `${query}6`,
              region_1depth_name: '경기',
              main_building_no: '66',
              sub_building_no: '0',
            },
            x: '127.1',
            y: '37.4',
          },
          {
            road_address: {
              address_name: `${query} 그린팩토리`,
              region_1depth_name: '경기',
              main_building_no: '6',
              sub_building_no: '0',
            },
            x: '127.104',
            y: '37.36',
          },
        ],
        '경기도',
      ),
    ).toEqual({ latitude: 37.36, longitude: 127.104 });

    expect(
      matchKakaoAddress(
        '경기도 김포시 고촌읍 신곡리 1068',
        [
          {
            address: {
              address_name: '경기도 김포시 고촌읍 신곡리 1068',
              region_1depth_name: '경기',
              main_address_no: '1068',
              sub_address_no: '0',
            },
            x: '126.768',
            y: '37.601',
          },
        ],
        '경기도',
      ),
    ).toEqual({ latitude: 37.601, longitude: 126.768 });
  });

  it('다른 시·도, 숫자 접미사, 구조화 번호 불일치, 모호한 페이지, 지번 없는 동 중심, 복수 좌표는 거부한다', () => {
    const query = '서울특별시 영등포구 문래동3가 27-1';
    expect(
      matchKakaoAddress(
        '서울특별시 중구 시험로 1',
        [
          {
            road_address: {
              address_name: '서울특별시 중구 시험로 1 2',
              region_1depth_name: '서울',
              main_building_no: '1',
            },
            x: '127.0',
            y: '37.5',
          },
        ],
        '서울특별시',
      ),
    ).toBeNull();
    expect(
      matchKakaoAddress(
        '서울특별시 영등포구 문래동3가 27-1',
        [
          {
            address: {
              address_name: '서울특별시 영등포구 문래동3가 27-1',
              region_1depth_name: '서울',
              main_address_no: '27',
              sub_address_no: '2',
            },
            x: '126.89',
            y: '37.51',
          },
        ],
        '서울특별시',
      ),
    ).toBeNull();
    expect(
      matchKakaoAddress(
        query,
        [
          {
            address: {
              address_name: query,
              region_1depth_name: '서울',
              main_address_no: '27',
              sub_address_no: '1',
            },
            x: '126.89',
            y: '37.51',
          },
        ],
        '서울특별시',
        { hasNextPage: true },
      ),
    ).toBeNull();
    expect(
      matchKakaoAddress(
        query,
        [
          {
            address: {
              address_name: query,
              region_1depth_name: '부산',
              main_address_no: '27',
              sub_address_no: '1',
            },
            x: '129.0',
            y: '35.1',
          },
        ],
        '서울특별시',
      ),
    ).toBeNull();
    expect(
      matchKakaoAddress(query, [
        {
          address: {
            address_name: '서울특별시 영등포구 문래동3가',
            region_1depth_name: '서울',
            main_address_no: '',
          },
          x: '126.89',
          y: '37.51',
        },
      ]),
    ).toBeNull();
    expect(
      matchKakaoAddress(query, [
        {
          address: { address_name: query, main_address_no: '27', sub_address_no: '1' },
          x: '126.89',
          y: '37.51',
        },
        {
          address: { address_name: query, main_address_no: '27', sub_address_no: '1' },
          x: '126.88',
          y: '37.51',
        },
      ]),
    ).toBeNull();
  });
});

describe('extractAdminArea / buildKeywordCandidates', () => {
  it('시·도, 시군구, 읍·면, 동·리를 구분해 추출하고 지역 충돌을 막는다', () => {
    expect(extractAdminArea('경기도 김포시 고촌읍 신곡리 김포신곡6지구 A3BL', 'GYEONGGI')).toEqual({
      sido: '경기도',
      sigungu: '김포시',
      eupMyeon: '고촌읍',
      locality: '신곡리',
    });
    expect(extractAdminArea('경기도 김포시 고촌읍 일원', 'GYEONGGI')).toEqual({
      sido: '경기도',
      sigungu: '김포시',
      eupMyeon: '고촌읍',
    });
    expect(extractAdminArea('부산광역시 강서구 명지동 123', 'SEOUL')).toEqual({});
  });

  it('읍·면과 리의 포함 관계는 허용하고, 서로 다른 읍·면, 리, 읍·면 대 동 충돌은 차단한다', () => {
    expect(
      hasConflictingAdminArea({
        region: 'GYEONGGI',
        noticeAddress: '경기도 김포시 고촌읍 일원',
        complexes: [{ name: '고촌센트럴자이', address: '경기도 김포시 고촌읍 신곡리 1068' }],
      }),
    ).toBe(false);

    expect(
      hasConflictingAdminArea({
        region: 'GYEONGGI',
        noticeAddress: '경기도 김포시 고촌읍 일원',
        complexes: [{ name: '양촌단지', address: '경기도 김포시 양촌읍 학운리 10' }],
      }),
    ).toBe(true);

    expect(
      hasConflictingAdminArea({
        region: 'GYEONGGI',
        noticeAddress: '경기도 김포시 고촌읍 신곡리 A3BL',
        complexes: [{ name: '풍곡단지', address: '경기도 김포시 고촌읍 풍곡리 10' }],
      }),
    ).toBe(true);

    expect(
      hasConflictingAdminArea({
        region: 'GYEONGGI',
        noticeAddress: '경기도 김포시 고촌읍 일원',
        complexes: [{ name: '풍무단지', address: '경기도 김포시 풍무동 10' }],
      }),
    ).toBe(true);
  });

  it('다중 단지의 시·도·시군구·동·리가 충돌하면 단일 공고 핀 후보를 만들지 않는다', () => {
    // 동 충돌: 문래동3가 공고 + 당산동1가 단지
    const dongConflict = {
      region: 'SEOUL' as const,
      noticeAddress: '서울특별시 영등포구 문래동3가 일원',
      title: '문래 공고',
      complexes: [{ name: '당산단지', address: '서울특별시 영등포구 당산동1가 12' }],
    };
    expect(hasConflictingAdminArea(dongConflict)).toBe(true);
    expect(buildKeywordCandidates(dongConflict)).toEqual([]);

    // 시·도 충돌: 공고 region=SEOUL 인데 단지가 경기도(또는 부산) 주소
    const sidoConflict = {
      region: 'SEOUL' as const,
      noticeAddress: '서울특별시 영등포구 문래동3가 일원',
      title: '서울 공고',
      complexes: [{ name: '경기단지', address: '경기도 김포시 고촌읍 신곡리 1068' }],
    };
    expect(parseRawAdminArea('경기도 김포시 고촌읍 신곡리 1068').sido).toBe('경기도');
    expect(hasConflictingAdminArea(sidoConflict)).toBe(true);
    expect(buildKeywordCandidates(sidoConflict)).toEqual([]);

    const multiComplexInput = {
      region: 'GYEONGGI' as const,
      noticeAddress: '경기도 김포시 고촌읍 신곡리 A3BL',
      title: '통합 공고',
      complexes: [
        { name: '김포단지', address: '경기도 김포시 고촌읍 신곡리 A3BL' },
        { name: '파주단지', address: '경기도 파주시 운정동 B1BL' },
        { name: '주소미확인단지', address: null },
      ],
    };
    expect(hasConflictingSigungu(multiComplexInput)).toBe(true);
    expect(buildKeywordCandidates(multiComplexInput)).toEqual([]);

    const noticeComplexConflict = {
      region: 'SEOUL' as const,
      noticeAddress: '서울특별시 영등포구 문래동3가 27-1',
      title: '충돌 공고',
      complexes: [{ name: '강남단지', address: '서울특별시 강남구 역삼동 123-4' }],
    };
    expect(hasConflictingSigungu(noticeComplexConflict)).toBe(true);
    expect(buildKeywordCandidates(noticeComplexConflict)).toEqual([]);

    const sameSigunguInput = {
      region: 'GYEONGGI' as const,
      noticeAddress: '경기도 김포시 고촌읍 신곡리 A3BL',
      title: '고촌센트럴자이',
      complexes: [
        { name: '고촌센트럴자이', address: '경기도 김포시 고촌읍 신곡리 A3BL' },
        { name: '고촌센트럴자이 2차', address: null },
      ],
    };
    expect(hasConflictingSigungu(sameSigunguInput)).toBe(false);
    expect(buildKeywordCandidates(sameSigunguInput)).toHaveLength(2);
  });

  it('키워드 검색 후보는 최대 2건으로 제한한다', () => {
    const candidates = buildKeywordCandidates({
      region: 'SEOUL',
      noticeAddress: '서울특별시 영등포구 문래동3가 일원',
      title: '공고명',
      complexes: [
        { name: '단지하나', address: null },
        { name: '단지둘', address: null },
        { name: '단지셋', address: null },
      ],
    });
    expect(candidates).toHaveLength(2);
  });
});

describe('matchKakaoPlace', () => {
  const expected = { sido: '경기도', sigungu: '김포시', locality: '신곡리' };

  it('도로명/지번·행정구역·단지명이 모두 맞고 단일 좌표일 때만 채택한다', () => {
    expect(
      matchKakaoPlace(
        expected,
        '고촌센트럴자이',
        [
          {
            place_name: '고촌센트럴자이 아파트',
            category_name: '부동산 > 주거시설 > 아파트',
            address_name: '경기 김포시 고촌읍 신곡리 1068',
            road_address_name: '경기 김포시 고촌읍 수기로 100',
            x: '126.768',
            y: '37.601',
          },
          {
            place_name: '고촌센트럴자이 모델하우스',
            category_name: '부동산 > 모델하우스',
            address_name: '경기 김포시 고촌읍 신곡리 999',
            x: '126.770',
            y: '37.602',
          },
        ],
        { hasNextPage: false, totalCount: 2 },
      ),
    ).toEqual({ latitude: 37.601, longitude: 126.768 });
  });

  it('분양사무소·모델하우스·타 행정구역·동 중심·동명 후보·모호한 페이지 결과를 모두 거부한다', () => {
    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이 분양사무소',
          address_name: '경기 김포시 고촌읍 신곡리 1068',
          x: '126.768',
          y: '37.601',
        },
      ]),
    ).toBeNull();

    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 파주시 운정동 123',
          x: '126.75',
          y: '37.71',
        },
      ]),
    ).toBeNull();

    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 김포시 고촌읍 신곡리',
          x: '126.768',
          y: '37.601',
        },
      ]),
    ).toBeNull();

    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 김포시 고촌읍 신곡리 1068',
          x: '126.768',
          y: '37.601',
        },
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 김포시 고촌읍 신곡리 1099',
          x: '126.771',
          y: '37.604',
        },
      ]),
    ).toBeNull();

    expect(
      matchKakaoPlace(
        expected,
        '고촌센트럴자이',
        [
          {
            place_name: '고촌센트럴자이',
            address_name: '경기 김포시 고촌읍 신곡리 1068',
            x: '126.768',
            y: '37.601',
          },
        ],
        { hasNextPage: true, totalCount: 30 },
      ),
    ).toBeNull();
  });

  it('공고에 확인된 동·리가 있을 때 다른 동·리이거나 도로명만 있어 동·리를 확인할 수 없으면 거부한다', () => {
    // 다른 동·리
    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 김포시 풍무동 123',
          road_address_name: '경기 김포시 풍무로 10',
          x: '126.72',
          y: '37.60',
        },
      ]),
    ).toBeNull();

    // 지번(address_name) 없이 도로명만 있어 동·리 확인 불가
    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          road_address_name: '경기 김포시 고촌읍 수기로 100',
          x: '126.768',
          y: '37.601',
        },
      ]),
    ).toBeNull();

    // 일치 사례
    expect(
      matchKakaoPlace(expected, '고촌센트럴자이', [
        {
          place_name: '고촌센트럴자이',
          address_name: '경기 김포시 고촌읍 신곡리 1068',
          road_address_name: '경기 김포시 고촌읍 수기로 100',
          x: '126.768',
          y: '37.601',
        },
      ]),
    ).toEqual({ latitude: 37.601, longitude: 126.768 });
  });

  it.each([
    ['서울특별시 강남구 테헤란로 10 재건축구역', '서울 강남구 테헤란로 10', true],
    ['서울특별시 강남구 테헤란로10', '서울 강남구 테헤란로 10', true],
    ['서울특별시 강남구 테헤란로10', '서울 강남구 밤고개로 99', false],
    ['서울특별시 강남구 테헤란로10일원', '서울 강남구 밤고개로 99', false],
    ['서울특별시 강남구 테헤란로10 재건축구역', '서울 강남구 밤고개로 99', false],
    ['서울특별시 강남구 테헤란로10 재건축구역', '서울 강남구 테헤란로 10', true],
    ['서울특별시 강남구 테헤란로 10', '서울 강남구 테헤란로 10-1', false],
    ['서울특별시 강남구 테헤란로 10 재건축구역', '서울 강남구 테헤란로 1', false],
    ['서울특별시 강남구 테헤란로 10 재건축구역', '서울 강남구 테헤란로 100', false],
    ['서울특별시 강남구 테헤란로 10', '', false],
    ['서울특별시 강남구 역삼동 700', '서울 강남구 밤고개로 99', true],
  ])('도로명 공고 %s에 장소 도로명 %s → 채택 %s', (noticeAddress, road, accepted) => {
    const [candidate] = buildKeywordCandidates({
      region: 'SEOUL',
      noticeAddress,
      complexes: [{ name: '테스트단지', address: null }],
    });
    const matched = matchKakaoPlace(candidate!.admin, candidate!.candidateName, [
      {
        place_name: '테스트단지',
        address_name: '서울 강남구 역삼동 700',
        road_address_name: road,
        x: '127.03',
        y: '37.49',
      },
    ]);
    expect(matched).toEqual(accepted ? { latitude: 37.49, longitude: 127.03 } : null);
  });
});

describe('listsSeveralPlaces (백엔드 NoticeAddressTest와 같은 사례)', () => {
  it.each([
    ['서울특별시 강남구 테헤란로 10 및 밤고개로 99', true],
    ['서울특별시 강남구 테헤란로 10 A1블록 B5블록', true],
    ['경기도 수원시 권선구 금곡동, 당수동 일원', true],
    ['경기도 하남시 감일동 A1·A2블록', true],
    ['경기도 의정부시 고산동 536번지 일원, 고산동 698번지 일원 의정부법조타운 공공주택지구', true],
    ['경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S1블록, S3블록', true],
    ['감일 9단지 B5블록 10단지 B5블록', true],
    ['감일 1단지, B2블록', true],
    ['감일 9단지 B5블록 9단지B5블록', false],
    ['시흥목감12단지A4블록', false],
    ['서울특별시 강북구 수유동 4.19로 114', false],
    ['경기도 김포시 고촌읍 신곡리 김포신곡6지구 A3BL', false],
  ])('%s → %s', (address, expected) => {
    expect(listsSeveralPlaces(address)).toBe(expected);
  });

  it.each([
    '서울특별시 강남구 테헤란로 10 및 밤고개로 99',
    '서울특별시 강남구 테헤란로 10 A1블록 B5블록',
  ])('여러 곳을 적은 주소는 단지명으로도 찾지 않는다: %s', (address) => {
    const byName = { region: 'SEOUL' as const, complexes: [{ name: '테스트단지', address: null }] };
    expect(buildKeywordCandidates({ ...byName, noticeAddress: address, title: '공고명' })).toEqual(
      [],
    );
    expect(
      buildKeywordCandidates({ region: 'SEOUL', complexes: [{ name: '테스트단지', address }] }),
    ).toEqual([]);
  });

  it('단지 이름이 블록을 여럿 나열하면 그 단지는 이름으로 찾지 않는다', () => {
    expect(
      buildKeywordCandidates({
        region: 'GYEONGGI',
        noticeAddress: '경기도 하남시 감일동',
        complexes: [{ name: '감일 A1블록 A4블록', address: null }],
      }),
    ).toEqual([]);
  });
});
