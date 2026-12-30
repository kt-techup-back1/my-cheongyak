import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { AnalysisForm } from '../features/analysis/AnalysisForm';
import { AnalysisLookup } from '../features/analysis/AnalysisLookup';
import { guestSource, memberSource } from '../features/member-profile/source';
import { noticeDetailQuery } from '../shared/api/queries';
import { useAuth } from '../shared/auth/AuthProvider';
import { isDraftEnabled } from '../shared/config/runtime';
import { useInspectionContext } from '../shared/inspection/port';
import { keepView } from '../shared/lib/keep-view';
import { ErrorFeedback, LoadingRows } from '../shared/ui/Feedback';
import { BackLink } from '../shared/ui/Links';
import { PageHeading } from '../shared/ui/PageHeading';
import { noticeErrorMessage } from './notice-error';

function NoticeAnalysis({ id }: { id: string }) {
  const { supplyId, modelId } = useParams();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const { status } = useAuth();
  const source = status === 'signedIn' ? memberSource : guestSource;
  // 명의 선택과 질문 링크에 씁니다. 조회하지 못해도 본인 명의 분석은 할 수 있습니다.
  const profile = useQuery({ ...source.query(), enabled: status !== 'restoring' });
  const comparesPartner = (profile.data?.applyingWith ?? 'ALONE') !== 'ALONE';
  const { data: notice, error, isFetching, refetch } = useQuery(noticeDetailQuery(id));

  if (isFetching || status === 'restoring' || profile.isPending) {
    return (
      <>
        <p role="status">공고를 불러오고 있습니다.</p>
        <LoadingRows />
      </>
    );
  }
  if (error || !notice) {
    return (
      <>
        <ErrorFeedback message={noticeErrorMessage(error)}>
          <button type="button" onClick={() => void refetch()}>
            다시 조회
          </button>
        </ErrorFeedback>
        <Link to="/analysis">다른 공고 번호 입력</Link>
      </>
    );
  }
  if (!notice.supplies.length) {
    return (
      <>
        <p className="analysis-notice">{notice.title}</p>
        <p className="note">확인된 공급 유형이 없어 분석할 수 없습니다.</p>
      </>
    );
  }
  return (
    <AnalysisForm
      notice={notice}
      supplyId={supplyId}
      modelId={modelId}
      applicant={comparesPartner && params.get('applicant') === 'SPOUSE' ? 'SPOUSE' : 'SELF'}
      profile={profile.data ?? {}}
      sections={source.sections()}
      guest={source.kind === 'guest'}
      comparesPartner={comparesPartner}
      onSelect={(selection) => {
        const path = ['/analysis', id, selection.supplyId, selection.modelId].filter(Boolean);
        const query = selection.applicant === 'SPOUSE' ? '?applicant=SPOUSE' : '';
        void navigate(path.join('/') + query, keepView);
      }}
    />
  );
}

export function AnalysisPage() {
  const { noticeId } = useParams();
  const navigate = useNavigate();
  useInspectionContext(['eligibility']);

  const page = (content: ReactNode, back?: ReactNode) => (
    <>
      {back}
      <PageHeading
        title="청약 자격 분석"
        description="저장한 답변과 공고의 조건을 하나씩 비교합니다."
      />
      {content}
    </>
  );
  if (!isDraftEnabled()) {
    return page(
      <>
        <p className="note">이 환경에서는 자격 분석을 사용할 수 없습니다.</p>
        <Link to="/explore">공고 둘러보기</Link>
      </>,
    );
  }
  if (!noticeId || !/^\d+$/.test(noticeId)) {
    return page(<AnalysisLookup onLookup={(id) => void navigate(`/analysis/${id}`)} />);
  }
  return page(
    <NoticeAnalysis id={noticeId} />,
    <BackLink to={`/notice/${noticeId}`}>공고 상세</BackLink>,
  );
}
