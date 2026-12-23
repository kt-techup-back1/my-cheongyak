import { expect, it } from 'vitest';
import { weekSchedule } from './week-schedule';

const day = (date: Date) => date.toISOString().slice(0, 10);

it('한국 시각을 기준으로 월요일부터 일요일까지를 이번 주로 본다', () => {
  // 한국은 12월 14일 월요일 0시 30분, UTC는 아직 일요일입니다.
  const week = weekSchedule(new Date('2026-12-13T15:30:00Z'));
  expect([day(week.monday), day(week.sunday)]).toEqual(['2026-12-14', '2026-12-20']);
});

it('공고마다 하나씩 최대 세 건을 날짜순으로 고른다', () => {
  const { events } = weekSchedule(new Date('2026-12-11T06:00:00Z'));
  expect(events).toHaveLength(3);
  expect(new Set(events.map(({ item }) => item.id)).size).toBe(3);
  expect(events.map(({ date }) => day(date))).toEqual(['2026-12-10', '2026-12-12', '2026-12-12']);
});
