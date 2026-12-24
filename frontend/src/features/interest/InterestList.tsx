import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';
import { Link } from 'react-router';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { interestPageQuery, noticeDetailQuery, type InterestView } from '../../shared/api/queries';
import type { Interest } from '../../shared/api/types';
import { regionName } from '../../shared/domain/labels';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { statusNames } from './names';

const removeError = (error: unknown) => errorMessage(error, {}, '즐겨찾기를 해제하지 못했습니다.');

function Row({ interest, onRemoved }: { interest: Interest; onRemoved: () => void }) {
  const { announcementId: id, status, bookmarked } = interest;
  // 관심 목록 응답에는 공고 이름이 없어 공고마다 상세를 조회합니다.
  const { data: notice, isFetching } = useQuery(noticeDetailQuery(id));
  const { busy, error, run } = useAction(removeError);
  const title = notice?.title ?? `공고 ${id}`;
  return (
    <li className="interest-row">
      <div>
        {notice ? (
          <small>
            {regionName[notice.region]} · 모집공고일 {notice.noticeDate ?? '미확인'}
          </small>
        ) : (
          <small>
            {isFetching ? '공고 이름을 불러오고 있습니다.' : '공고 이름을 불러오지 못했습니다.'}
          </small>
        )}
        <Link to={`/notice/${id}`}>{title}</Link>
        {status !== 'INTERESTED' && <span className="interest-status">{statusNames[status]}</span>}
        {notice?.sourceStatus === 'CANCELED_CONFIRMED' && <strong>취소된 공고</strong>}
      </div>
      {bookmarked && (
        <button
          type="button"
          disabled={busy}
          aria-label={`${title} 즐겨찾기 해제`}
          onClick={() =>
            void run(async () => {
              await request('removeInterest', { params: { announcementId: id } });
              onRemoved();
            })
          }
        >
          해제
        </button>
      )}
      {error && <ErrorFeedback message={error} />}
    </li>
  );
}

const emptyTexts: Record<InterestView, string> = {
  BOOKMARKED: '즐겨찾기한 공고가 없습니다.',
  APPLICATIONS: '남긴 신청 기록이 없습니다.',
};

interface Props {
  view: InterestView;
  page: number;
  onPage: (page: number, options?: { replace: boolean }) => void;
}

export function InterestList({ view, page, onPage }: Props) {
  const { data, error, isFetching, refetch } = useQuery(interestPageQuery(view, page));
  // 마지막 쪽의 공고를 모두 해제했거나 주소의 쪽 번호가 너무 크면 마지막 쪽으로 한 번에 옮깁니다.
  const beyond = data !== undefined && data.items.length === 0 && page > 0;
  const last = data ? Math.max(Math.ceil(data.totalElements / data.size) - 1, 0) : 0;
  useEffect(() => {
    if (beyond && !isFetching) onPage(Math.min(last, page - 1), { replace: true });
  }, [beyond, isFetching, last, onPage, page]);

  if (error && !isFetching) {
    return (
      <ErrorFeedback message={errorMessage(error, {}, '관심 공고를 불러오지 못했습니다.')}>
        <button type="button" onClick={() => void refetch()}>
          다시 조회
        </button>
      </ErrorFeedback>
    );
  }
  if (!data || beyond) return <LoadingRows />;
  if (!data.items.length) {
    return (
      <section className="form-panel">
        <p>{emptyTexts[view]}</p>
        <Link to="/explore">공고 둘러보기</Link>
      </section>
    );
  }
  return (
    <>
      <ul className="interest-list" aria-busy={isFetching || undefined}>
        {data.items.map((interest) => (
          <Row key={interest.announcementId} interest={interest} onRemoved={() => void refetch()} />
        ))}
      </ul>
      {last > 0 && (
        <nav className="notice-pages" aria-label="관심 공고 쪽">
          <button type="button" disabled={page === 0} onClick={() => onPage(page - 1)}>
            이전
          </button>
          <span>
            {page + 1} / {last + 1}
          </span>
          <button type="button" disabled={page >= last} onClick={() => onPage(page + 1)}>
            다음
          </button>
        </nav>
      )}
    </>
  );
}
