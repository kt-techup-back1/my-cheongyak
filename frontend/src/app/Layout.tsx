import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Link, Navigate, Outlet, useLocation, useMatches, useNavigationType } from 'react-router';
import markUrl from '../shared/assets/mark.svg';
import { useAuth } from '../shared/auth/AuthProvider';
import { isDraftEnabled } from '../shared/config/runtime';
import { isKeptView } from '../shared/lib/keep-view';
import { animatePage } from '../shared/lib/motion';
import { AccountLink, PrivacyLink } from '../shared/ui/Links';
import { MailLinkPage } from '../pages/MailLinkPage';
import { fromLegacyAddress, isMailLink } from './legacy-address';

export interface RouteHandle {
  mainClass?: string;
  /** 답변 입력을 열지 않는 환경에서는 안내만 보여주므로 전용 배치를 쓰지 않습니다. */
  needsDraft?: boolean;
}

const menu = [
  { to: '/', label: '홈', sections: [''] },
  { to: '/explore', label: '공고 탐색', sections: ['explore', 'notice', 'example'] },
  { to: '/calendar', label: '청약 캘린더', sections: ['calendar'] },
  { to: '/dashboard', label: '내 청약 준비', sections: ['dashboard'] },
];

/** 화면이 바뀔 때마다 1씩 늘어납니다. 같은 화면의 선택을 주소에 남길 때는 그대로입니다. */
function useViewNumber(): number {
  const location = useLocation();
  const type = useNavigationType();
  const [view, setView] = useState({ pathname: location.pathname, number: 0 });
  if (view.pathname === location.pathname) return view.number;
  const number = isKeptView(location, type) ? view.number : view.number + 1;
  setView({ pathname: location.pathname, number });
  return number;
}

interface Props {
  tools?: ReactNode;
  aside?: ReactNode;
  notice?: ReactNode;
}

export function Layout({ tools, aside, notice }: Props) {
  const { status } = useAuth();
  const location = useLocation();
  const view = useViewNumber();
  const main = useRef<HTMLElement>(null);
  const handle = useMatches().at(-1)?.handle as RouteHandle | undefined;
  const mailLink = isMailLink(location);
  const section = mailLink ? 'mail-link' : (location.pathname.split('/')[1] ?? '');
  const moved = fromLegacyAddress(location);

  // 처음 열 때는 브라우저 기본 동작을 두고, 화면을 옮길 때만 본문 처음으로 초점을 옮깁니다.
  const shown = useRef(view);
  useEffect(() => {
    if (shown.current === view) return;
    shown.current = view;
    main.current?.focus({ preventScroll: true });
    window.scrollTo(0, 0);
    animatePage(main.current);
  }, [view]);

  if (moved !== null) return <Navigate to={moved} replace />;
  const mainClass = handle?.needsDraft && !isDraftEnabled() ? undefined : handle?.mainClass;
  return (
    <>
      <a
        className="skip"
        href="#main"
        onClick={(event) => {
          event.preventDefault();
          main.current?.focus();
        }}
      >
        본문 바로가기
      </a>
      {notice}
      <div className="variant-strip">
        <div className="variant-tools">{tools}</div>
      </div>
      <header className="site-header">
        <div className="header-inner">
          <Link to="/" className="brand">
            <img src={markUrl} width="34" height="34" alt="" />
            마이청약
          </Link>
          <nav aria-label="주 메뉴">
            {menu.map(({ to, label, sections }) => (
              <Link key={to} to={to} aria-current={sections.includes(section) ? 'page' : undefined}>
                {label}
              </Link>
            ))}
          </nav>
          <AccountLink className="header-account">
            {status === 'signedOut' ? '로그인' : '내 계정'}
          </AccountLink>
        </div>
      </header>
      <div className="service-workspace">
        <div className="service-content">
          <main ref={main} id="main" tabIndex={-1} className={mainClass}>
            {mailLink ? (
              <MailLinkPage key={location.hash} hash={location.hash} />
            ) : (
              <Outlet key={view} />
            )}
          </main>
        </div>
        {aside}
      </div>
      <footer className="site-footer">
        <Link to="/guide">청약 신청 안내</Link>
        <Link to="/dashboard">내 청약 준비</Link>
        <PrivacyLink />
      </footer>
    </>
  );
}
