import { useId, useState, type ReactNode } from 'react';
import { todayInSeoul } from './model';

type Answer<V> = V | null | undefined;
interface InputProps<V> {
  /** 분석 결과에서 이 질문으로 바로 올 때 찾는 이름입니다. */
  name: string;
  label: string;
  hint?: string;
  value: Answer<V>;
  onChange: (value: V | null) => void;
}

/** 답변 묶음의 한 항목을 입력 부품에 연결합니다. */
export function bind<T extends object>(
  answers: T | null | undefined,
  onChange: (next: T) => void,
  prefix = '',
) {
  return <K extends keyof T & string>(name: K) => ({
    name: prefix + name,
    value: answers?.[name],
    onChange: (value: NonNullable<T[K]> | null) => onChange({ ...answers, [name]: value } as T),
  });
}

interface FieldProps {
  name: string;
  label: string;
  hint?: string;
  children: (ids: { id: string; describedBy: string | undefined }) => ReactNode;
}
function Field({ name, label, hint, children }: FieldProps) {
  const id = useId();
  return (
    <div className="text-field" data-question={name}>
      <label htmlFor={id}>{label}</label>
      {children({ id, describedBy: hint && `${id}-hint` })}
      {hint && <p id={`${id}-hint`}>{hint}</p>}
    </div>
  );
}

interface DateInputProps extends InputProps<string> {
  /** 혼인 예정일처럼 앞으로의 날짜만 뜻이 있는 항목입니다. */
  future?: boolean;
}
export function DateInput({ value, onChange, future = false, ...field }: DateInputProps) {
  return (
    <Field {...field}>
      {({ id, describedBy }) => (
        <input
          id={id}
          type="date"
          min="1900-01-01"
          max={future ? '2100-12-31' : todayInSeoul()}
          aria-describedby={describedBy}
          value={value ?? ''}
          onChange={({ target }) => onChange(target.value || null)}
        />
      )}
    </Field>
  );
}

const WON_PER_MAN = 10_000;
interface NumberInputProps extends InputProps<number> {
  unit: '만 원' | '명' | '회' | '채' | '㎡' | '%' | '년';
  max?: number;
  min?: number;
}
/** 금액은 만 원 단위로 받아 원으로 바꿉니다. 비우면 0이 아니라 미입력입니다. */
export function NumberInput({ value, onChange, unit, min = 0, max, ...field }: NumberInputProps) {
  const scale = unit === '만 원' ? WON_PER_MAN : 1;
  const pattern =
    unit === '만 원'
      ? /^\d{0,9}(\.\d{0,4})?$/
      : unit === '㎡'
        ? /^\d{0,4}(\.\d{0,2})?$/
        : unit === '%'
          ? /^\d{0,3}(\.\d{0,2})?$/
          : /^\d{0,4}$/;
  const parse = (text: string) =>
    text === '' || text === '.' ? null : Math.round(Number(text) * scale * 100) / 100;
  const [text, setText] = useState('');
  // "3."처럼 입력하는 중인 글자는 그대로 두고, 밖에서 값이 바뀌었을 때만 새로 씁니다.
  const shown = parse(text) === (value ?? null) ? text : value == null ? '' : String(value / scale);
  const amount = parse(shown);
  const outside = amount !== null && (amount < min || (max !== undefined && amount > max));
  return (
    <Field {...field}>
      {({ id, describedBy }) => (
        <span className="amount-input-row">
          <input
            id={id}
            inputMode={['만 원', '㎡', '%'].includes(unit) ? 'decimal' : 'numeric'}
            autoComplete="off"
            ref={(input) =>
              input?.setCustomValidity(outside ? `${min}부터 ${max ?? ''}까지 입력해 주세요.` : '')
            }
            aria-describedby={[`${id}-unit`, describedBy].filter(Boolean).join(' ')}
            value={shown}
            onChange={({ target }) => {
              if (!pattern.test(target.value)) return;
              setText(target.value);
              onChange(parse(target.value));
            }}
          />
          <span id={`${id}-unit`} className="amount-unit">
            {unit}
          </span>
        </span>
      )}
    </Field>
  );
}

interface SelectInputProps<V extends string> extends InputProps<V> {
  options: Partial<Record<V, string>>;
}
/** 고르기 전에만 빈 보기를 둡니다. 사실형 답변은 다른 값으로 바꿀 수만 있습니다(프로필 질문 정책). */
export function SelectInput<V extends string>({
  value,
  onChange,
  options,
  ...field
}: SelectInputProps<V>) {
  const unknown = value != null && !Object.hasOwn(options, value);
  return (
    <Field {...field}>
      {({ id, describedBy }) => (
        <select
          id={id}
          aria-describedby={describedBy}
          value={value ?? ''}
          onChange={({ target }) => onChange(target.value as V)}
        >
          {value == null && <option value="">골라 주세요</option>}
          {unknown && <option value={value}>저장한 값({value})</option>}
          {(Object.entries(options) as [V, string][]).map(([code, name]) => (
            <option key={code} value={code}>
              {name}
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}

interface ChoiceInputProps<V extends string> extends SelectInputProps<V> {
  children?: ReactNode;
}
export function ChoiceInput<V extends string>({
  name,
  label,
  hint,
  value,
  onChange,
  options,
}: ChoiceInputProps<V>) {
  const id = useId();
  return (
    <div
      className="choice-field"
      role="radiogroup"
      aria-labelledby={id}
      aria-describedby={hint && `${id}-hint`}
      data-question={name}
    >
      <p id={id}>{label}</p>
      {hint && <p id={`${id}-hint`}>{hint}</p>}
      <div className="choice-options">
        {(Object.entries(options) as [V, string][]).map(([code, text]) => (
          <label key={code}>
            <input
              type="radio"
              name={id}
              value={code}
              checked={value === code}
              onChange={() => onChange(code)}
            />
            {text}
          </label>
        ))}
      </div>
    </div>
  );
}

const yesNo = { yes: '예', no: '아니요' };
export function YesNoInput({ value, onChange, ...field }: InputProps<boolean>) {
  return (
    <ChoiceInput
      {...field}
      options={yesNo}
      value={value == null ? null : value ? 'yes' : 'no'}
      onChange={(answer) => onChange(answer === 'yes')}
    />
  );
}
