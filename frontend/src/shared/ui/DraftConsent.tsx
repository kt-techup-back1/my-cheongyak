interface Props {
  checked: boolean;
  onChange: (checked: boolean) => void;
}

/** 비회원 답변 이관 동의입니다. 문구는 OpenAPI DraftImport.consent와 같아야 하고, 미리 선택하지 않습니다. */
export function DraftConsent({ checked, onChange }: Props) {
  return (
    <div className="confirm-answers">
      <label>
        <input
          type="checkbox"
          checked={checked}
          onChange={({ target }) => onChange(target.checked)}
        />
        입력하신 정보를 계정에 저장합니다
      </label>
      <p>
        이 브라우저에 저장한 답변을 옮깁니다. 선택하지 않아도 계속할 수 있고, 답변은 만료될 때까지
        남아 나중에 옮길 수 있습니다.
      </p>
    </div>
  );
}
