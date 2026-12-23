import { useCallback } from 'react';
import { Link, useSearchParams } from 'react-router';
import { InterestList } from '../features/interest/InterestList';
import { MemberOnly } from '../shared/auth/MemberOnly';
import { useInspectionContext } from '../shared/inspection/port';
import { PageHeading } from '../shared/ui/PageHeading';

const title = '관심 공고';

export function SavedPage() {
  const [params, setParams] = useSearchParams();
  const applications = params.get('view') === 'applications';
  const requested = params.get('page') ?? '1';
  const page = /^[1-9]\d{0,5}$/.test(requested) ? Number(requested) - 1 : 0;
  useInspectionContext(['interests', 'removeInterest']);

  const onPage = useCallback(
    (next: number, options?: { replace: boolean }) =>
      setParams((old) => {
        const changed = new URLSearchParams(old);
        if (next === 0) changed.delete('page');
        else changed.set('page', String(next + 1));
        return changed;
      }, options),
    [setParams],
  );
  return (
    <MemberOnly title={title}>
      <PageHeading
        title={title}
        description="즐겨찾기한 공고와 직접 남긴 신청 기록을 모아 봅니다."
      />
      <div className="interest-views">
        <Link to="/saved" aria-current={applications ? undefined : 'page'}>
          즐겨찾기
        </Link>
        <Link to="/saved?view=applications" aria-current={applications ? 'page' : undefined}>
          신청 기록
        </Link>
      </div>
      <InterestList
        key={String(applications)}
        view={applications ? 'APPLICATIONS' : 'BOOKMARKED'}
        page={page}
        onPage={onPage}
      />
    </MemberOnly>
  );
}
