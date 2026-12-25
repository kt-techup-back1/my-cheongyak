import { Link } from 'react-router';
import { useAuth } from '../shared/auth/AuthProvider';
import { isSignInEnabled } from '../shared/config/runtime';
import { useInspectionContext } from '../shared/inspection/port';
import { ProfileLink } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

export function DashboardPage() {
  const guest = useAuth().status === 'signedOut';
  // 관심 공고는 회원 기능이라 가입·로그인을 닫은 환경에서는 알리지 않습니다.
  const member = isSignInEnabled();
  useInspectionContext(['dashboard', 'interests', 'notifications']);
  return (
    <>
      <PageHeading
        title="내 청약 준비"
        description={
          member
            ? '청약 정보와 관심 공고, 알림을 한 곳에서 확인하는 화면입니다.'
            : '청약 정보와 알림을 한 곳에서 확인하는 화면입니다.'
        }
      />
      <div className="detail-grid">
        <section>
          <h2>내 청약 정보</h2>
          <p>
            {guest
              ? '이 브라우저에 저장한 답변을 이어서 확인할 수 있습니다.'
              : '계정에 저장한 청약 정보를 확인하고 고칠 수 있습니다.'}
          </p>
          <ProfileLink>내 청약 정보</ProfileLink>
        </section>
        {member && (
          <section>
            <h2>관심 공고</h2>
            <p>
              {guest
                ? '로그인하면 공고를 즐겨찾기하고 신청 기록을 남길 수 있습니다.'
                : '즐겨찾기한 공고와 신청 기록을 모아 볼 수 있습니다.'}
            </p>
            <Link to="/saved">관심 공고 모아보기</Link>
          </section>
        )}
        <section>
          <h2>맞춤형 알림</h2>
          <p>알림 기능을 준비 중입니다.</p>
        </section>
      </div>
    </>
  );
}
