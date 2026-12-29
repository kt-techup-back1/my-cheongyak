import type { Region } from '../../shared/api/queries';
import type { AnnouncementSummary } from '../../shared/api/types';
import { regionName, supplyName } from '../../shared/domain/labels';
import type { NoticeSearch } from './search';

/** 한 시·도만 골랐을 때만 서버 조건으로 보냅니다. */
export function serverRegion(labels: string[]): Region | undefined {
  const [only, ...others] = labels;
  if (others.length) return undefined;
  return (Object.keys(regionName) as Region[]).find((region) => regionName[region] === only);
}

/** 서버의 검색어는 공고명·단지명만 찾으므로, 시·도 이름만 적으면 지역 조건으로 봅니다. */
export const keywordRegion = (search: Pick<NoticeSearch, 'region'>, keyword: string) =>
  search.region.length ? undefined : serverRegion([keyword.trim()]);

/** 공개 목록의 서버 조건이 되는 시·도입니다. */
export const listRegion = (search: Pick<NoticeSearch, 'region' | 'query'>) =>
  keywordRegion(search, search.query) ?? serverRegion(search.region);

/** 공개 목록 API에는 검색어·공급 방식 조건이 없어, 지금 보는 쪽 안에서만 거릅니다. */
export function filterNotices(
  items: AnnouncementSummary[],
  search: NoticeSearch,
): AnnouncementSummary[] {
  const query = search.query.trim();
  const filtered = items.filter((item) => {
    const region = regionName[item.region];
    if (!`${item.title} ${region}`.includes(query)) return false;
    if (search.region.length && !search.region.includes(region)) return false;
    return (
      !search.supply.length ||
      item.supplyTypes.some((type) => search.supply.includes(supplyName(type)))
    );
  });
  return search.order === 'name'
    ? filtered.sort((a, b) => a.title.localeCompare(b.title, 'ko'))
    : filtered;
}
