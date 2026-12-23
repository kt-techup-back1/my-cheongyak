import { useMemo, useRef, useState } from 'react';
import { dateText, isIsoDate, monthShape, pad2, WEEKDAYS } from '../../shared/lib/format';
import { useRevealAnimation } from '../../shared/lib/motion';
import { SingleDropdown } from '../../shared/ui/SingleDropdown';
import {
  datedEntries,
  entriesOn,
  scheduleDates,
  type ScheduleEntry,
  type SchedulePeriod,
} from './schedule-entries';

function DateRange({ start, end }: SchedulePeriod) {
  return (
    <>
      <time dateTime={start}>{dateText(start)}</time>
      {isIsoDate(end) && end !== start && (
        <>
          {' ~ '}
          <time dateTime={end}>{dateText(end)}</time>
        </>
      )}
    </>
  );
}

function Timeline({ entries }: { entries: ScheduleEntry[] }) {
  return (
    <ol className="detail-timeline">
      {entries.map(({ label, supply, periods }, entryIndex) => (
        <li key={entryIndex}>
          {periods.map((period, index) => {
            const first = index === 0;
            const caption = [first ? supply : '', period.area].filter(Boolean).join(' · ');
            return (
              <div key={index} className="detail-timeline-row">
                <div className="detail-timeline-date">
                  <DateRange {...period} />
                </div>
                <div>
                  {first && <strong>{label}</strong>}
                  {caption && <small>{caption}</small>}
                </div>
              </div>
            );
          })}
        </li>
      ))}
    </ol>
  );
}

interface MonthCalendarProps {
  month: string;
  entries: ScheduleEntry[];
  /** 고르지 않았다면 그 달의 첫 일정을 보여줍니다. */
  chosen: string | undefined;
  onChoose: (date: string) => void;
}

function MonthCalendar({ month, entries, chosen, onChoose }: MonthCalendarProps) {
  const dates = scheduleDates(entries).filter((date) => date.startsWith(month));
  const selected = chosen ?? dates[0];
  const [year = 0, monthNumber = 1] = month.split('-').map(Number);
  const { firstWeekday, dayCount } = monthShape(year, monthNumber);
  return (
    <div>
      <div className="detail-calendar-grid">
        {WEEKDAYS.map((day) => (
          <span key={day} className="detail-calendar-weekday">
            {day}
          </span>
        ))}
        {Array.from({ length: firstWeekday }, (_, index) => (
          <span key={`blank-${index}`} aria-hidden="true" />
        ))}
        {Array.from({ length: dayCount }, (_, index) => {
          const date = `${month}-${pad2(index + 1)}`;
          return dates.includes(date) ? (
            <button
              key={date}
              type="button"
              data-schedule-date={date}
              aria-label={`${dateText(date)} 일정`}
              aria-pressed={date === selected}
              onClick={() => onChoose(date)}
            >
              {index + 1}
            </button>
          ) : (
            <span key={date}>{index + 1}</span>
          );
        })}
      </div>
      <div data-schedule-results="" aria-live="polite">
        {selected && (
          <div data-date-result={selected}>
            <Timeline entries={entriesOn(entries, selected)} />
          </div>
        )}
      </div>
    </div>
  );
}

const views = [
  ['timeline', '타임라인'],
  ['calendar', '캘린더'],
] as const;

export function NoticeSchedule({ entries }: { entries: ScheduleEntry[] }) {
  const dated = useMemo(() => datedEntries(entries), [entries]);
  const months = useMemo(
    () => [...new Set(scheduleDates(dated).map((date) => date.slice(0, 7)))],
    [dated],
  );
  const [view, setView] = useState<'timeline' | 'calendar'>('timeline');
  const [chosenMonth, setChosenMonth] = useState<string>();
  /** 다른 달을 보고 돌아와도 달마다 고른 날짜를 유지합니다. */
  const [chosenDates, setChosenDates] = useState<Record<string, string>>({});
  const timeline = useRef<HTMLDivElement>(null);
  const calendar = useRef<HTMLDivElement>(null);
  useRevealAnimation(timeline, view === 'timeline');
  useRevealAnimation(calendar, view === 'calendar');

  const month = chosenMonth ?? months[0];
  if (!month) {
    return (
      <section>
        <h2>청약 일정</h2>
        <p>확인된 일정이 없습니다.</p>
      </section>
    );
  }
  return (
    <section>
      <header className="detail-schedule-header">
        <h2>청약 일정</h2>
        <div className="detail-schedule-switch" role="group" aria-label="청약 일정 보기">
          {views.map(([key, label]) => (
            <button
              key={key}
              type="button"
              aria-pressed={view === key}
              onClick={() => setView(key)}
            >
              {label}
            </button>
          ))}
        </div>
      </header>
      <div ref={timeline} data-schedule-pane="timeline" hidden={view !== 'timeline'}>
        <Timeline entries={dated} />
      </div>
      <div ref={calendar} data-schedule-pane="calendar" hidden={view !== 'calendar'}>
        {months.length > 1 ? (
          <SingleDropdown
            id="schedule-month"
            title="일정 월"
            value={month}
            options={months.map((value) => ({ value, label: value }))}
            onChange={setChosenMonth}
          />
        ) : (
          <p className="detail-calendar-month">{month}</p>
        )}
        <MonthCalendar
          key={month}
          month={month}
          entries={dated}
          chosen={chosenDates[month]}
          onChoose={(date) => setChosenDates({ ...chosenDates, [month]: date })}
        />
      </div>
    </section>
  );
}
