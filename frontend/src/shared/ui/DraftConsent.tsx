import type { GuestAnswers } from '../api/types';
import { isFamilyEnabled, isUnbornEnabled } from '../config/runtime';
import { hasFamilyAnswers } from '../domain/guest-answers';

interface Props {
  answers: GuestAnswers | undefined;
  checked: boolean;
  onChange: (checked: boolean) => void;
}

/** 비회원 답변 이관 동의입니다. 문구는 OpenAPI DraftImport.consent와 같아야 하고, 미리 선택하지 않습니다. */
export function DraftConsent({ answers, checked, onChange }: Props) {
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
      {answers && hasFamilyAnswers(answers) && (
        <p>
          {isFamilyEnabled()
            ? '배우자와 가족 정보도 함께 옮깁니다. 계정에서는 지우거나 계정을 삭제할 때까지 보관합니다.'
            : '지금은 가족 정보를 받지 않아, 전에 답한 가족 정보는 빼고 옮깁니다.'}
        </p>
      )}
      {answers?.unbornChildCount != null && (
        <p>
          {isUnbornEnabled()
            ? '따로 동의하고 답한 태아 수도 함께 옮깁니다. 계정에서는 직접 지우거나 탈퇴할 때까지 보관합니다. 옮기지 않으려면 먼저 답변 화면에서 동의를 철회해 주세요.'
            : '지금은 태아 수를 받지 않아, 전에 답한 태아 수는 빼고 옮깁니다.'}
        </p>
      )}
    </div>
  );
}
