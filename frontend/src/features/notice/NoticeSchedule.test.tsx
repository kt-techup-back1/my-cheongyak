import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { NoticeSchedule } from './NoticeSchedule';

it('다른 달을 보고 돌아와도 고른 날짜를 유지한다', async () => {
  const entry = (label: string, start: string) => ({ label, periods: [{ start }] });
  const user = userEvent.setup();
  render(
    <NoticeSchedule
      entries={[
        entry('1순위 접수', '2026-11-24'),
        entry('2순위 접수', '2026-11-26'),
        entry('당첨자 발표', '2026-12-02'),
      ]}
    />,
  );
  await user.click(screen.getByRole('button', { name: '캘린더' }));
  const day = (name: string) => screen.getByRole('button', { name });
  expect(day('11월 24일 일정')).toHaveAttribute('aria-pressed', 'true');
  await user.click(day('11월 26일 일정'));
  await user.selectOptions(screen.getByLabelText(/일정 월/), '2026-12');
  expect(day('12월 2일 일정')).toHaveAttribute('aria-pressed', 'true');
  await user.selectOptions(screen.getByLabelText(/일정 월/), '2026-11');
  expect(day('11월 26일 일정')).toHaveAttribute('aria-pressed', 'true');
});
