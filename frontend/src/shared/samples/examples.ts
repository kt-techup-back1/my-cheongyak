/**
 * UI 프로토타입의 가상 공고입니다. 실제 공고 번호와 연결하지 않으며, 화면에 항상 예시라고 표시합니다.
 * 서버 오류를 대신하는 Mock(src/mocks)이 아니라 아직 연결하지 않은 일정 화면과 501 응답의 안내용 표본입니다.
 */
export interface ExampleNotice {
  id: number;
  name: string;
  area: string;
  kind: '본청약' | '임대 모집' | '잔여세대';
  supply: string[];
  /** 전용면적(㎡) */
  size: number;
  /** 가격 또는 보증금, 월 임대료(만 원) */
  price: number | null;
  rent?: number | null;
  /** 2026년 12월의 날짜 */
  start: number;
  end: number;
  result: number;
  contract: number | null;
  /** facilityNames 순서의 도보 시간(분) */
  walk: (number | null)[];
  /** housingTypes의 순번 */
  type: number;
}

export const examples: ExampleNotice[] = [
  {
    id: 1,
    name: '창동 리버뷰 아파트',
    area: '서울 도봉구',
    kind: '본청약',
    supply: ['일반공급', '특별공급'],
    size: 59,
    price: 60000,
    start: 7,
    end: 9,
    result: 15,
    contract: 28,
    walk: [4, 2, 3, 6, 8, 6, 9, 7, 5, 11],
    type: 0,
  },
  {
    id: 2,
    name: '고덕 그린포레 행복주택',
    area: '서울 강동구',
    kind: '임대 모집',
    supply: ['청년', '신혼부부'],
    size: 36,
    price: 6800,
    rent: 26,
    start: 8,
    end: 12,
    result: 22,
    contract: 29,
    walk: [7, 3, 2, 8, 14, 9, 6, 8, 11, 4],
    type: 3,
  },
  {
    id: 3,
    name: '별내 센트럴 공공분양',
    area: '경기 남양주시',
    kind: '본청약',
    supply: ['일반공급', '특별공급'],
    size: 74,
    price: 48000,
    start: 10,
    end: 14,
    result: 23,
    contract: 30,
    walk: [9, 4, 4, 7, 9, 10, 8, 6, 7, 5],
    type: 1,
  },
  {
    id: 4,
    name: '은평 포레스트 잔여세대',
    area: '서울 은평구',
    kind: '잔여세대',
    supply: ['무순위'],
    size: 84,
    price: 78000,
    start: 5,
    end: 6,
    result: 11,
    contract: 17,
    walk: [3, 2, 5, 7, 13, 5, 4, 7, 9, 8],
    type: 2,
  },
  {
    id: 5,
    name: '다산 청년 매입임대',
    area: '경기 남양주시',
    kind: '임대 모집',
    supply: ['청년'],
    size: 28,
    price: 1200,
    rent: 19,
    start: 1,
    end: 2,
    result: 18,
    contract: 27,
    walk: [null, 4, 2, 5, 16, 8, 12, 15, 9, 7],
    type: 5,
  },
  {
    id: 6,
    name: '마곡 스테이 오피스텔',
    area: '서울 강서구',
    kind: '본청약',
    supply: ['일반공급'],
    size: 46,
    price: 32000,
    start: 12,
    end: 13,
    result: 19,
    contract: 26,
    walk: [5, 2, 1, 6, 10, 4, 12, 14, 3, 9],
    type: 6,
  },
  {
    id: 7,
    name: '수원 한빛 국민임대',
    area: '경기 수원시',
    kind: '임대 모집',
    supply: ['일반공급'],
    size: 46,
    price: 3400,
    rent: 22,
    start: 15,
    end: 17,
    result: 27,
    contract: 31,
    walk: [null, 5, 4, 7, 12, 9, 6, 6, 11, 3],
    type: 4,
  },
  {
    id: 8,
    name: '경기 청년 전세임대 모집',
    area: '경기 수원시',
    kind: '임대 모집',
    supply: ['청년'],
    size: 0,
    price: null,
    rent: null,
    start: 9,
    end: 20,
    result: 29,
    contract: null,
    walk: [null, null, null, null, null, null, null, null, null, null],
    type: 7,
  },
];

export const facilityNames = [
  '지하철역',
  '버스정류장',
  '편의점',
  '마트·슈퍼마켓',
  '대형마트',
  '의료시설',
  '어린이집·유치원',
  '초등학교',
  '헬스장',
  '공원',
];
export const housingTypes = [
  '민영 아파트',
  '공공분양',
  '잔여세대',
  '행복주택',
  '국민임대',
  '매입임대',
  '오피스텔',
  '전세임대',
];

export const sampleMonth = { year: 2026, month: 12 };
export const sampleEventTypes = [
  { key: 'start', label: '접수 시작', short: '접수' },
  { key: 'end', label: '접수 마감', short: '마감' },
  { key: 'result', label: '당첨 발표', short: '발표' },
  { key: 'contract', label: '계약', short: '계약' },
] as const;

export type SampleEventKey = (typeof sampleEventTypes)[number]['key'];
export interface SampleEvent {
  key: SampleEventKey;
  label: string;
  item: ExampleNotice;
  day: number;
}

export const sampleEvents: SampleEvent[] = examples.flatMap((item) =>
  sampleEventTypes.flatMap(({ key, label }) => {
    const day = item[key];
    return day == null ? [] : [{ key, label, item, day }];
  }),
);
