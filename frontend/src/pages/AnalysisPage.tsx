import { useQuery } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Link, useNavigate, useParams } from 'react-router';
import { AnalysisForm } from '../features/analysis/AnalysisForm';
import { AnalysisLookup } from '../features/analysis/AnalysisLookup';
import { noticeDetailQuery } from '../shared/api/queries';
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
  const { data: notice, error, isFetching, refetch } = useQuery(noticeDetailQuery(id));

  if (isFetching) {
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
    return <p className="note">확인된 공급 유형이 없어 분석할 수 없습니다.</p>;
  }
  return (
    <AnalysisForm
      notice={notice}
      supplyId={supplyId}
      modelId={modelId}
      onSelect={(selection) => {
        const path = ['/analysis', id, selection.supplyId, selection.modelId].filter(Boolean);
        void navigate(path.join('/'), keepView);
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
