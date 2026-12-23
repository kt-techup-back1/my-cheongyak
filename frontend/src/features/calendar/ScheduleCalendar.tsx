import { useRef, useState, type KeyboardEvent } from 'react';
import { Link } from 'react-router';
import { monthShape, WEEKDAYS } from '../../shared/lib/format';
import {
  sampleEvents,
  sampleEventTypes,
  sampleMonth,
  type SampleEventKey,
} from '../../shared/samples/examples';

const { year, month } = sampleMonth;
const { firstWeekday, dayCount } = monthShape(year, month);
const days = Array.from({ length: dayCount }, (_, index) => index + 1);
const trailingDays = (7 - ((firstWeekday + dayCount) % 7)) % 7;
const weekdayOf = (day: number) => WEEKDAYS[(firstWeekday + day - 1) % 7];
const firstEventDay = Math.min(...sampleEvents.map(({ day }) => day));

const padding = (count: number) =>
  Array.from({ length: count }, (_, index) => (
    <span key={index} className="calendar-padding" aria-hidden="true" />
  ));

function dayOffset(key: string, day: number): number | undefined {
  const weekPosition = (firstWeekday + day - 1) % 7;
  switch (key) {
    case 'ArrowLeft':
      return -1;
    case 'ArrowRight':
      return 1;
    case 'ArrowUp':
      return -7;
    case 'ArrowDown':
      return 7;
    case 'Home':
      return -weekPosition;
    case 'End':
      return 6 - weekPosition;
    default:
      return undefined;
  }
}

export function ScheduleCalendar() {
  const [filter, setFilter] = useState<SampleEventKey | null>(null);
  const [selected, setSelected] = useState(firstEventDay);
  const [focused, setFocused] = useState(firstEventDay);
  const grid = useRef<HTMLDivElement>(null);

  const events = filter ? sampleEvents.filter(({ key }) => key === filter) : sampleEvents;
  const agenda = events.filter(({ day }) => day === selected);

  // 달력에는 Tab으로 한 번만 들어가고, 날짜 사이는 방향키로 옮깁니다.
  function moveFocus(event: KeyboardEvent) {
    const offset = dayOffset(event.key, focused);
    if (offset === undefined) return;
    event.preventDefault();
    const next = Math.max(1, Math.min(dayCount, focused + offset));
    setFocused(next);
    grid.current?.querySelector<HTMLElement>(`[data-day="${next}"]`)?.focus();
  }

  return (
    <div className="calendar-layout">
      <section className="calendar-board" aria-labelledby="calendar-month">
        <header className="calendar-toolbar">
          <h2 id="calendar-month">
            {year}년 <strong>{month}월</strong>
          </h2>
          <div className="calendar-filters" role="group" aria-label="일정 유형">
            <button type="button" aria-pressed={filter === null} onClick={() => setFilter(null)}>
              전체
            </button>
            {sampleEventTypes.map(({ key, label }) => (
              <button
                key={key}
                type="button"
                aria-pressed={filter === key}
                onClick={() => setFilter(key)}
              >
                <span className="calendar-dot" data-event={key} aria-hidden="true" />
                {label}
              </button>
            ))}
          </div>
        </header>
        <div className="calendar-weekdays" aria-hidden="true">
          {WEEKDAYS.map((weekday) => (
            <span key={weekday}>{weekday}</span>
          ))}
        </div>
        <div
          ref={grid}
          className="calendar-grid"
          id="calendar-grid"
          role="group"
          aria-label={`${year}년 ${month}월 날짜 선택`}
          onKeyDown={moveFocus}
        >
          {padding(firstWeekday)}
          {days.map((day) => {
            const keys = new Set(events.filter((event) => event.day === day).map(({ key }) => key));
            const total = events.filter((event) => event.day === day).length;
            return (
              <button
                key={`day-${day}`}
                type="button"
                className="calendar-day"
                data-day={day}
                tabIndex={day === focused ? 0 : -1}
                aria-pressed={day === selected}
                onClick={() => {
                  setSelected(day);
                  setFocused(day);
                }}
              >
                <span className="visually-hidden">
                  {`${day}일, ${weekdayOf(day)}요일, 예시 일정 ${total}건`}
                </span>
                <span className="calendar-date" aria-hidden="true">
                  {day}
                </span>
                <span className="calendar-markers" aria-hidden="true">
                  {sampleEventTypes
                    .filter(({ key }) => keys.has(key))
                    .map(({ key, short }) => (
                      <span key={key} className="calendar-marker" data-event={key}>
                        <span className="calendar-dot" />
                        <span>{short}</span>
                      </span>
                    ))}
                </span>
              </button>
            );
          })}
          {padding(trailingDays)}
        </div>
        <p className="calendar-disclaimer">
          가상 공고의 일정입니다. 실제 청약 일정은 공식 공고문에서 확인하세요.
        </p>
      </section>
      <section className="calendar-agenda" aria-labelledby="schedule-heading">
        <header className="agenda-header">
          <p id="schedule-weekday">
            {month}월 · {weekdayOf(selected)}요일
          </p>
          <h2 id="schedule-heading">{selected}일 일정</h2>
        </header>
        <div id="schedule-results" aria-live="polite" aria-atomic="true">
          {agenda.length ? (
            <>
              <p className="agenda-count">{agenda.length}건</p>
              <ol className="schedule-list">
                {agenda.map(({ item, label, key }) => (
                  <li key={`${item.id}-${key}`}>
                    <Link className="agenda-link" to={`/example/${item.id}`}>
                      <span>
                        <span className="agenda-type" data-event={key}>
                          <span className="calendar-dot" aria-hidden="true" />
                          {label}
                        </span>{' '}
                        <strong>{item.name}</strong>
                        <small>
                          {item.area} · {item.kind}
                        </small>
                      </span>{' '}
                      <span className="agenda-arrow" aria-hidden="true">
                        ›
                      </span>
                    </Link>
                  </li>
                ))}
              </ol>
            </>
          ) : (
            <p className="agenda-empty">선택한 날짜에 예시 일정이 없습니다.</p>
          )}
        </div>
      </section>
    </div>
  );
}
