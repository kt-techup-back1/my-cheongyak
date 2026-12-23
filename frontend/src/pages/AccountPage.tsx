import { Link, Navigate, useLocation, useNavigate } from 'react-router';
import { LoginForm } from '../features/account/LoginForm';
import { LogoutButton } from '../features/account/LogoutButton';
import { SignUpForm } from '../features/account/SignUpForm';
import { useAuth } from '../shared/auth/AuthProvider';
import { useInspectionContext } from '../shared/inspection/port';
import { AccountLink, type ReturnState } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

interface AccountState extends Partial<ReturnState> {
  /** 방금 가입을 마치고 왔습니다. */
  joined?: boolean;
}

const useAccountState = () => (useLocation() as { state: AccountState | null }).state ?? {};

function AccountHome({ returnTo, joined }: AccountState) {
  return (
    <>
      <PageHeading title="내 계정" description="로그인 정보와 회원 기능을 관리합니다." />
      {joined && <p className="note">가입을 마쳤습니다. 지금 로그인되어 있습니다.</p>}
      {returnTo && (
        <p className="links">
          <Link className="button" to={returnTo}>
            보던 화면으로 돌아가기
          </Link>
        </p>
      )}
      <section className="form-panel">
        <h2>로그인</h2>
        <p>공용 기기라면 다 쓴 뒤 로그아웃해 주세요.</p>
        <LogoutButton />
      </section>
    </>
  );
}

export function AccountPage() {
  const { status } = useAuth();
  const { returnTo, joined } = useAccountState();
  const navigate = useNavigate();
  useInspectionContext(['login', 'logout']);

  if (status === 'signedIn') return <AccountHome returnTo={returnTo} joined={joined} />;
  if (status === 'restoring') {
    return <PageHeading title="내 계정" description="로그인 상태를 확인하고 있습니다." />;
  }
  return (
    <>
      <PageHeading
        title="로그인"
        description="청약 정보와 관심 공고를 계정에 저장해 이어서 볼 수 있습니다."
      />
      {joined && (
        <p className="note" role="status">
          가입을 마쳤습니다. 로그인해 주세요.
        </p>
      )}
      <section className="form-panel">
        <LoginForm onSignedIn={() => returnTo && void navigate(returnTo, { replace: true })} />
      </section>
      <p className="links">
        <AccountLink to="/signup">회원가입</AccountLink>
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
              state: { returnTo, joined: true },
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
