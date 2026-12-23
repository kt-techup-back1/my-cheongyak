import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { useAuth } from '../../shared/auth/AuthProvider';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';

/** 서버 세션이 남아 있는데 로그아웃한 것처럼 보이지 않도록, 실패하면 로그인 상태를 그대로 둡니다. */
export function LogoutButton() {
  const { signOut } = useAuth();
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, {}, '로그아웃하지 못했습니다. 연결을 확인하고 다시 눌러 주세요.'),
  );
  const logout = () =>
    run(async () => {
      await request('logout');
      signOut();
    });
  return (
    <>
      <button type="button" disabled={busy} onClick={() => void logout()}>
        로그아웃
      </button>
      {error && <ErrorFeedback message={error} />}
    </>
  );
}
