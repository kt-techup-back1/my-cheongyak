import { sampleEvents, sampleMonth, type SampleEvent } from '../../shared/samples/examples';

export interface WeekEvent extends SampleEvent {
  date: Date;
}

const MAX_NOTICES = 3;

/** 한국 시각의 오늘이 속한 주(월~일)에서 오늘과 가까운 접수 일정을 공고별로 하나씩 고릅니다. */
export function weekSchedule(now: Date): { monday: Date; sunday: Date; events: WeekEvent[] } {
  const parts = new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul',
    year: 'numeric',
    month: 'numeric',
    day: 'numeric',
  }).formatToParts(now);
  const part = (type: string) => Number(parts.find((entry) => entry.type === type)?.value);
  const today = new Date(Date.UTC(part('year'), part('month') - 1, part('day')));
  const monday = new Date(today);
  monday.setUTCDate(today.getUTCDate() - ((today.getUTCDay() + 6) % 7));
  const sunday = new Date(monday);
  sunday.setUTCDate(monday.getUTCDate() + 6);

  const inWeek = sampleEvents
    .filter(({ key }) => key === 'start' || key === 'end')
    .map((event) => ({
      ...event,
      date: new Date(Date.UTC(sampleMonth.year, sampleMonth.month - 1, event.day)),
    }))
    .filter(({ date }) => date >= monday && date <= sunday)
    .sort((a, b) => a.date.getTime() - b.date.getTime());
  const upcoming = inWeek.filter(({ date }) => date >= today);
  const past = inWeek.filter(({ date }) => date < today).reverse();
  const byNotice = new Map<number, WeekEvent>();
  for (const event of [...upcoming, ...past]) {
    if (!byNotice.has(event.item.id)) byNotice.set(event.item.id, event);
  }
  const events = [...byNotice.values()]
    .slice(0, MAX_NOTICES)
    .sort((a, b) => a.date.getTime() - b.date.getTime());
  return { monday, sunday, events };
}
