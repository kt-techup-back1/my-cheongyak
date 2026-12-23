import { expect, it } from 'vitest';
import { matchNoticeLocation, normalizeNoticeAddress } from './notice-location';

it('공고 지번의 접미사와 지역 약칭을 정리해 같은 주소에 핀을 찍는다', () => {
  const query = normalizeNoticeAddress(' 서울  영등포구 문래동3가 27-1번지 일원 ');
  expect(query).toBe('서울특별시 영등포구 문래동3가 27-1');
  expect(matchNoticeLocation(query, [{ jibunAddress: query, x: '126.89', y: '37.51' }])).toEqual({
    latitude: 37.51,
    longitude: 126.89,
  });
});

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
