import { useEffect, useId, useRef, useState } from 'react';

const counts = Array.from({ length: 11 }, (_, count) => count);

interface Props {
  value: number | null | undefined;
  /** 서버에 저장된 값이 있습니다. 이때 철회는 화면만 비우지 않고 저장된 값을 바로 지웁니다. */
  stored: boolean;
  disabled: boolean;
  retention: string;
  /** null은 0명이 아니라 답하지 않은 것입니다. */
  onChange: (count: number | null) => void;
  /** 저장된 값을 지우고 알릴 결과를 돌려줍니다. 지우지 못했으면 undefined입니다. */
  onWithdraw: () => Promise<string | undefined>;
}

/**
 * 태아 수는 민감정보일 가능성이 높아 다른 답변과 나눠 동의받습니다(보안 요구사항 6절). 동의를 미리 고르지 않고,
 * 동의하지 않으면 입력란을 열지 않습니다.
 */
export function UnbornChildField({
  value,
  stored,
  disabled,
  retention,
  onChange,
  onWithdraw,
}: Props) {
  const id = useId();
  const [checked, setChecked] = useState(false);
  const [result, setResult] = useState('');
  const consent = useRef<HTMLInputElement>(null);
  const agreed = checked || stored || value != null;

  useEffect(() => {
    // 누른 철회 버튼이 사라지므로 초점을 동의 선택으로 옮깁니다.
    if (result) consent.current?.focus();
  }, [result]);

  async function withdraw() {
    const message = await onWithdraw();
    if (!message) return;
    setChecked(false);
    setResult(message);
  }

  return (
    <div className="unborn-consent" data-question="unbornChildCount">
      <div className="note" id={`${id}-notice`}>
        <p>다자녀·신생아 특별공급 등의 분석에 쓸 태아 수를 받습니다. {retention}</p>
        <p>
          건강에 관한 민감정보일 수 있어 따로 동의받습니다. 동의하지 않아도 되며, 그때는 태아 수가
          필요한 조건만 확인되지 않습니다.
        </p>
      </div>
      {stored ? (
        <div className="unborn-stored">
          <p>태아 수 저장에 동의했습니다.</p>
          <button type="button" disabled={disabled} onClick={() => void withdraw()}>
            동의 철회하고 지우기
          </button>
        </div>
      ) : (
        <div className="confirm-answers">
          <label>
            <input
              ref={consent}
              type="checkbox"
              aria-describedby={`${id}-notice`}
              checked={agreed}
              disabled={disabled}
              onChange={({ target }) => {
                setChecked(target.checked);
                setResult('');
                if (!target.checked) onChange(null);
              }}
            />
            태아 수를 저장하고 자격 분석에 쓰는 데 동의합니다 (선택)
          </label>
        </div>
      )}
      <p role="status">{result}</p>
      {agreed && (
        <div className="text-field">
          <label htmlFor={`${id}-count`}>태아 수</label>
          <select
            id={`${id}-count`}
            disabled={disabled}
            value={value ?? ''}
            onChange={({ target }) => onChange(target.value === '' ? null : Number(target.value))}
          >
            <option value="">입력하지 않음</option>
            {counts.map((count) => (
              <option key={count} value={count}>
                {count}명
              </option>
            ))}
          </select>
        </div>
      )}
    </div>
  );
}
