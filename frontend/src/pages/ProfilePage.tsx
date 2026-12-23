import { Link, useLocation, useNavigate } from 'react-router';
import { useNoticeSearch } from '../features/explore/search';
import { ProfileForm } from '../features/profile/ProfileForm';
import { isDraftEnabled } from '../shared/config/runtime';
import { useInspectionContext } from '../shared/inspection/port';
import type { ProfileLinkState } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';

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

export function ProfilePage({ restore = false }: { restore?: boolean }) {
  const navigate = useNavigate();
  const { state } = useLocation() as { state: Partial<ProfileLinkState> | null };
  const { update, markDraftSaved } = useNoticeSearch();
  if (!isDraftEnabled()) return <ProfileUnavailable />;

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
