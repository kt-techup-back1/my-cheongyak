import { Link, useLocation, useNavigate } from 'react-router';
import { useNoticeSearch } from '../features/explore/search';
import { ProfileForm } from '../features/profile/ProfileForm';
import { isDraftEnabled } from '../shared/config/runtime';
import { useAuth } from '../shared/auth/AuthProvider';
import { useInspectionContext } from '../shared/inspection/port';
import type { ReturnState } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';
import { ProfileDetailsPage, ProfileEditPage, ProfileImportPage } from './MemberProfilePages';

function ProfileUnavailable() {
  useInspectionContext(['draft']);
  return (
    <>
      <PageHeading
        title="내 청약 정보"
        description="이 환경에서는 비회원 답변을 저장하거나 복원할 수 없습니다."
      />
      <Link className="button" to="/guide">
        청약 신청 안내
      </Link>
    </>
  );
}

const Restoring = () => (
  <PageHeading title="내 청약 정보" description="로그인 상태를 확인하고 있습니다." />
);

export function ProfileDetailsRoute() {
  const { status } = useAuth();
  if (!isDraftEnabled()) return <ProfileUnavailable />;
  if (status === 'restoring') return <Restoring />;
  return <ProfileDetailsPage guest={status === 'signedOut'} />;
}

/** 회원 프로필도 비회원 답변과 같은 환경에서만 열립니다. */
export const ProfileEditRoute = () =>
  isDraftEnabled() ? <ProfileEditPage /> : <ProfileUnavailable />;
export const ProfileImportRoute = () =>
  isDraftEnabled() ? <ProfileImportPage /> : <ProfileUnavailable />;

export function ProfilePage(props: { restore?: boolean }) {
  const { status } = useAuth();
  if (!isDraftEnabled()) return <ProfileUnavailable />;
  if (status === 'signedIn') return <ProfileDetailsPage />;
  if (status === 'restoring') return <Restoring />;
  return <GuestProfilePage {...props} />;
}

function GuestProfilePage({ restore = false }: { restore?: boolean }) {
  const navigate = useNavigate();
  const { state } = useLocation() as { state: Partial<ReturnState> | null };
  const { update, markDraftSaved } = useNoticeSearch();

  const from = state?.returnTo ?? '/';
  const returnTo = from.startsWith('/profile') ? '/' : from;
  return (
    <ProfileForm
      restoreRequested={restore}
      returnTo={returnTo}
      onStored={() => {
        // 자격 분석에서 답변을 입력하러 왔다면 보던 분석으로 돌아가 최신 답변으로 다시 분석합니다.
        if (returnTo.startsWith('/analysis/')) {
          void navigate(returnTo);
          return;
        }
        markDraftSaved();
        update({ group: 'candidate' });
        void navigate('/explore');
      }}
    />
  );
}
