import { useState } from 'react';
import { Link } from 'react-router';
import { weekSchedule } from './week-schedule';

const dateLabel = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'UTC',
  month: 'long',
  day: 'numeric',
});

export function WeekSchedule() {
  const [{ monday, sunday, events }] = useState(() => weekSchedule(new Date()));
  return (
    <section className="home-week" aria-labelledby="home-week-title">
      <header>
        <div>
          <h2 id="home-week-title">이번 주 청약 일정</h2>
          <p>
            {dateLabel.format(monday)} – {dateLabel.format(sunday)}{' '}
            <span className="home-example-label">예시 일정</span>
          </p>
        </div>
        <Link to="/calendar">
          전체 일정 보기 <span aria-hidden="true">↗</span>
        </Link>
      </header>
      {events.length ? (
        <ul className="home-schedule">
          {events.map(({ item, key, label, date }) => (
            <li key={item.id}>
              <Link to={`/example/${item.id}`}>
                <time dateTime={date.toISOString().slice(0, 10)}>
                  {date.getUTCMonth() + 1}월 <strong>{date.getUTCDate()}일</strong>
                </time>{' '}
                <span>
                  <strong>{item.name}</strong>
                  <small>{item.area}</small>
                </span>{' '}
                <span className="home-schedule-type" data-event={key}>
                  {label}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      ) : (
        <p className="home-no-events">이번 주에 표시할 예시 일정이 없습니다.</p>
      )}
    </section>
  );
}
