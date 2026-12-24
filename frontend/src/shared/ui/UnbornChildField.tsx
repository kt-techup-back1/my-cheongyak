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
        <p>
          <strong>태아 수는 건강에 관한 민감정보일 수 있어 따로 동의를 받습니다.</strong>
        </p>
        <dl>
          <dt>목적</dt>
          <dd>다자녀·신생아 특별공급처럼 태아를 자녀로 세는 조건의 분석</dd>
          <dt>항목</dt>
          <dd>태아 수. 임신확인서나 병원 정보는 받지 않습니다.</dd>
          <dt>보유 기간</dt>
          <dd>{retention}</dd>
          <dt>거부할 권리</dt>
          <dd>
            동의하지 않아도 다른 답변 저장과 분석을 그대로 쓸 수 있습니다. 태아 수가 필요한 조건만
            &quot;답변 없음&quot;으로 남습니다. 동의한 뒤에도 언제든 철회할 수 있습니다.
          </dd>
        </dl>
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
            태아 수 저장에 동의합니다 (선택)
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
