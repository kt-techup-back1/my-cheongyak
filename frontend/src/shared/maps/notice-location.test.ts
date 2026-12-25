import { describe, expect, it } from 'vitest';
import {
  buildFallbackQueries,
  cleanFallbackName,
  extractAdminArea,
  matchFallbackLocation,
  matchNoticeLocation,
  normalizeNoticeAddress,
} from './notice-location';

describe('normalizeNoticeAddress', () => {
  it('공고 지번의 접미사·필지·괄호·지역 약칭을 정리한다', () => {
    expect(normalizeNoticeAddress(' 서울  영등포구 문래동3가 27-1번지 일원 ')).toBe(
      '서울특별시 영등포구 문래동3가 27-1',
    );
    expect(
      normalizeNoticeAddress('서울시 동대문구 청량리동 199번지 외 3필지 일원 (청량리 롯데캐슬)'),
    ).toBe('서울특별시 동대문구 청량리동 199');
    expect(normalizeNoticeAddress('경기 수원시 영통구 원천동 123 - 4번지 등 2필지')).toBe(
      '경기도 수원시 영통구 원천동 123-4',
    );
  });
});

describe('matchNoticeLocation', () => {
  it('건물명이 붙은 도로명은 허용하고 다른 건물 번호는 제외한다', () => {
    const query = '경기도 성남시 분당구 불정로 6';
    expect(
      matchNoticeLocation(query, [
        { roadAddress: `${query}6`, x: '127.1', y: '37.4' },
        { roadAddress: `${query} NAVER그린팩토리`, x: '127.104', y: '37.36' },
      ]),
    ).toEqual({ latitude: 37.36, longitude: 127.104 });
  });

  it('좌표가 여러 개이거나 없으면 핀을 표시하지 않는다', () => {
    const query = '서울특별시 영등포구 문래동3가 27-1';
    expect(
      matchNoticeLocation(query, [
        { jibunAddress: query, x: '126.89', y: '37.51' },
        { jibunAddress: query, x: '126.88', y: '37.51' },
      ]),
    ).toBeNull();
    expect(matchNoticeLocation(query, [{ jibunAddress: query, x: '', y: '' }])).toBeNull();
  });
});

describe('extractAdminArea / buildFallbackQueries', () => {
  it('서울 구와 경기도 시·시군구를 추출하고, 시·도가 공고 지역과 다르면 거부한다', () => {
    expect(extractAdminArea('서울시 영등포구 문래동3가 27-1', 'SEOUL')).toEqual({
      sido: '서울특별시',
      sigungu: '영등포구',
    });
    expect(extractAdminArea('경기도 김포시 고촌읍 신곡리 김포신곡6지구 A3BL', 'GYEONGGI')).toEqual({
      sido: '경기도',
      sigungu: '김포시',
    });
    expect(extractAdminArea('경기도 수원시 영통구 원천동 123', 'GYEONGGI')).toEqual({
      sido: '경기도',
      sigungu: '수원시 영통구',
    });
    expect(extractAdminArea('부산광역시 강서구 명지동 123', 'SEOUL')).toEqual({});
  });

  it('단지명과 공고명에서 보일러플레이트를 덜어 `{ 시군구 } { 이름 }` 보조 검색어를 만든다', () => {
    expect(cleanFallbackName('고촌센트럴자이 무순위(사후) 입주자모집공고')).toBe('고촌센트럴자이');
    expect(
      buildFallbackQueries({
        region: 'GYEONGGI',
        addresses: ['경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL'],
        complexNames: ['고촌센트럴자이'],
        title: '고촌센트럴자이 무순위(사후) 입주자모집공고',
      }),
    ).toEqual({
      admin: { sido: '경기도', sigungu: '김포시' },
      queries: [{ query: '김포시 고촌센트럴자이', candidateName: '고촌센트럴자이' }],
    });
  });

  it('시군구를 알 수 없으면 보조 검색어를 만들지 않는다', () => {
    expect(
      buildFallbackQueries({
        region: 'SEOUL',
        addresses: ['서울특별시'],
        title: '어딘가 아파트',
      }),
    ).toEqual({ admin: null, queries: [] });
  });
});

describe('matchFallbackLocation', () => {
  const expected = { sido: '경기도', sigungu: '김포시' };

  it('시·도와 시군구가 일치하고 구체적 지번·건물번호가 있는 단일 결과만 채택한다', () => {
    expect(
      matchFallbackLocation(
        expected,
        [{ jibunAddress: '경기도 김포시 고촌읍 신곡리 1068', x: '126.768', y: '37.601' }],
        '고촌센트럴자이',
      ),
    ).toEqual({ latitude: 37.601, longitude: 126.768 });
  });

  it('다른 행정구역 결과는 거부한다', () => {
    expect(
      matchFallbackLocation(
        { sido: '서울특별시', sigungu: '강서구' },
        [{ jibunAddress: '부산광역시 강서구 명지동 1234', x: '128.9', y: '35.1' }],
        '강서 아파트',
      ),
    ).toBeNull();
    expect(
      matchFallbackLocation(
        expected,
        [{ jibunAddress: '경기도 파주시 운정동 123-4', x: '126.75', y: '37.71' }],
        '고촌센트럴자이',
      ),
    ).toBeNull();
  });

  it('동·리·시군구 중심처럼 구체적 번호가 없는 좌표와 시청·구청 등 행정기관 좌표는 거부한다', () => {
    expect(
      matchFallbackLocation(
        expected,
        [{ jibunAddress: '경기도 김포시 고촌읍 신곡리', x: '126.768', y: '37.601' }],
        '고촌센트럴자이',
      ),
    ).toBeNull();
    expect(
      matchFallbackLocation(
        expected,
        [{ roadAddress: '경기도 김포시 사우중로 1 김포시청', x: '126.715', y: '37.615' }],
        '고촌센트럴자이',
      ),
    ).toBeNull();
    expect(
      matchFallbackLocation(
        expected,
        [
          {
            jibunAddress: '경기도 김포시 고촌읍 신곡리',
            addressElements: [
              { types: ['SIDO'], longName: '경기도' },
              { types: ['SIGUGUN'], longName: '김포시' },
              { types: ['DONGMYUN'], longName: '고촌읍' },
            ],
            x: '126.768',
            y: '37.601',
          },
        ],
        '고촌센트럴자이',
      ),
    ).toBeNull();
  });

  it('서로 다른 좌표가 여러 개 반환되는 모호한 결과는 거부한다', () => {
    expect(
      matchFallbackLocation(
        expected,
        [
          { jibunAddress: '경기도 김포시 고촌읍 신곡리 1068', x: '126.768', y: '37.601' },
          { jibunAddress: '경기도 김포시 고촌읍 신곡리 1099', x: '126.771', y: '37.604' },
        ],
        '고촌센트럴자이',
      ),
    ).toBeNull();
  });
});
