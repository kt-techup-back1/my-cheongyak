import { useEffect, useRef } from 'react';
import { useController, type Control } from 'react-hook-form';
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
  const invalid = !isEmptyDate(field.value) && !toIsoDate(field.value);
  // 세 칸을 함께 검사한 결과를 브라우저 기본 안내로 보여줍니다.
  useEffect(() => {
    first.current?.setCustomValidity(invalid ? '연·월·일을 올바르게 입력해 주세요.' : '');
  }, [invalid]);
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
      인정 금액{' '}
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
      retention="이 브라우저의 임시 답변으로 7일 동안 보관합니다. 계정으로 옮기면 직접 지우거나 탈퇴할 때까지 보관합니다."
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
