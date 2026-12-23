import { Link } from 'react-router';
import { useInspectionContext } from '../shared/inspection/port';
import { ProfileLink } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

export function GuidePage() {
  return (
    <>
      <PageHeading
        title="청약 신청 안내"
        description="공식 모집공고를 기준으로 신청 절차와 필요 서류를 확인하세요."
      />
      <ol className="guide">
        <li>모집공고에서 신청 자격, 공급 유형과 일정을 확인합니다.</li>
        <li>공고에 안내된 공식 접수처에서 해당 기간에 신청합니다.</li>
        <li>당첨자 발표와 서류 제출, 계약 일정을 확인합니다.</li>
      </ol>
    </>
  );
}

/** 회원 화면(#199)을 연결하기 전까지 보여주는 안내입니다. */
export function AccountPage({ title }: { title: string }) {
  useInspectionContext(['account']);
  return (
    <>
      <PageHeading title={title} description="회원 인증 연동 준비 중입니다." />
      <ProfileLink>비회원 청약 정보 입력</ProfileLink>
    </>
  );
}

export function SavedPage() {
  useInspectionContext(['interests', 'account']);
  return (
    <>
      <PageHeading title="즐겨찾기" description="관심 공고와 신청 현황을 모아보는 공간입니다." />
      <section className="form-panel">
        <h2>즐겨찾기 준비 중</h2>
        <p>회원 인증과 저장 기능이 연결되면 사용할 수 있습니다.</p>
        <Link to="/explore">공고 둘러보기</Link>
      </section>
    </>
  );
}

export function DashboardPage() {
  useInspectionContext(['dashboard', 'interests', 'notifications']);
  return (
    <>
      <PageHeading
        title="내 청약 준비"
        description="청약 정보와 관심 공고, 알림을 한 곳에서 확인하는 화면입니다."
      />
      <div className="detail-grid">
        <section>
          <h2>내 답변</h2>
          <p>이 브라우저에서 이전에 저장한 답변을 복원할 수 있습니다.</p>
          <ProfileLink>내 청약 정보</ProfileLink>
        </section>
        <section>
          <h2>관심 공고</h2>
          <p>관심 공고 저장 기능을 준비 중입니다.</p>
          <Link to="/explore">공고 탐색</Link>
        </section>
        <section>
          <h2>맞춤형 알림</h2>
          <p>회원 인증과 알림 기능을 준비 중입니다.</p>
          <Link to="/account">회원 서비스</Link>
        </section>
      </div>
    </>
  );
}
