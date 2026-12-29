import { useEffect, useRef } from 'react';
import { useController, type Control } from 'react-hook-form';
import { guestUnbornRetention } from '../../shared/domain/guest-answers';
import { todayInSeoul } from '../../shared/lib/format';
import { UnbornChildField } from '../../shared/ui/UnbornChildField';
import { isEmptyDate, toIsoDate, type ProfileValues } from './answers';
import type { Question } from './questions';

type QuestionOf<K extends Question['kind']> = Extract<Question, { kind: K }>;

interface FieldProps<K extends Question['kind']> {
  question: QuestionOf<K>;
  control: Control<ProfileValues>;
  disabled: boolean;
}

const units = [
  ['year', '년', 'YYYY'],
  ['month', '월', 'MM'],
  ['day', '일', 'DD'],
] as const;

function DateField({ question, control, disabled }: FieldProps<'date'>) {
  const { field } = useController({ control, name: question.name });
  const first = useRef<HTMLInputElement>(null);
  const iso = toIsoDate(field.value);
  // 생년월일·거주 시작일·통장 가입일은 모두 지난 날짜입니다.
  const problem =
    !iso && !isEmptyDate(field.value)
      ? '연·월·일을 올바르게 입력해 주세요.'
      : iso && iso > todayInSeoul()
        ? '오늘이나 그 이전 날짜를 입력해 주세요.'
        : '';
  // 세 칸을 함께 검사한 결과를 브라우저 기본 안내로 보여줍니다.
  useEffect(() => {
    first.current?.setCustomValidity(problem);
  }, [problem]);
  return (
    <div className="profile-date-parts">
      {units.map(([part, unit, placeholder]) => (
        <label key={part}>
          <input
            ref={part === 'year' ? first : undefined}
            inputMode="numeric"
            maxLength={placeholder.length}
            placeholder={placeholder}
            aria-label={`${question.label} ${unit}`}
            disabled={disabled}
            value={field.value[part]}
            onChange={({ target }) =>
              field.onChange({ ...field.value, [part]: target.value.replace(/[^0-9]/g, '') })
            }
          />
          <span>{unit}</span>
        </label>
      ))}
    </div>
  );
}

interface ChoiceFieldProps extends FieldProps<'choice'> {
  headingId: string;
  onChoose: (name: QuestionOf<'choice'>['name']) => void;
}

function ChoiceField({ question, control, disabled, headingId, onChoose }: ChoiceFieldProps) {
  const { field } = useController({ control, name: question.name });
  return (
    <div className="profile-choices" role="radiogroup" aria-labelledby={headingId}>
      {question.options.map(([value, label]) => (
        <label key={value}>
          <input
            type="radio"
            name={question.name}
            value={value}
            disabled={disabled}
            checked={field.value === value}
            onChange={() => {
              field.onChange(value);
              onChoose(question.name);
            }}
          />
          <span>{label}</span>
        </label>
      ))}
    </div>
  );
}

function AmountField({ question, control, disabled }: FieldProps<'amount'>) {
  const { field } = useController({ control, name: question.name });
  return (
    <label>
      예치금{' '}
      <span className="amount-input-row">
        <input
          type="number"
          min="0"
          max="900719925474"
          step="1"
          placeholder="예: 300"
          disabled={disabled}
          value={field.value}
          onChange={field.onChange}
        />
        <span className="amount-unit">만원</span>
      </span>
    </label>
  );
}

interface UnbornFieldProps extends FieldProps<'unborn'> {
  unbornStored: boolean;
  onWithdraw: () => Promise<string | undefined>;
}

function UnbornField({ question, control, disabled, unbornStored, onWithdraw }: UnbornFieldProps) {
  const { field } = useController({ control, name: question.name });
  return (
    <UnbornChildField
      value={field.value === '' ? null : Number(field.value)}
      stored={unbornStored}
      disabled={disabled}
      retention={guestUnbornRetention}
      onChange={(count) => field.onChange(count === null ? '' : String(count))}
      onWithdraw={onWithdraw}
    />
  );
}

type QuestionFieldProps = Omit<ChoiceFieldProps & UnbornFieldProps, 'question'> & {
  question: Question;
};

export function QuestionField({
  question,
  headingId,
  onChoose,
  unbornStored,
  onWithdraw,
  ...props
}: QuestionFieldProps) {
  switch (question.kind) {
    case 'date':
      return <DateField {...props} question={question} />;
    case 'choice':
      return (
        <ChoiceField {...props} question={question} headingId={headingId} onChoose={onChoose} />
      );
    case 'amount':
      return <AmountField {...props} question={question} />;
    case 'unborn':
      return (
        <UnbornField
          {...props}
          question={question}
          unbornStored={unbornStored}
          onWithdraw={onWithdraw}
        />
      );
  }
}
