import { ScheduleCalendar } from '../features/calendar/ScheduleCalendar';
import { useInspectionContext } from '../shared/inspection/port';

export function CalendarPage() {
  useInspectionContext(['calendar']);
  return (
    <>
      <div className="calendar-heading">
        <h1>청약 일정</h1>
        <p>접수부터 계약까지, 날짜별 청약 일정을 확인하세요.</p>
        <span className="calendar-source">예시 일정</span>
      </div>
      <ScheduleCalendar />
    </>
  );
}
