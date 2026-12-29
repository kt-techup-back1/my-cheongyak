import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { isEmailEnabled } from '../../shared/config/runtime';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';

interface Props {
  token: string;
  onConfirmed: () => void;
}

/** 메일 보안 검사가 링크를 미리 열어도 한 번뿐인 토큰을 쓰지 않도록, 버튼을 눌러야 확인합니다. */
export function EmailConfirm({ token, onConfirmed }: Props) {
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, {
      400: `만료됐거나 이미 사용한 링크입니다.${isEmailEnabled() ? ' 내 계정에서 확인 메일을 다시 받아 주세요.' : ''}`,
    }),
  );
  const confirm = () =>
    run(async () => {
      await request('confirmEmailVerification', { body: { token } });
      onConfirmed();
    });
  return (
    <>
      <button className="button" type="button" disabled={busy} onClick={() => void confirm()}>
        이메일 확인하기
      </button>
      {error && <ErrorFeedback message={error} />}
    </>
  );
}
