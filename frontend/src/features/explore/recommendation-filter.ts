import type { DiscoveryQuery } from '../../shared/api/types';
import { supplyTypeOf } from '../../shared/domain/labels';
import { serverRegion } from './filter-notices';
import type { NoticeGroup, NoticeSearch } from './search';

const scopes: Record<NoticeGroup, DiscoveryQuery['scope']> = {
  all: 'ALL',
  candidate: 'CANDIDATE',
  excluded: 'EXCLUDED',
  closed: 'CLOSED',
};

/** 서버의 검색어는 공고명·단지명만 찾으므로, 시·도 이름만 적으면 지역 조건으로 봅니다. */
export const keywordRegion = (search: NoticeSearch, keyword: string) =>
  search.region.length ? undefined : serverRegion([keyword.trim()]);

/** 화면의 조건을 추천 API의 조건으로 바꿉니다. 공급 방식은 계약에 맞춰 하나만 보냅니다. */
export function recommendationFilter(search: NoticeSearch, keyword: string): DiscoveryQuery {
  const byName = keywordRegion(search, keyword);
  const region = byName ?? serverRegion(search.region);
  const text = byName ? '' : keyword.trim();
  const supplyType = supplyTypeOf(search.supply[0]);
  return {
    scope: scopes[search.group],
    ...(text && { keyword: text }),
    ...(region && { region }),
    ...(supplyType && { supplyType }),
  };
}
