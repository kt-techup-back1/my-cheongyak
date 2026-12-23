import type { AnnouncementDetail } from '../../shared/api/types';
import { scheduleAreaName, scheduleName } from '../../shared/domain/labels';
import { isIsoDate } from '../../shared/lib/format';

export interface SchedulePeriod {
  start: string;
  end?: string | null;
  area?: string;
}

export interface ScheduleEntry {
  label: string;
  supply?: string;
  periods: SchedulePeriod[];
}

/**
 * 지역별로 나뉜 일정을 한 항목으로 묶습니다. 1·2순위 접수는 지역마다 날짜가 달라도 같은 순위로 묶고,
 * 날짜까지 같으면 지역 이름을 함께 적습니다. 지역이 없는 일정은 서로 합치지 않습니다.
 */
export function toScheduleEntries(
  schedules: AnnouncementDetail['schedules'],
  supplyLabels: ReadonlyMap<string, string>,
): ScheduleEntry[] {
  const groups = new Map<string, ScheduleEntry & { areas: Map<string, Set<string>> }>();
  for (const { id, type, supplyId, startsOn, endsOn, area } of schedules) {
    const priority = type === 'PRIORITY_1_RECEIPT' || type === 'PRIORITY_2_RECEIPT';
    const key =
      area == null
        ? id
        : JSON.stringify(priority ? [type, supplyId] : [type, supplyId, startsOn, endsOn]);
    let group = groups.get(key);
    if (!group) {
      const supply =
        supplyId == null ? undefined : (supplyLabels.get(supplyId) ?? '공급 유형 미확인');
      group = { label: scheduleName(type), supply, periods: [], areas: new Map() };
      groups.set(key, group);
    }
    const dates = JSON.stringify([startsOn, endsOn]);
    let areas = group.areas.get(dates);
    if (!areas) {
      areas = new Set();
      group.areas.set(dates, areas);
      group.periods.push({ start: startsOn, end: endsOn });
    }
    if (area != null) areas.add(scheduleAreaName(area));
  }
  return [...groups.values()].map(({ label, supply, periods, areas }) => {
    const names = [...areas.values()].map((set) => [...set].join('·'));
    return {
      label,
      supply,
      periods: periods.map((period, index) => ({ ...period, area: names[index] })),
    };
  });
}

/** 날짜가 확인된 기간만 남깁니다. */
export function datedEntries(entries: ScheduleEntry[]): ScheduleEntry[] {
  return entries
    .map((entry) => ({ ...entry, periods: entry.periods.filter(({ start }) => isIsoDate(start)) }))
    .filter(({ periods }) => periods.length);
}

/** 접수처럼 여러 날 이어지는 일정은 시작일과 마감일만 달력에 표시합니다. */
export function scheduleDates(entries: ScheduleEntry[]): string[] {
  const dates = entries.flatMap(({ periods }) => periods.flatMap(({ start, end }) => [start, end]));
  return [...new Set(dates.filter(isIsoDate))].sort();
}

export function entriesOn(entries: ScheduleEntry[], date: string): ScheduleEntry[] {
  return entries
    .map((entry) => ({
      ...entry,
      periods: entry.periods.filter(({ start, end }) => start === date || end === date),
    }))
    .filter(({ periods }) => periods.length);
}
