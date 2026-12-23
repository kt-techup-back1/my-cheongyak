import { afterEach, expect, it, vi } from 'vitest';
import type { AnnouncementSummary, EligibilityResult } from '../../shared/api/types';
import { classifyNotices, summarizeEligibility, type NoticeEligibility } from './classify-notices';
import { filterNotices, serverRegion } from './filter-notices';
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
const result = (...statuses: string[]) =>
  ({ checks: statuses.map((status) => ({ status })) }) as EligibilityResult;

afterEach(() => vi.unstubAllGlobals());

it('한 시·도만 골랐을 때만 서버 조건으로 보낸다', () => {
  expect(serverRegion(['서울'])).toBe('SEOUL');
  expect(serverRegion(['경기'])).toBe('GYEONGGI');
  expect(serverRegion(['서울', '경기'])).toBeUndefined();
  expect(serverRegion([])).toBeUndefined();
});

it('서버 공고를 검색어·분류로 거르고 이름순으로 정렬한다', () => {
  const items = [
    notice('1', '나 공고'),
    notice('2', '가 공고'),
    notice('3', '다 공고', 'GYEONGGI'),
  ];
  const ids = (
    change: Partial<NoticeSearch>,
    eligibility = null as Map<string, NoticeEligibility> | null,
  ) => filterNotices(items, { ...search, ...change }, eligibility).map(({ id }) => id);
  expect(ids({ order: 'name' })).toEqual(['2', '1', '3']);
  expect(ids({ query: ' 경기 ' })).toEqual(['3']);
  expect(ids({ supply: ['일반공급'] })).toEqual(['1', '2', '3']);
  expect(ids({ supply: ['신혼부부'] })).toEqual([]);
  expect(ids({ group: 'candidate' }, new Map([['1', { bucket: 'candidate', label: '' }]]))).toEqual(
    ['1'],
  );
});

it('서버가 판정한 조건 수로만 묶는다', () => {
  expect(summarizeEligibility(result('MET', 'NOT_MET'))).toMatchObject({
    bucket: 'excluded',
    label: '미충족 1건',
  });
  expect(summarizeEligibility(result('MET', 'NOT_ANSWERED'))).toMatchObject({
    bucket: 'candidate',
  });
  expect(summarizeEligibility(result())).toMatchObject({ bucket: 'review' });
});

it('순위·가점 조건만 미충족이면 제외하지 않고, 확정된 종합 결과를 그대로 따른다', () => {
  const summarize = (status: string, ...checks: [scope: string, status: string][]) =>
    summarizeEligibility({
      status,
      checks: checks.map(([scope, value]) => ({ scope, status: value })),
    } as EligibilityResult);
  expect(
    summarize('NEEDS_REVIEW', ['APPLICATION', 'MET'], ['RANK', 'NOT_MET'], ['SCORE', 'NOT_MET']),
  ).toMatchObject({ bucket: 'candidate', label: '충족 1건 · 확인 필요' });
  expect(summarize('MET', ['APPLICATION', 'MET'])).toMatchObject({
    bucket: 'candidate',
    label: '신청 자격 충족',
  });
});

it('지역 우선순위는 분류와 건수에 넣지 않고 배지로만 알린다', () => {
  const summarize = (application: string, priority: string) =>
    summarizeEligibility({
      priorityGroup: 'METROPOLITAN_OTHER',
      checks: [
        { scope: 'APPLICATION', status: application },
        { scope: 'REGIONAL_PRIORITY', status: priority },
      ],
    } as EligibilityResult);
  const priority = '수도권 기타지역';
  expect(summarize('MET', 'NOT_MET')).toEqual({
    bucket: 'candidate',
    label: '충족 1건 · 확인 필요',
    priority,
  });
  expect(summarize('NOT_MET', 'NOT_MET')).toEqual({
    bucket: 'excluded',
    label: '미충족 1건',
    priority,
  });
  expect(summarize('NOT_ANSWERED', 'MET')).toMatchObject({ bucket: 'review' });
});

it('네 건씩만 분석하고, 한 공고의 실패가 나머지를 막지 않는다', async () => {
  let running = 0;
  let peak = 0;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (path: string) => {
      peak = Math.max(peak, (running += 1));
      await new Promise((resolve) => setTimeout(resolve, 1));
      running -= 1;
      if (path.endsWith('/announcements/3')) return Response.json({}, { status: 502 });
      return Response.json(
        path.endsWith('/eligibility')
          ? { checks: [{ status: 'MET' }] }
          : { supplies: [{ id: '1', type: 'GENERAL' }] },
      );
    }),
  );
  const found = new Map<string, NoticeEligibility>();
  const items = Array.from({ length: 9 }, (_, index) => notice(String(index + 1), '공고'));
  await classifyNotices(items, new AbortController().signal, (id, info) => found.set(id, info));
  expect(peak).toBe(4);
  expect(found.size).toBe(9);
  expect(found.get('3')?.label).toBe('분석 실패');
  expect(found.get('4')?.bucket).toBe('candidate');
});

it('저장한 답변이 사라지면 분석을 멈춘다', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn((path: string) =>
      Promise.resolve(
        path.endsWith('/eligibility')
          ? Response.json({ code: 'GUEST_DRAFT_NOT_FOUND' }, { status: 404 })
          : Response.json({ supplies: [{ id: '1', type: 'GENERAL' }] }),
      ),
    ),
  );
  const items = Array.from({ length: 20 }, (_, index) => notice(String(index + 1), '공고'));
  await expect(classifyNotices(items, new AbortController().signal, vi.fn())).rejects.toMatchObject(
    {
      code: 'GUEST_DRAFT_NOT_FOUND',
    },
  );
  expect(vi.mocked(fetch).mock.calls.length).toBeLessThan(20);
});
