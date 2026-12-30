import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { Link } from 'react-router';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { interestQuery } from '../../shared/api/queries';
import type { Interest, InterestStatus } from '../../shared/api/types';
import { useAuth } from '../../shared/auth/AuthProvider';
import { isSignInEnabled } from '../../shared/config/runtime';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { AccountLink } from '../../shared/ui/Links';
import { statusNames } from './names';

const saveError = (error: unknown) =>
  errorMessage(error, { 404: '공고를 찾을 수 없어 저장하지 못했습니다.' }, '저장하지 못했습니다.');

type Current = Pick<Interest, 'status' | 'bookmarked'>;

function Controls({ noticeId }: { noticeId: string }) {
  const statusId = useId();
  const queryClient = useQueryClient();
  const query = interestQuery(noticeId);
  const { data, error, isFetching, refetch } = useQuery(query);
  const [message, setMessage] = useState('');
  const { busy, error: failure, run } = useAction(saveError);

  if (error && !isFetching) {
    return (
      <ErrorFeedback message={errorMessage(error, {}, '관심 공고 정보를 불러오지 못했습니다.')}>
        <button type="button" onClick={() => void refetch()}>
          다시 조회
        </button>
      </ErrorFeedback>
    );
  }
  if (data === undefined) return <p role="status">관심 공고 정보를 불러오고 있습니다.</p>;
  const current: Current = {
    status: data?.status ?? 'INTERESTED',
    bookmarked: data?.bookmarked ?? false,
  };

  /** 서버가 저장한 뒤에만 화면을 바꿉니다. */
  const store = (next: Current, done: string) =>
    void run(async () => {
      setMessage('');
      if (current.bookmarked && !next.bookmarked) {
        await request('removeInterest', { params: { announcementId: noticeId } });
        queryClient.setQueryData(query.queryKey, (old) => old && { ...old, bookmarked: false });
      } else {
        const saved = await request('saveInterest', {
          params: { announcementId: noticeId },
          body: next,
        });
        queryClient.setQueryData(query.queryKey, saved);
      }
      setMessage(done);
    });

  return (
    <>
      <div className="interest-controls">
        <button
          type="button"
          aria-pressed={current.bookmarked}
          aria-disabled={busy}
          onClick={() =>
            store(
              { ...current, bookmarked: !current.bookmarked },
              current.bookmarked ? '즐겨찾기를 해제했습니다.' : '즐겨찾기에 추가했습니다.',
            )
          }
        >
          <span aria-hidden="true">{current.bookmarked ? '★' : '☆'}</span> 즐겨찾기
        </button>
        <div className="text-field">
          <label htmlFor={statusId}>내 신청 기록</label>
          <select
            id={statusId}
            value={current.status}
            disabled={busy}
            aria-describedby={`${statusId}-hint`}
            onChange={({ target }) =>
              store(
                { ...current, status: target.value as InterestStatus },
                '신청 기록을 저장했습니다.',
              )
            }
          >
            {Object.entries(statusNames).map(([code, name]) => (
              <option key={code} value={code}>
                {name}
              </option>
            ))}
          </select>
        </div>
      </div>
      <p id={`${statusId}-hint`}>
        직접 남기는 메모입니다. 실제 청약 신청은 공식 접수처에서 해야 합니다.
      </p>
      <p role="status">{message}</p>
      {failure && <ErrorFeedback message={failure} />}
      <Link to="/saved">관심 공고 모아보기</Link>
    </>
  );
}

export function InterestPanel({ noticeId }: { noticeId: string }) {
  const { status } = useAuth();
  // 즐겨찾기와 신청 기록은 계정이 있어야 쓸 수 있습니다.
  if (!isSignInEnabled()) return null;
  return (
    <section className="interest-panel" aria-label="관심 공고">
      {status === 'signedIn' && <Controls noticeId={noticeId} />}
      {status === 'restoring' && <p role="status">로그인 상태를 확인하고 있습니다.</p>}
      {status === 'signedOut' && <AccountLink>로그인하고 즐겨찾기</AccountLink>}
    </section>
  );
}
