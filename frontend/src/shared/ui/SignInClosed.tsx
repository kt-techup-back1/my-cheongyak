import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { PageHeading } from './PageHeading';

export const ExploreLink = () => (
  <Link className="button" to="/explore">
    공고 탐색하기
  </Link>
);

/** 가입·로그인을 닫은 환경에서 로그인·가입·회원 화면 주소로 직접 들어온 사람에게 보여 줍니다. */
export function SignInClosed({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <>
      <PageHeading title={title} description="아직 열지 않은 기능입니다." />
      {children}
      <p className="links">
        <ExploreLink />
      </p>
    </>
  );
}
