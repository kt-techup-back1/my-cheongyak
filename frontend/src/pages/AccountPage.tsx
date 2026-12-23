import { Link, Navigate, useLocation, useNavigate } from 'react-router';
import { EmailVerification } from '../features/account/EmailVerification';
import { LoginForm } from '../features/account/LoginForm';
import { LogoutButton } from '../features/account/LogoutButton';
import { PasswordResetRequest } from '../features/account/PasswordResetRequest';
import { SignUpForm } from '../features/account/SignUpForm';
import { useAuth } from '../shared/auth/AuthProvider';
import { useInspectionContext } from '../shared/inspection/port';
import { AccountLink, type ReturnState } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

interface AccountState extends Partial<ReturnState> {
  /** 방금 마친 일입니다. 다음에 할 일과 함께 한 번 알립니다. */
  done?: 'joined' | 'password' | 'verified';
}

const doneMessages: Record<NonNullable<AccountState['done']>, string> = {
  joined: '가입을 마쳤습니다.',
  password: '비밀번호를 바꿨습니다. 모든 기기에서 로그아웃했습니다.',
  verified: '이메일을 확인했습니다.',
};

const useAccountState = () => (useLocation() as { state: AccountState | null }).state ?? {};

function AccountHome({ returnTo, done }: AccountState) {
  return (
    <>
      <PageHeading title="내 계정" description="로그인 정보와 회원 기능을 관리합니다." />
      {done && (
        <p className="note" role="status">
          {doneMessages[done]}
        </p>
      )}
      {returnTo && (
        <p className="links">
          <Link className="button" to={returnTo}>
            보던 화면으로 돌아가기
          </Link>
        </p>
      )}
      <div className="detail-grid">
        <section>
          <h2>이메일 확인</h2>
          <EmailVerification />
        </section>
        <section>
          <h2>비밀번호</h2>
          <p>메일로 받은 링크에서 바꿉니다. 바꾸면 모든 기기에서 로그아웃됩니다.</p>
          <Link to="/account/password">비밀번호 바꾸기</Link>
        </section>
        <section>
          <h2>로그아웃</h2>
          <p>공용 기기라면 다 쓴 뒤 로그아웃해 주세요.</p>
          <LogoutButton />
        </section>
      </div>
    </>
  );
}

export function AccountPage() {
  const { status } = useAuth();
  const { returnTo, done } = useAccountState();
  const navigate = useNavigate();
  useInspectionContext(['login', 'logout', 'requestEmailVerification']);

  if (status === 'signedIn') return <AccountHome returnTo={returnTo} done={done} />;
  if (status === 'restoring') {
    return <PageHeading title="내 계정" description="로그인 상태를 확인하고 있습니다." />;
  }
  return (
    <>
      <PageHeading
        title="로그인"
        description="청약 정보와 관심 공고를 계정에 저장해 이어서 볼 수 있습니다."
      />
      {done && (
        <p className="note" role="status">
          {doneMessages[done]} 로그인해 주세요.
        </p>
      )}
      <section className="form-panel">
        <LoginForm onSignedIn={() => returnTo && void navigate(returnTo, { replace: true })} />
      </section>
      <p className="links">
        <AccountLink to="/signup">회원가입</AccountLink>
        <AccountLink to="/account/password">비밀번호를 잊었어요</AccountLink>
      </p>
    </>
  );
}

export function SignUpPage() {
  const { status } = useAuth();
  const { returnTo } = useAccountState();
  const navigate = useNavigate();
  useInspectionContext(['signUp', 'login']);

  if (status === 'signedIn') return <Navigate to="/account" replace state={{ returnTo }} />;
  return (
    <>
      <PageHeading title="회원가입" description="이메일로 가입하고 청약 준비를 이어 가세요." />
      <section className="form-panel">
        <SignUpForm
          onJoined={() =>
            navigate('/account', {
              replace: true,
              flushSync: true,
              state: { returnTo, done: 'joined' },
            })
          }
        />
      </section>
      <p className="links">
        <AccountLink>이미 계정이 있어요</AccountLink>
      </p>
    </>
  );
}

export function PasswordResetRequestPage() {
  useInspectionContext(['requestPasswordReset']);
  return (
    <>
      <PageHeading
        title="비밀번호 재설정"
        description="가입한 이메일로 새 비밀번호를 정할 수 있는 링크를 보냅니다."
      />
      <section className="form-panel">
        <PasswordResetRequest />
      </section>
      <p className="links">
        <AccountLink>로그인으로 돌아가기</AccountLink>
      </p>
    </>
  );
}
