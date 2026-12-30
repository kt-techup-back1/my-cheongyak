import { Fragment } from 'react';
import type { AnnouncementDetail, HousingModel } from '../../shared/api/types';
import { countText, priceText, UNKNOWN } from '../../shared/lib/format';
import { Area, AreaUnitSwitch } from '../../shared/ui/Area';

type SupplyLabels = ReadonlyMap<string, string>;

function Models({ models, supplyLabels }: { models: HousingModel[]; supplyLabels: SupplyLabels }) {
  if (!models.length) return <p>확인된 주택형이 없습니다.</p>;
  return (
    <ul className="model-list">
      {models.map((model) => {
        const quantities = model.supplyQuantities ?? [];
        return (
          <li key={model.id}>
            <strong>{model.name ?? UNKNOWN}</strong>
            <p>
              전용 <Area squareMeters={model.exclusiveAreaM2} /> · 최고가{' '}
              {priceText(model.topPriceWon)}
            </p>
            {quantities.length > 0 && (
              <p>
                {quantities
                  .map(({ supplyId, householdCount }) => {
                    const count =
                      householdCount == null ? UNKNOWN : `${countText(householdCount)}세대`;
                    return `${supplyLabels.get(supplyId) ?? UNKNOWN} ${count}`;
                  })
                  .join(' · ')}
              </p>
            )}
          </li>
        );
      })}
    </ul>
  );
}

export function Complexes({
  notice,
  supplyLabels,
}: {
  notice: AnnouncementDetail;
  supplyLabels: SupplyLabels;
}) {
  const { complexes } = notice;
  const unassigned = notice.unassignedHousingModels ?? [];
  return (
    <section id="notice-complexes">
      <header className="area-panel-heading">
        <h2>주택형과 공급 수량</h2>
        <AreaUnitSwitch />
      </header>
      {complexes.map((complex) => (
        <Fragment key={complex.id}>
          <h3>{complex.name ?? UNKNOWN}</h3>
          <Models models={complex.housingModels ?? []} supplyLabels={supplyLabels} />
        </Fragment>
      ))}
      {unassigned.length > 0 && (
        <>
          <h3>단지 연결 미확인</h3>
          <Models models={unassigned} supplyLabels={supplyLabels} />
        </>
      )}
      {!complexes.length && !unassigned.length && <p>확인된 주택형이 없습니다.</p>}
    </section>
  );
}
