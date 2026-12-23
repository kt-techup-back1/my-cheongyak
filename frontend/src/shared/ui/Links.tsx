import type { ReactNode } from 'react';
import { Link, useLocation } from 'react-router';
import { safeExternalUrl } from '../lib/links';

export function ExternalLink({ url, children }: { url?: string | null; children: ReactNode }) {
  const href = safeExternalUrl(url);
  return href ? (
    <a href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  ) : null;
}

export function BackLink({ to, children }: { to: string; children: string }) {
  return (
    <Link className="back" to={to}>
      ← {children}
    </Link>
  );
}

export interface ProfileLinkState {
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
  const { pathname } = useLocation();
  const state: ProfileLinkState = { returnTo: pathname };
  return <Link {...props} to={restore ? '/profile/restore' : '/profile'} state={state} />;
}
