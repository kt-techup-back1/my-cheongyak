import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router';
import { depositAgainReason, needsDepositAgain } from '../features/member-profile/model';
import { ImportDraft } from '../features/member-profile/ImportDraft';
import { PreferencesForm } from '../features/member-profile/PreferencesForm';
import { ProfileOverview } from '../features/member-profile/ProfileOverview';
import { SectionForm } from '../features/member-profile/SectionForm';
import { isProfileSection, profileSections } from '../features/member-profile/sections';
import { profileQuery } from '../shared/api/queries';
import { MemberOnly } from '../shared/auth/MemberOnly';
import { useInspectionContext } from '../shared/inspection/port';
import { BackLink, type ReturnState } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';
import { MissingPage } from './MissingPage';

interface ProfileState extends Partial<ReturnState> {
  saved?: boolean;
  /** 로그인·가입 화면에서 저장에 동의했습니다. */
  consented?: boolean;
}
const useProfileState = () => (useLocation() as { state: ProfileState | null }).state ?? {};

const returnLabel = (address: string) =>
  address.startsWith('/analysis/') ? '보던 분석으로 돌아가기' : '보던 화면으로 돌아가기';

export function MemberProfilePage() {
  const { returnTo: from, saved } = useProfileState();
  const returnTo = from && !from.startsWith('/profile') && from !== '/account' ? from : undefined;
  useInspectionContext(['profile', 'preferences', 'replaceProfile', 'replacePreferences']);
  return (
    <>
      <PageHeading
        title="내 청약 정보"
        description="아는 것만 답해도 됩니다. 답하지 않은 항목은 판단하지 않고 분석 결과에 남겨 둡니다."
      />
      {saved && (
        <p className="note" role="status">
          저장했습니다.
        </p>
      )}
      {returnTo && (
        <p className="links">
          <Link className="button" to={returnTo}>
            {returnLabel(returnTo)}
          </Link>
        </p>
      )}
      <ProfileOverview returnTo={returnTo} />
    </>
  );
}

export function ProfileEditPage() {
  const { section } = useParams();
  const [params] = useSearchParams();
  const { returnTo } = useProfileState();
  const navigate = useNavigate();
  useInspectionContext(['replaceProfile', 'replacePreferences', 'profile', 'preferences']);

  const preferences = section === 'preferences';
  if (!preferences && !isProfileSection(section)) return <MissingPage />;
  const title = preferences ? '선호' : profileSections[section];
  const question = params.get('question');
  function finish() {
    // 분석 결과의 질문에서 왔다면 바로 그 분석으로 돌아가 최신 답변으로 다시 분석합니다.
    if (question && returnTo) void navigate(returnTo);
    else void navigate('/profile', { state: { saved: true, returnTo } satisfies ProfileState });
  }
  return (
    <MemberOnly title={title}>
      <BackLink to="/profile">내 청약 정보</BackLink>
      <PageHeading title={title} description="모르는 질문은 비워 두고 저장해도 됩니다." />
      <section className="form-panel">
        {preferences ? (
          <PreferencesForm onSaved={finish} />
        ) : (
          <SectionForm section={section} question={question} onSaved={finish} />
        )}
      </section>
    </MemberOnly>
  );
}

function ImportedDepositNote({ initiallyNeeded }: { initiallyNeeded: boolean }) {
  const profile = useQuery(profileQuery());
  const needed =
    profile.isFetching || profile.isError || profile.isPending
      ? initiallyNeeded
      : needsDepositAgain(profile.data.subscriptionAccount);
  if (!needed) return null;
  return (
    <p className="note">
      {profile.isError && <span>옮긴 정보를 다시 불러오지 못했습니다. </span>}
      {depositAgainReason}
    </p>
  );
}

export function ProfileImportPage() {
  const { returnTo, consented = false } = useProfileState();
  const [depositNeeded, setDepositNeeded] = useState<boolean>();
  useInspectionContext(['importDraft']);
  const title = '저장한 답변 가져오기';
  if (depositNeeded !== undefined) {
    return (
      <>
        <PageHeading title={title} description="저장한 답변을 계정으로 옮겼습니다." />
        <ImportedDepositNote initiallyNeeded={depositNeeded} />
        <p className="links">
          {returnTo && (
            <Link className="button" to={returnTo}>
              {returnLabel(returnTo)}
            </Link>
          )}
          <Link className={returnTo ? undefined : 'button'} to="/profile">
            내 청약 정보 보기
          </Link>
        </p>
      </>
    );
  }
  return (
    <MemberOnly title={title}>
      <PageHeading
        title={title}
        description="로그인하기 전에 이 브라우저에서 답한 내용을 계정에 저장합니다."
      />
      <ImportDraft
        consented={consented}
        onImported={(profile) => setDepositNeeded(needsDepositAgain(profile.subscriptionAccount))}
      />
      <p className="links">
        <Link to={returnTo ?? '/profile'}>옮기지 않고 계속하기</Link>
      </p>
    </MemberOnly>
  );
}
