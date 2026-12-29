import { useNavigate } from 'react-router';
import { EmailConfirm } from '../features/account/EmailConfirm';
import { PasswordResetForm } from '../features/account/PasswordResetForm';
import { useAuth } from '../shared/auth/AuthProvider';
import { isEmailEnabled, isSignInEnabled } from '../shared/config/runtime';
import { useInspectionContext } from '../shared/inspection/port';
import { AccountLink } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';
import { ExploreLink } from '../shared/ui/SignInClosed';

/**
 * 메일의 /#reset-password/{토큰}, /#verify-email/{토큰} 링크를 처리합니다. 토큰은 주소 조각에서만 읽고
 * 화면·경로·저장소에 옮기지 않으며, 다 쓰면 방문 기록에서 링크를 지웁니다.
 */
export function MailLinkPage({ hash }: { hash: string }) {
  const navigate = useNavigate();
  const { signOut } = useAuth();
  const [kind, token = ''] = hash.slice(1).split('/');
  const reset = kind === 'reset-password';
  useInspectionContext([reset ? 'confirmPasswordReset' : 'confirmEmailVerification']);

  const finish = (done: 'password' | 'verified') =>
    void navigate('/account', { replace: true, state: { done } });
  const title = reset ? '새 비밀번호 정하기' : '이메일 확인';

  if (!/^[A-Za-z0-9_-]{43}$/.test(token)) {
    const canResend = isEmailEnabled();
    return (
      <>
        <PageHeading
          title={title}
          description="링크가 올바르지 않습니다. 메일의 링크를 끝까지 복사했는지 확인해 주세요."
        />
        {!isSignInEnabled() && <ExploreLink />}
        <AccountLink to={reset && canResend ? '/account/password' : '/account'}>
          {!canResend
            ? '내 계정으로 가기'
            : reset
              ? '재설정 메일 다시 받기'
              : '내 계정에서 다시 받기'}
        </AccountLink>
      </>
    );
  }
  return (
    <>
      <PageHeading
        title={title}
        description={
          reset
            ? '비밀번호를 바꾸면 모든 기기에서 로그아웃됩니다.'
            : '버튼을 누르면 이 이메일이 본인 것임을 확인합니다.'
        }
      />
      <section className="form-panel">
        {reset ? (
          <PasswordResetForm
            token={token}
            onChanged={() => {
              signOut();
              finish('password');
            }}
          />
        ) : (
          <EmailConfirm token={token} onConfirmed={() => finish('verified')} />
        )}
      </section>
    </>
  );
}
