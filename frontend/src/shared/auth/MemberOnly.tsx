import { Fragment, type ReactNode } from 'react';
import { isSignInEnabled } from '../config/runtime';
import { AccountLink } from '../ui/Links';
import { PageHeading } from '../ui/PageHeading';
import { SignInClosed } from '../ui/SignInClosed';
import { useAuth } from './AuthProvider';

interface Props {
  title: string;
  children: ReactNode;
}

/** 회원 화면입니다. 비회원에게는 로그인한 뒤 이 화면으로 돌아오는 길을 안내합니다. */
export function MemberOnly({ title, children }: Props) {
  const { status, session } = useAuth();
  if (!isSignInEnabled()) return <SignInClosed title={title} />;
  if (status === 'signedIn') return <Fragment key={session}>{children}</Fragment>;
  return (
    <>
      <PageHeading
        title={title}
        description={
          status === 'restoring'
            ? '로그인 상태를 확인하고 있습니다.'
            : '로그인하면 사용할 수 있습니다.'
        }
      />
      {status === 'signedOut' && (
        <p className="links">
          <AccountLink className="button">로그인</AccountLink>
          <AccountLink to="/signup">회원가입</AccountLink>
        </p>
      )}
    </>
  );
}
