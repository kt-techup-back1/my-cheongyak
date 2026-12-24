import { Link } from 'react-router';
import type { AnnouncementSummary } from '../../shared/api/types';
import { regionName, supplyName } from '../../shared/domain/labels';
import { ProfileLink } from '../../shared/ui/Links';
import type { NoticeEligibility } from './classify-notices';

function EligibilityBadge({ info }: { info: NoticeEligibility | undefined }) {
  return (
    <span className="notice-eligibility-row">
      <span className="notice-eligibility-badge" data-bucket={info?.bucket ?? 'pending'}>
        {info?.label ?? '자격 분석 중…'}
      </span>
      {info?.priority && (
        <>
          {' '}
          <span className="notice-priority-badge">{info.priority}</span>
        </>
      )}
    </span>
  );
}

interface NoticeResultsProps {
  items: AnnouncementSummary[];
  highlighted: string | undefined;
  /** null이면 저장한 답변이 없어 자격을 표시하지 않습니다. */
  eligibility: ReadonlyMap<string, NoticeEligibility> | null;
  /** 후보·제외 탭에서 아직 분석이 끝나지 않았습니다. */
  classifying: boolean;
}

export function NoticeResults({
  items,
  highlighted,
  eligibility,
  classifying,
}: NoticeResultsProps) {
  return (
    <>
      {eligibility && (
        <div className="eligibility-banner">
          <span>내 청약 정보 기준 자격 분석이 적용되어 있습니다.</span>
          <ProfileLink>내 정보 수정</ProfileLink>
        </div>
      )}
      {items.length ? (
        <ul className="notice-list">
          {items.map((item) => {
            const info = eligibility?.get(item.id);
            return (
              <li key={item.id}>
                <Link
                  className={`notice-row${highlighted === item.id ? ' notice-highlight' : ''}`}
                  to={
                    info?.supplyId ? `/analysis/${item.id}/${info.supplyId}` : `/notice/${item.id}`
                  }
                  data-notice={item.id}
                >
                  <span className="notice-content">
                    <small>{regionName[item.region]}</small>
                    <strong>{item.title}</strong>{' '}
                    <small>{item.supplyTypes.map(supplyName).join(' · ')}</small>{' '}
                    {eligibility && <EligibilityBadge info={info} />}{' '}
                    <span className="notice-dates">
                      {item.noticeDate ? `모집공고일 ${item.noticeDate}` : '모집공고일 미확인'}
                    </span>
                  </span>{' '}
                  <span className="notice-arrow" aria-hidden="true">
                    ↗
                  </span>
                </Link>
              </li>
            );
          })}
        </ul>
      ) : (
        <p className="variant-empty">
          {classifying
            ? '내 청약 정보를 기준으로 후보 공고를 확인하고 있습니다...'
            : '이 페이지에는 검색 조건에 맞는 공고가 없습니다.'}
        </p>
      )}
    </>
  );
}
