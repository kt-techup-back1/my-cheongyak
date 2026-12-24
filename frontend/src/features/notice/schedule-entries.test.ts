import { expect, it } from 'vitest';
import type { Schedule } from '../../shared/api/types';
import { datedEntries, entriesOn, scheduleDates, toScheduleEntries } from './schedule-entries';

const schedule = (
  id: string,
  type: Schedule['type'],
  date: string,
  area: Schedule['area'] | null,
) => ({ id, type, supplyId: '1', startsOn: date, endsOn: date, area }) as Schedule;
const labels = new Map([['1', '일반공급']]);

it('같은 순위는 지역별 날짜가 달라도 한 항목으로 묶는다', () => {
  const entries = toScheduleEntries(
    [
      schedule('1', 'PRIORITY_1_RECEIPT', '2026-11-24', 'LOCAL'),
      schedule('2', 'PRIORITY_1_RECEIPT', '2026-11-25', 'OTHER_AREA'),
      schedule('3', 'PRIORITY_2_RECEIPT', '2026-11-26', 'LOCAL'),
      schedule('4', 'PRIORITY_2_RECEIPT', '2026-11-26', 'OTHER_AREA'),
    ],
    labels,
  );
  expect(entries.map(({ label, periods }) => [label, periods.map(({ area }) => area)])).toEqual([
    ['1순위 접수', ['해당지역', '기타지역']],
    ['2순위 접수', ['해당지역·기타지역']],
  ]);
  expect(entriesOn(entries, '2026-11-24')[0]?.periods).toHaveLength(1);
  expect(scheduleDates(entries)).toEqual(['2026-11-24', '2026-11-25', '2026-11-26']);
});

it('지역이 없는 일정은 합치지 않고, 날짜가 없으면 달력에서 뺀다', () => {
  const entries = toScheduleEntries(
    [
      schedule('1', 'WINNER', '2026-12-01', null),
      schedule('2', 'WINNER', '2026-12-01', null),
      { ...schedule('3', 'CONTRACT', '', null), startsOn: null } as unknown as Schedule,
    ],
    labels,
  );
  expect(entries).toHaveLength(3);
  expect(datedEntries(entries)).toHaveLength(2);
});
