import { afterEach, expect, it, vi } from 'vitest';
import type { AnnouncementSummary, EligibilityResult } from '../../shared/api/types';
import { examples } from '../../shared/samples/examples';
import { classifyNotices, summarizeEligibility, type NoticeEligibility } from './classify-notices';
import { filterExamples, filterNotices, serverRegion } from './filter-notices';
import type { NoticeSearch } from './search';

const search: NoticeSearch = {
  query: '',
  region: [],
  kind: [],
  housing: [],
  supply: [],
  minimumAreaM2: null,
  day: '',
  group: 'all',
  view: 'list',
  order: 'sample',
};
const notice = (id: string, title: string, region: 'SEOUL' | 'GYEONGGI' = 'SEOUL') =>
  ({ id, title, region, supplyTypes: ['GENERAL'] }) as AnnouncementSummary;
const result = (...statuses: string[]) =>
  ({ checks: statuses.map((status) => ({ status })) }) as EligibilityResult;

afterEach(() => vi.unstubAllGlobals());

it('고른 지역이 한 시·도일 때만 서버 조건으로 보낸다', () => {
  expect(serverRegion(['서울 도봉구', '서울 강동구'])).toBe('SEOUL');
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
  expect(ids({ group: 'candidate' }, new Map([['1', { bucket: 'candidate', label: '' }]]))).toEqual(
    ['1'],
  );
});

it('평을 ㎡로 바꾼 오차가 있어도 같은 면적을 찾고, 분류할 수 없는 예시는 후보로 보여주지 않는다', () => {
  const query = '창동';
  expect(
    filterExamples(examples, { ...search, query, minimumAreaM2: 17.8475 / 0.3025 }),
  ).toHaveLength(1);
  expect(filterExamples(examples, { ...search, query, minimumAreaM2: 59.01 })).toHaveLength(0);
  expect(filterExamples(examples, { ...search, group: 'candidate' })).toEqual([]);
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
