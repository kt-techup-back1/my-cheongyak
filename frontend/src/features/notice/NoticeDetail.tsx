import { useMemo, type ReactNode } from 'react';
import { Link } from 'react-router';
import type { AnnouncementDetail, FacilityCategory } from '../../shared/api/types';
import { isDraftEnabled } from '../../shared/config/runtime';
import { regionName, sourceStatusName, supplyName } from '../../shared/domain/labels';
import { priceText, UNKNOWN } from '../../shared/lib/format';
import { safeExternalUrl } from '../../shared/lib/links';
import { ExternalLink } from '../../shared/ui/Links';
import { PageHeading } from '../../shared/ui/PageHeading';
import { Complexes } from './Complexes';
import { DetailPanels } from './DetailPanels';
import { NearbyFacilities } from './NearbyFacilities';
import { NoticeLocation } from './NoticeLocation';
import { NoticeSchedule } from './NoticeSchedule';
import { QualificationCard } from './QualificationCard';
import { toScheduleEntries } from './schedule-entries';

function priceRange({ complexes, unassignedHousingModels }: AnnouncementDetail): string | null {
  const prices = [
    ...complexes.flatMap(({ housingModels }) => housingModels ?? []),
    ...(unassignedHousingModels ?? []),
  ].flatMap(({ topPriceWon }) => (topPriceWon == null ? [] : [topPriceWon]));
  if (!prices.length) return null;
  const lowest = Math.min(...prices);
  const highest = Math.max(...prices);
  return lowest === highest ? priceText(lowest) : `${priceText(lowest)}~${priceText(highest)}`;
}

interface Props {
  notice: AnnouncementDetail;
  /** 회원의 즐겨찾기와 신청 기록입니다. */
  interest: ReactNode;
  preferredFacilities: readonly FacilityCategory[];
}
export function NoticeDetail({ notice, interest, preferredFacilities }: Props) {
  const supplyLabels = useMemo(
    () => new Map(notice.supplies.map(({ id, type }) => [id, supplyName(type)])),
    [notice.supplies],
  );
  const schedule = useMemo(
    () => toScheduleEntries(notice.schedules, supplyLabels),
    [notice.schedules, supplyLabels],
  );
  const prices = priceRange(notice);
  const address = notice.noticeAddress?.trim() ?? '';
  const hasSupplies = notice.supplies.length > 0;
  const officialUrl = safeExternalUrl(notice.officialUrl);
  const cancellationUrl = safeExternalUrl(notice.cancellationNoticeUrl);
  const showAnalysisLink = isDraftEnabled() && hasSupplies;
  const hasLinks = showAnalysisLink || officialUrl !== null || cancellationUrl !== null;
  return (
    <>
      <PageHeading
        title={notice.title}
        titleId="notice-title"
        description={`${regionName[notice.region] ?? '지역 미확인'} · ${notice.noticeAddress ?? '주소 미확인'}`}
        descriptionId="notice-address"
      />
      {prices && <p className="notice-price-summary">주택형별 최고가 {prices}</p>}
      <p className="note">
        실제 공고 · {sourceStatusName(notice.sourceStatus)} · 모집공고일{' '}
        {notice.noticeDate ?? UNKNOWN}
      </p>
      {hasLinks && (
        <p className="links">
          {showAnalysisLink && (
            <Link className="button" to={`/analysis/${notice.id}`}>
              내 자격 분석하기
            </Link>
          )}{' '}
          <ExternalLink url={officialUrl}>공식 공고문 ↗</ExternalLink>{' '}
          <ExternalLink url={cancellationUrl}>취소 공고문 ↗</ExternalLink>
        </p>
      )}
      {interest}
      <DetailPanels
        facilities={
          <section className="neighborhood-panel" aria-labelledby="neighborhood-title">
            <header className="neighborhood-header">
              <div>
                <h2 id="neighborhood-title">주변 생활환경</h2>
              </div>
            </header>
            <div className="neighborhood-grid">
              <NoticeLocation
                address={address}
                region={notice.region}
                title={notice.title}
                complexes={notice.complexes}
              />
              <div className="neighborhood-sidebar">
                <NearbyFacilities notice={notice} preferred={preferredFacilities} />
                <QualificationCard
                  noticeId={notice.id}
                  hasSupplies={hasSupplies}
                  hasOfficialUrl={officialUrl !== null}
                />
              </div>
            </div>
          </section>
        }
        schedule={
          <div id="notice-schedule">
            <NoticeSchedule entries={schedule} />
          </div>
        }
      >
        <Complexes notice={notice} supplyLabels={supplyLabels} />
        <section>
          <h2>공식 신청 안내</h2>
          <Link to="/guide">청약 신청 절차 보기</Link>
        </section>
        {notice.missingFields?.length > 0 && (
          <section>
            <h2>원천 데이터 누락</h2>
            <ul>
              {notice.missingFields.map(({ field, cause }) => (
                <li key={`${field}-${cause}`}>
                  {field} · {cause}
                </li>
              ))}
            </ul>
          </section>
        )}
      </DetailPanels>
    </>
  );
}
