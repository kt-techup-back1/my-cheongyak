import { useMemo } from 'react';
import { Link } from 'react-router';
import { pad2, priceText } from '../../shared/lib/format';
import { sampleEventTypes, sampleMonth, type ExampleNotice } from '../../shared/samples/examples';
import { Area, AreaUnitSwitch } from '../../shared/ui/Area';
import { PageHeading } from '../../shared/ui/PageHeading';
import { DetailPanels } from './DetailPanels';
import { ExampleNeighborhood } from './ExampleNeighborhood';
import { NoticeSchedule } from './NoticeSchedule';
import type { ScheduleEntry } from './schedule-entries';

const manWon = (amount: number | null | undefined) =>
  priceText(amount == null ? null : amount * 10_000);

export function ExampleDetail({ notice }: { notice: ExampleNotice }) {
  const rental = notice.kind === '임대 모집';
  const price = manWon(notice.price);
  const rent = manWon(notice.rent);
  const schedule = useMemo<ScheduleEntry[]>(
    () =>
      sampleEventTypes.flatMap(({ key, label }) => {
        const day = notice[key];
        const start = `${sampleMonth.year}-${pad2(sampleMonth.month)}-${pad2(day ?? 0)}`;
        return day == null ? [] : [{ label, periods: [{ start }] }];
      }),
    [notice],
  );
  return (
    <>
      <PageHeading
        title={notice.name}
        description={`${notice.area} · ${notice.kind} · ${notice.supply.join(' / ')}`}
      />
      <p className="notice-price-summary">
        {rental ? `보증금 ${price} / 월 ${rent}` : `가격 ${price}`} <span>예시</span>
      </p>
      <DetailPanels
        facilities={<ExampleNeighborhood notice={notice} />}
        schedule={<NoticeSchedule entries={schedule} />}
      >
        <section>
          <header className="area-panel-heading">
            <h2>{rental ? '임대 자금 확인' : '필요 자금'}</h2>
            <AreaUnitSwitch />
          </header>
          <dl className="notice-finance">
            <dt>전용면적</dt>
            <dd>
              <Area squareMeters={notice.size} />
            </dd>
            <dt>{rental ? '보증금' : '가격'}</dt>
            <dd>{price}</dd>
            {rental && (
              <>
                <dt>월 임대료</dt>
                <dd>{rent}</dd>
              </>
            )}
          </dl>
        </section>
        <section>
          <h2>공식 신청 안내</h2>
          <p>가상 공고에는 공식 원문이 제공되지 않습니다.</p>
          <Link to="/guide">청약 신청 절차 보기</Link>
        </section>
      </DetailPanels>
    </>
  );
}
