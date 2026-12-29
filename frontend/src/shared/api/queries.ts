import { queryOptions } from '@tanstack/react-query';
import { toProfile } from '../domain/guest-answers';
import { request } from './client';
import { isMissingDraft } from './errors';
import type { AnnouncementPage, DiscoveryPage, DiscoveryQuery, Interest, Profile } from './types';

export type Region = 'SEOUL' | 'GYEONGGI';

function isNoticePage<T extends AnnouncementPage | DiscoveryPage>(
  data: T | null | undefined,
  page: number,
): data is T {
  return (
    Array.isArray(data?.items) &&
    data.page === page &&
    Number.isInteger(data.size) &&
    data.size >= 1 &&
    Number.isSafeInteger(data.totalElements) &&
    data.totalElements >= 0 &&
    data.items.every(
      (item) =>
        typeof item?.id === 'string' &&
        /^[1-9]\d{0,18}$/.test(item.id) &&
        typeof item.title === 'string' &&
        ['SEOUL', 'GYEONGGI'].includes(item.region) &&
        Array.isArray(item.supplyTypes),
    )
  );
}

/** 조회지만 조건을 본문에 담아 보냅니다. 요청 한도가 작으므로 조건이 확정된 뒤에만 부르세요. */
export async function fetchRecommendations(
  query: DiscoveryQuery & { page: number },
  signal: AbortSignal,
): Promise<DiscoveryPage> {
  const data = await request('recommendations', { body: query, signal });
  if (
    !isNoticePage(data, query.page) ||
    !data.items.every(({ confirmationItems }) => Array.isArray(confirmationItems))
  ) {
    throw new Error('맞춤 추천 응답 형식이 다릅니다.');
  }
  return data;
}

export const mapSummaryQuery = queryOptions({
  queryKey: ['notice-map-summary'],
  queryFn: async ({ signal }) => {
    const data = await request('mapSummary', { signal });
    const counted = data?.regions?.every(
      (item) =>
        ['SEOUL', 'GYEONGGI'].includes(item?.region) &&
        [item.openCount, item.upcomingCount, item.closingSoonCount].every(
          (count) => Number.isSafeInteger(count) && count >= 0,
        ),
    );
    if (!data || !counted) throw new Error('지역별 공고 수 응답 형식이 다릅니다.');
    return data;
  },
});

/** attempt는 같은 조건을 다시 조회할 때 올립니다. */
export const noticeListQuery = (filter: { region?: Region; page: number; attempt: number }) =>
  queryOptions({
    queryKey: ['notices', filter],
    queryFn: async ({ signal }) => {
      const { region, page } = filter;
      const data = await request('list', { query: { region, page, size: 20 }, signal });
      if (!isNoticePage(data, page)) throw new Error('공고 목록 응답 형식이 다릅니다.');
      return data;
    },
  });

export async function fetchNoticeDetail(id: string, signal: AbortSignal) {
  const data = await request('detail', { params: { announcementId: id }, signal });
  if (
    data?.id !== id.replace(/^0+(?=\d)/, '') ||
    typeof data.title !== 'string' ||
    !Array.isArray(data.complexes) ||
    !Array.isArray(data.schedules) ||
    !Array.isArray(data.supplies)
  ) {
    throw new Error('공고 응답 형식이 다릅니다.');
  }
  return data;
}

export const noticeDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['notice', id],
    queryFn: ({ signal }) => fetchNoticeDetail(id, signal),
  });

export const draftQuery = () =>
  queryOptions({
    queryKey: ['guest-draft'],
    queryFn: ({ signal }) => request('draft', { signal }),
  });

/** 비회원 답변을 회원 청약 정보와 같은 모양으로 읽습니다. 저장한 답변이 없으면 빈 정보입니다. */
export const guestProfileQuery = () =>
  queryOptions({
    queryKey: ['guest-draft', 'profile'],
    queryFn: async ({ signal }): Promise<Profile> => {
      try {
        return toProfile((await request('draft', { signal })).answers);
      } catch (error) {
        if (isMissingDraft(error)) return {};
        throw error;
      }
    },
  });

export const profileQuery = () =>
  queryOptions({
    queryKey: ['profile'],
    queryFn: ({ signal }) => request('profile', { signal }),
  });

export const preferencesQuery = () =>
  queryOptions({
    queryKey: ['preferences'],
    queryFn: ({ signal }) => request('preferences', { signal }),
  });

export type InterestView = 'BOOKMARKED' | 'APPLICATIONS';

export const interestPageQuery = (view: InterestView, page: number) =>
  queryOptions({
    queryKey: ['interests', view, page],
    queryFn: ({ signal }) => request('interests', { query: { view, page, size: 10 }, signal }),
  });

/** 한 건만 조회하는 API가 없어 두 목록에서 찾습니다. 어느 목록에도 없으면 null입니다. */
async function findInterest(id: string, signal: AbortSignal): Promise<Interest | null> {
  const size = 50;
  for (const view of ['BOOKMARKED', 'APPLICATIONS'] as const) {
    for (let page = 0, total = 1; page * size < total; page += 1) {
      const result = await request('interests', { query: { view, page, size }, signal });
      const found = result.items.find(({ announcementId }) => announcementId === id);
      if (found) return found;
      total = result.totalElements;
    }
  }
  return null;
}

export const interestQuery = (id: string) =>
  queryOptions({
    queryKey: ['interest', id],
    queryFn: ({ signal }) => findInterest(id, signal),
  });

export const facilitiesQuery = (announcementId: string, complexId: string) =>
  queryOptions({
    queryKey: ['facilities', announcementId, complexId],
    queryFn: ({ signal }) =>
      request('facilities', { params: { announcementId, complexId }, signal }),
  });
