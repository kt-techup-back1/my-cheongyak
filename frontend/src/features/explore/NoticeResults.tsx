import { Link } from 'react-router';
import type { AnnouncementSummary } from '../../shared/api/types';
import { regionName, supplyName } from '../../shared/domain/labels';

interface NoticeResultsProps {
  items: AnnouncementSummary[];
  highlighted: string | undefined;
}

export function NoticeResults({ items, highlighted }: NoticeResultsProps) {
  if (!items.length) {
    return (
      <p className="variant-empty">
        이 페이지에는 검색 조건에 맞는 공고가 없습니다. 공고명과 공급 방식은 이 페이지 안에서만
        찾습니다. 다른 페이지로 넘기거나 <Link to="/profile">내 조건을 입력</Link>하면 전체 공고에서
        찾을 수 있습니다.
      </p>
    );
  }
  return (
    <ul className="notice-list">
      {items.map((item) => (
        <li key={item.id}>
          <Link
            className={`notice-row${highlighted === item.id ? ' notice-highlight' : ''}`}
            to={`/notice/${item.id}`}
            data-notice={item.id}
          >
            <span className="notice-content">
              <small>{regionName[item.region]}</small>
              <strong>{item.title}</strong>{' '}
              <small>{item.supplyTypes.map(supplyName).join(' · ')}</small>{' '}
              <span className="notice-dates">
                {item.noticeDate ? `모집공고일 ${item.noticeDate}` : '모집공고일 미확인'}
              </span>
            </span>{' '}
            <span className="notice-arrow" aria-hidden="true">
              ↗
            </span>
          </Link>
        </li>
      ))}
    </ul>
  );
}
