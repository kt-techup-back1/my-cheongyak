import type { Region } from '../../shared/api/queries';
import type { AnnouncementSummary } from '../../shared/api/types';
import { regionName, supplyName } from '../../shared/domain/labels';
import type { ExampleNotice } from '../../shared/samples/examples';
import type { NoticeEligibility } from './classify-notices';
import type { NoticeSearch } from './search';

/** 가상 공고의 기준일은 원본 프로토타입과 같은 12월 3일입니다. */
const EXAMPLE_TODAY = 3;

/** 고른 지역이 모두 한 시·도에 속할 때만 서버 조건으로 보냅니다. */
export function serverRegion(labels: string[]): Region | undefined {
  const regions = new Set<Region>();
  for (const label of labels) {
    if (label.startsWith('서울')) regions.add('SEOUL');
    else if (label.startsWith('경기')) regions.add('GYEONGGI');
  }
  const [only] = regions;
  return regions.size === 1 ? only : undefined;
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

export function filterExamples(items: ExampleNotice[], search: NoticeSearch): ExampleNotice[] {
  if (isClassified(search.group)) return [];
  const { region, kind, housing, supply, minimumAreaM2 } = search;
  const day = Number(search.day);
  const filtered = items.filter(
    (item) =>
      `${item.name} ${item.area}`.includes(search.query.trim()) &&
      (!region.length || region.some((name) => item.area.startsWith(name))) &&
      (!kind.length || kind.includes(item.kind)) &&
      (!housing.length || housing.includes(String(item.type))) &&
      (!supply.length || supply.some((name) => item.supply.includes(name))) &&
      // 평을 ㎡로 바꿀 때 생기는 오차를 허용합니다.
      (!minimumAreaM2 || item.size + 1e-9 >= minimumAreaM2) &&
      (!search.day || (item.start <= day && item.end >= day)) &&
      (search.group !== 'closed' || item.end < EXAMPLE_TODAY),
  );
  if (search.order === 'deadline') filtered.sort((a, b) => a.end - b.end);
  if (search.order === 'name') filtered.sort((a, b) => a.name.localeCompare(b.name, 'ko'));
  return filtered;
}
