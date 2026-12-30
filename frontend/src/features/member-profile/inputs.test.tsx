import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { expect, it } from 'vitest';
import { NumberInput } from './inputs';

it('외부 값이 null로 바뀌면 0 대신 빈 칸으로 보여주고, 0이면 0을 유지한다', async () => {
  const user = userEvent.setup();
  const { rerender } = render(
    <NumberInput
      name="deposit"
      label="예치금"
      unit="만 원"
      value={3_000_000}
      onChange={() => {}}
    />,
  );
  const input = screen.getByLabelText('예치금');
  await user.clear(input);
  await user.type(input, '500');
  rerender(
    <NumberInput name="deposit" label="예치금" unit="만 원" value={null} onChange={() => {}} />,
  );
  expect(input).toHaveValue('');

  rerender(
    <NumberInput name="deposit" label="예치금" unit="만 원" value={0} onChange={() => {}} />,
  );
  expect(input).toHaveValue('0');
});
