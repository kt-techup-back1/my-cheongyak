import type { Region } from '../../shared/api/queries';
import type { AnnouncementSummary } from '../../shared/api/types';
import { regionName, supplyName } from '../../shared/domain/labels';
import type { NoticeEligibility } from './classify-notices';
import type { NoticeSearch } from './search';

/** 한 시·도만 골랐을 때만 서버 조건으로 보냅니다. */
export function serverRegion(labels: string[]): Region | undefined {
  const [only, ...others] = labels;
  if (others.length) return undefined;
  return (Object.keys(regionName) as Region[]).find((region) => regionName[region] === only);
}

export const isClassified = (group: NoticeSearch['group']): group is 'candidate' | 'excluded' =>
  group === 'candidate' || group === 'excluded';

export function filterNotices(
  items: AnnouncementSummary[],
  search: NoticeSearch,
  eligibility: ReadonlyMap<string, NoticeEligibility> | null,
): AnnouncementSummary[] {
  const query = search.query.trim();
  const filtered = items.filter((item) => {
    const region = regionName[item.region];
    if (!`${item.title} ${region}`.includes(query)) return false;
    if (search.region.length && !search.region.includes(region)) return false;
    if (
      search.supply.length &&
      !item.supplyTypes.some((type) => search.supply.includes(supplyName(type)))
    ) {
      return false;
    }
    return (
      !eligibility ||
      !isClassified(search.group) ||
      eligibility.get(item.id)?.bucket === search.group
    );
  });
  return search.order === 'name'
    ? filtered.sort((a, b) => a.title.localeCompare(b.title, 'ko'))
    : filtered;
}
