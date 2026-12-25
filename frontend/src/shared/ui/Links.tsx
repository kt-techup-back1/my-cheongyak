import type { ReactNode } from 'react';
import { Link, useLocation, type Location } from 'react-router';
import { isSignInEnabled } from '../config/runtime';
import { safeExternalUrl } from '../lib/links';

export function ExternalLink({ url, children }: { url?: string | null; children: ReactNode }) {
  const href = safeExternalUrl(url);
  return href ? (
    <a href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  ) : null;
}

/** 입력하던 내용은 화면 메모리에만 있으므로, 잃지 않도록 처리방침은 항상 새 창으로 엽니다. */
export const PrivacyLink = () => (
  <Link to="/privacy" target="_blank" rel="noopener">
    개인정보 처리방침(새 창)
  </Link>
);

export function BackLink({ to, children }: { to: string; children: string }) {
  return (
    <Link className="back" to={to}>
      ← {children}
    </Link>
  );
}

/** 볼일을 마친 뒤 돌아올 화면입니다. */
export interface ReturnState {
  returnTo: string;
}

interface ProfileLinkProps {
  restore?: boolean;
  className?: string;
  id?: string;
  children: ReactNode;
}

/** 답변 입력을 닫거나 저장한 뒤 돌아올 화면을 방문 기록에 남깁니다. 새로고침해도 유지됩니다. */
export function ProfileLink({ restore = false, ...props }: ProfileLinkProps) {
  const { pathname, search } = useLocation();
  const state: ReturnState = { returnTo: pathname + search };
  return <Link {...props} to={restore ? '/profile/restore' : '/profile'} state={state} />;
}

interface ProfileQuestionLinkProps {
  /** 내 청약 정보의 항목과 질문입니다. 예: 'basic', 'birthDate' */
  section: string;
  question: string;
  children: ReactNode;
}

/** 질문 하나에 바로 답하고, 저장하면 보던 화면으로 돌아옵니다. */
export function ProfileQuestionLink({ section, question, children }: ProfileQuestionLinkProps) {
  const { pathname, search } = useLocation();
  const state: ReturnState = { returnTo: pathname + search };
  return (
    <Link to={`/profile/edit/${section}?${new URLSearchParams({ question })}`} state={state}>
      {children}
    </Link>
  );
}

interface AccountLinkProps {
  to?: '/account' | '/account/password' | '/signup';
  className?: string;
  children: ReactNode;
}

const accountScreens = ['/account', '/account/password', '/signup'];

/** 로그인한 뒤 돌아올 화면을 남깁니다. 로그인과 가입을 오가도 처음 보던 화면을 기억합니다. */
export function AccountLink({ to = '/account', ...props }: AccountLinkProps) {
  const { pathname, search, state } = useLocation() as Location<ReturnState | null>;
  const returnTo = accountScreens.includes(pathname) ? state?.returnTo : pathname + search;
  // 계정 화면으로 가는 길은 모두 이 링크를 거칩니다.
  if (!isSignInEnabled()) return null;
  return <Link {...props} to={to} state={returnTo ? { returnTo } : null} />;
}
