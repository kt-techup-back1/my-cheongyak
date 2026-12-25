import { describe, expect, it } from 'vitest';
import { matchNoticeLocation, normalizeNoticeAddress } from './notice-location';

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
    expect(
      normalizeNoticeAddress('경기도 화성시 봉담읍 동화리 123-4번지 일원(동화지구 A-1BL)'),
    ).toBe('경기도 화성시 봉담읍 동화리 123-4');
  });

  it('지번이나 건물번호가 없는 지구·블록 주소는 임의로 동·시군구 중심으로 축약하지 않는다', () => {
    expect(
      normalizeNoticeAddress('경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL'),
    ).toBe('경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL');
    expect(normalizeNoticeAddress('경기도 화성시 동탄2신도시 A104BL')).toBe(
      '경기도 화성시 동탄2신도시 A104BL',
    );
    expect(normalizeNoticeAddress('서울특별시 영등포구 문래동3가 일원')).toBe(
      '서울특별시 영등포구 문래동3가',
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

  it('공고의 시·도와 다른 행정구역 결과는 거부한다', () => {
    const query = '서울특별시 강서구 화곡동 123-4';
    expect(
      matchNoticeLocation(
        query,
        [
          {
            jibunAddress: query,
            addressElements: [{ types: ['SIDO'], longName: '부산광역시' }],
            x: '128.9',
            y: '35.1',
          },
        ],
        '서울특별시',
      ),
    ).toBeNull();
  });

  it('동 중심만 반환하거나 좌표가 여러 개·누락이면 핀을 표시하지 않는다', () => {
    const query = '서울특별시 영등포구 문래동3가 27-1';
    expect(
      matchNoticeLocation(query, [
        { jibunAddress: '서울특별시 영등포구 문래동3가', x: '126.89', y: '37.51' },
      ]),
    ).toBeNull();
    expect(
      matchNoticeLocation(query, [
        { jibunAddress: query, x: '126.89', y: '37.51' },
        { jibunAddress: query, x: '126.88', y: '37.51' },
      ]),
    ).toBeNull();
    expect(matchNoticeLocation(query, [{ jibunAddress: query, x: '', y: '' }])).toBeNull();
  });
});
