import { queryOptions } from '@tanstack/react-query';
import { request } from './client';
import type { AnnouncementPage } from './types';

export type Region = 'SEOUL' | 'GYEONGGI';

function isNoticePage(data: AnnouncementPage | null, page: number): data is AnnouncementPage {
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

export const noticeDetailQuery = (id: string) =>
  queryOptions({
    queryKey: ['notice', id],
    queryFn: async ({ signal }) => {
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
    },
  });

export const draftQuery = () =>
  queryOptions({
    queryKey: ['guest-draft'],
    queryFn: ({ signal }) => request('draft', { signal }),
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
