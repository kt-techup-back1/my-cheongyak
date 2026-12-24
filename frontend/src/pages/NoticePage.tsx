import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useParams } from 'react-router';
import { InterestPanel } from '../features/interest/InterestPanel';
import { NoticeDetail } from '../features/notice/NoticeDetail';
import { noticeDetailQuery, preferencesQuery } from '../shared/api/queries';
import { useAuth } from '../shared/auth/AuthProvider';
import { isDraftEnabled } from '../shared/config/runtime';
import { inspection, useInspectionContext } from '../shared/inspection/port';
import { animatePage } from '../shared/lib/motion';
import { ErrorFeedback, LoadingRows } from '../shared/ui/Feedback';
import { BackLink } from '../shared/ui/Links';
import { MissingPage } from './MissingPage';
import { noticeErrorMessage } from './notice-error';

function NoticeContent({ id }: { id: string }) {
  const { data, error, isFetching, refetch } = useQuery(noticeDetailQuery(id));
  const { status } = useAuth();
  // 시설 순서에만 씁니다. 조회하지 못해도 기본 순서로 보여줍니다.
  const preferences = useQuery({
    ...preferencesQuery(),
    enabled: isDraftEnabled() && status === 'signedIn',
  });
  const load = () => void refetch();
  useInspectionContext(
    [
      'detail',
      'interests',
      'saveInterest',
      'facilities',
      'walkingRoute',
      'map',
      'eligibility',
      'finance',
    ],
    {
      detail: load,
    },
  );
  const message = error ? noticeErrorMessage(error) : undefined;

  useEffect(() => {
    if (isFetching) return;
    if (message) {
      inspection.result('detail', message);
      return;
    }
    inspection.result('detail', '공고명, 주소, 일정과 주택형을 상세 화면에 표시했습니다.');
    animatePage(document.querySelector('main'));
  }, [isFetching, message]);

  if (isFetching || message || !data) {
    return (
      <>
        <BackLink to="/explore">공고 탐색</BackLink>
        <h1>공고 상세</h1>
        {message && !isFetching ? (
          <ErrorFeedback message={message}>
            <button type="button" onClick={load}>
              다시 조회
            </button>
          </ErrorFeedback>
        ) : (
          <>
            <p role="status">공고를 불러오고 있습니다.</p>
            <LoadingRows />
          </>
        )}
      </>
    );
  }
  return (
    <>
      <BackLink to="/explore">공고 탐색</BackLink>
      <NoticeDetail
        notice={data}
        preferredFacilities={preferences.data?.facilityCategories ?? []}
        // 회원 개인 API는 비회원 답변과 같은 환경에서만 열립니다.
        interest={isDraftEnabled() && <InterestPanel key={id} noticeId={id} />}
      />
    </>
  );
}

export function NoticePage() {
  const { noticeId = '' } = useParams();
  return /^\d+$/.test(noticeId) ? <NoticeContent id={noticeId} /> : <MissingPage />;
}
