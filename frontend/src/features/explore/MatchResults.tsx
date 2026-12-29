import { Link } from 'react-router';
import type { DiscoveryPage, MatchItem } from '../../shared/api/types';
import { deferralCauseName, regionName, supplyName } from '../../shared/domain/labels';
import { ProfileLink } from '../../shared/ui/Links';
import { analysisPath, analysisStates, confirmationsOf, facilityText } from './match-text';

function Badges({ item }: { item: MatchItem }) {
  const state = item.analysisState && analysisStates[item.analysisState];
  const assumed = item.candidateBases?.some((basis) => basis.assumedCurrentStateGroups?.length);
  return (
    <span className="notice-eligibility-row">
      <span className="notice-eligibility-badge" data-bucket={state?.bucket ?? 'review'}>
        {state?.label ?? '분석 결과 미확인'}
      </span>
      {item.evaluationBasis === 'PROJECTED_FUTURE' && (
        <>
          {' '}
          <span className="notice-basis-badge">공고일 전 예상</span>
        </>
      )}
      {assumed && (
        <>
          {' '}
          <span className="notice-basis-badge">현재 정보 기준</span>
        </>
      )}
    </span>
  );
}

function Confirmations({ item }: { item: MatchItem }) {
  const items = confirmationsOf(item);
  if (!items.length) return null;
  return (
    <details className="notice-checks">
      <summary>
        확인할 항목 {items.length}건<span className="visually-hidden"> · {item.title}</span>
      </summary>
      <ul>
        {items.map(({ action, message }) => (
          <li key={`${action} ${message}`}>
            <strong>{action === 'USER_INPUT' ? '내 정보' : '공고문'}</strong> {message}
          </li>
        ))}
      </ul>
    </details>
  );
}

interface Props {
  page: DiscoveryPage;
  highlighted: string | undefined;
}

export function MatchResults({ page: { items, walkingEvaluation }, highlighted }: Props) {
  return (
    <>
      <div className="eligibility-banner">
        <span>
          내 청약 정보 기준 참고 결과입니다. 최종 자격은 공고문에서 확인하세요.
          {walkingEvaluation?.truncated &&
            ' 조회 상한 때문에 일부 공고만 도보 거리를 확인했습니다.'}
          {!walkingEvaluation && ' 생활시설까지의 거리는 아직 확인하지 않았습니다.'}
        </span>
        <ProfileLink>내 정보 수정</ProfileLink>
      </div>
      {items.length ? (
        <ul className="notice-list">
          {items.map((item) => (
            <li key={item.id}>
              <Link
                className={`notice-row${highlighted === item.id ? ' notice-highlight' : ''}`}
                to={analysisPath(item)}
                data-notice={item.id}
              >
                <span className="notice-content">
                  <small>{regionName[item.region]}</small>
                  <strong>{item.title}</strong>{' '}
                  <small>{item.supplyTypes.map(supplyName).join(' · ')}</small>{' '}
                  <Badges item={item} />{' '}
                  {item.deferralCauses?.map((cause) => (
                    <small key={cause}>{deferralCauseName(cause)} </small>
                  ))}
                  {walkingEvaluation && <small>{facilityText(item)} </small>}
                  <span className="notice-dates">
                    {item.noticeDate ? `모집공고일 ${item.noticeDate}` : '모집공고일 미확인'}
                    {item.noticeLifecycleStatus === 'CLOSED' && ' · 접수 마감'}
                  </span>
                </span>{' '}
                <span className="notice-arrow" aria-hidden="true">
                  ↗
                </span>
              </Link>
              <Confirmations item={item} />
            </li>
          ))}
        </ul>
      ) : (
        <p className="variant-empty">
          조건에 맞는 공고가 없습니다. 검색어나 필터를 바꾸거나 다른 탭을 확인해 주세요.
        </p>
      )}
    </>
  );
}
