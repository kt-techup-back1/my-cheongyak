import type { ExploreSource } from './useExploreSource';
import type { NoticeFilters } from './search';

/**
 * 지역 말풍선의 숫자는 공개 목록 전체 기준입니다. 옆 목록과 뜻이 같을 때만, 곧 공개 목록을 지역 외 조건 없이
 * 볼 때만 보입니다. 분류 탭은 공개 목록에서 쓰지 않으므로 보지 않습니다.
 */
export function regionSummaryAllowed(
  source: ExploreSource,
  { query, supply }: NoticeFilters,
): boolean {
  return source !== 'personal' && source !== 'checking' && !query.trim() && !supply.length;
}
