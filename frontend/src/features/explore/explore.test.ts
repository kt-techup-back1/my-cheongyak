import { expect, it } from 'vitest';
import type { AnnouncementSummary, MatchItem } from '../../shared/api/types';
import { filterNotices, listRegion, serverRegion } from './filter-notices';
import { analysisPath, facilityText } from './match-text';
import { recommendationFilter } from './recommendation-filter';
import { regionSummaryAllowed } from './region-summary';
import type { NoticeSearch } from './search';

const search: NoticeSearch = {
  query: '',
  region: [],
  supply: [],
  group: 'all',
  view: 'list',
  order: 'server',
};
const notice = (id: string, title: string, region: 'SEOUL' | 'GYEONGGI' = 'SEOUL') =>
  ({ id, title, region, supplyTypes: ['GENERAL'] }) as AnnouncementSummary;
const matchItem = (change: Partial<MatchItem> = {}) =>
  ({
    id: '1024',
    candidateBases: [
      {
        applicantRole: 'SELF',
        supplyId: '2050',
        housingModelId: '3101',
        basisStatus: 'NEEDS_REVIEW',
      },
    ],
    ...change,
  }) as MatchItem;

it('한 시·도만 골랐을 때만 서버 조건으로 보낸다', () => {
  expect(serverRegion(['서울'])).toBe('SEOUL');
  expect(serverRegion(['경기'])).toBe('GYEONGGI');
  expect(serverRegion(['서울', '경기'])).toBeUndefined();
  expect(serverRegion([])).toBeUndefined();
});

it('공개 목록은 지금 쪽의 공고를 검색어·필터로 거르고 이름순으로 정렬한다', () => {
  const items = [
    notice('1', '나 공고'),
    notice('2', '가 공고'),
    notice('3', '다 공고', 'GYEONGGI'),
  ];
  const ids = (change: Partial<NoticeSearch>) =>
    filterNotices(items, { ...search, ...change }).map(({ id }) => id);
  expect(ids({ order: 'name' })).toEqual(['2', '1', '3']);
  // 지역으로 찾은 검색어는 서버가 이미 걸렀으므로 공고명과 비교하지 않습니다.
  for (const query of [' 경기 ', '경기도', '서울시', '서울특별시']) {
    expect(ids({ query })).toEqual(['1', '2', '3']);
  }
  expect(ids({ query: '나 공고' })).toEqual(['1']);
  expect(ids({ supply: ['일반공급'] })).toEqual(['1', '2', '3']);
  expect(ids({ supply: ['신혼부부'] })).toEqual([]);
  expect(
    filterNotices([notice('4', '구리갈매역세권 S-1블록'), notice('5', '힐스테이트 A31BL')], {
      ...search,
      query: 's-1',
    }).map(({ id }) => id),
  ).toEqual(['4']);
  expect(
    filterNotices([notice('4', '구리갈매역세권 S-1블록'), notice('5', '힐스테이트 A31BL')], {
      ...search,
      query: 'a31bl',
    }).map(({ id }) => id),
  ).toEqual(['5']);
});

it('탭과 필터를 추천 조건으로 바꾸고, 고르지 않은 조건은 보내지 않는다', () => {
  expect(recommendationFilter(search, '')).toEqual({ scope: 'ALL' });
  expect(
    recommendationFilter(
      { ...search, group: 'candidate', region: ['경기'], supply: ['신혼부부'] },
      ' 문래 ',
    ),
  ).toEqual({ scope: 'CANDIDATE', keyword: '문래', region: 'GYEONGGI', supplyType: 'NEWLYWED' });
  expect(recommendationFilter({ ...search, group: 'excluded' }, '').scope).toBe('EXCLUDED');
  expect(recommendationFilter({ ...search, group: 'closed' }, '').scope).toBe('CLOSED');
  // 지금은 두 시·도가 전부라 모두 고르면 조건이 없는 것과 같습니다.
  expect(recommendationFilter({ ...search, region: ['서울', '경기'] }, '')).toEqual({
    scope: 'ALL',
  });
});

it('시·도 이름만 검색하면 지역으로 찾고, 지역을 이미 골랐다면 검색어로 둔다', () => {
  expect(recommendationFilter(search, '서울')).toEqual({ scope: 'ALL', region: 'SEOUL' });
  for (const name of ['서울시', '서울특별시', ' 서울 ']) {
    expect(listRegion({ ...search, query: name })).toBe('SEOUL');
  }
  expect(listRegion({ ...search, query: '경기도' })).toBe('GYEONGGI');
  expect(listRegion({ ...search, query: '서울 아파트' })).toBeUndefined();
  expect(listRegion({ ...search, query: 'constructor' })).toBeUndefined();
  expect(listRegion({ ...search, region: ['경기'], query: '서울' })).toBe('GYEONGGI');
  expect(recommendationFilter({ ...search, region: ['경기'] }, '서울')).toEqual({
    scope: 'ALL',
    region: 'GYEONGGI',
    keyword: '서울',
  });
});

it('시설을 확인하지 못한 것과 시설이 없는 것을 구분한다', () => {
  const text = (livingEnvironmentStatus: string | null) =>
    facilityText(matchItem({ livingEnvironmentStatus } as never));
  for (const status of [
    'NOT_EVALUATED',
    'LOCATION_UNCONFIRMED',
    'ROUTE_FAILED',
    'QUOTA_PARTIAL',
    null,
  ]) {
    expect(text(status)).not.toMatch(/없/);
  }
  expect(text('NOT_MET')).toMatch(/10분 안에 .*없/);
  expect(
    facilityText(
      matchItem({
        livingEnvironmentStatus: 'MET',
        matchedFacilityCount: 2,
        averageWalkingSeconds: 390,
      }),
    ),
  ).toBe('선호 시설 2종 도보 10분 이내 · 평균 약 7분');
});

it('충족한 근거의 명의·공급·주택형으로 분석 화면을 연다', () => {
  const [basis] = matchItem().candidateBases!;
  expect(analysisPath(matchItem())).toBe('/analysis/1024/2050/3101');
  expect(
    analysisPath(
      matchItem({
        candidateBases: [
          basis!,
          {
            ...basis!,
            applicantRole: 'SPOUSE',
            supplyId: '2051',
            housingModelId: null,
            basisStatus: 'ELIGIBLE',
          },
        ],
      }),
    ),
  ).toBe('/analysis/1024/2051?applicant=SPOUSE');
  expect(analysisPath(matchItem({ candidateBases: [] }))).toBe('/analysis/1024');
});

it('지역 말풍선은 공개 목록이고 지역 외 필터가 없을 때만 보인다', () => {
  expect(regionSummaryAllowed('no-answers', search)).toBe(true);
  expect(regionSummaryAllowed('no-answers', { ...search, region: ['서울'] })).toBe(true);
  expect(regionSummaryAllowed('no-answers', { ...search, query: '문래' })).toBe(false);
  expect(regionSummaryAllowed('no-answers', { ...search, supply: ['일반공급'] })).toBe(false);
  expect(regionSummaryAllowed('no-answers', { ...search, group: 'closed' })).toBe(true);
  expect(regionSummaryAllowed('no-answers', { ...search, query: '  ' })).toBe(true);
  expect(regionSummaryAllowed('personal', search)).toBe(false);
  expect(regionSummaryAllowed('checking', search)).toBe(false);
});
