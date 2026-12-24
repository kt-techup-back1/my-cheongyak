import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { request } from '../../shared/api/client';
import { errorMessage } from '../../shared/api/errors';
import { facilitiesQuery } from '../../shared/api/queries';
import type {
  AnnouncementDetail,
  FacilityCategory,
  FacilityList,
  WalkingResult,
} from '../../shared/api/types';
import { facilityNames } from '../../shared/domain/labels';
import { countText } from '../../shared/lib/format';
import { useAction } from '../../shared/lib/use-action';
import { ErrorFeedback } from '../../shared/ui/Feedback';
import { FacilityIcon } from './FacilityIcon';

type Facility = FacilityList['items'][number];
type Target = Record<'announcementId' | 'complexId', string>;

/** 서버는 1,500m까지 주지만 상세 화면에는 1,000m까지만 보여줍니다(09 사용자 흐름 검토안 19번). */
const SHOWN_METERS = 1_000;
/** 직선거리로 도보 10분을 어림하는 참고 범위입니다. 실제 경로를 확인한 결과가 아닙니다. */
const REFERENCE_METERS = 500;
const SHOWN_COUNT = 5;

function walkingText({ evaluationState, durationSeconds, distanceMeters }: WalkingResult): string {
  switch (evaluationState) {
    case 'MET':
    case 'NOT_MET': {
      const minutes = Math.max(1, Math.ceil((durationSeconds ?? 0) / 60));
      const distance = distanceMeters == null ? '' : ` · ${countText(distanceMeters)}m`;
      return `도보 약 ${minutes}분${distance}. ${evaluationState === 'MET' ? '10분 안에 걸어갈 수 있습니다.' : '10분을 넘습니다.'}`;
    }
    case 'LOCATION_UNCONFIRMED':
      return '단지나 시설의 위치를 확인하지 못해 도보 시간을 알 수 없습니다.';
    case 'QUOTA_PARTIAL':
      return '오늘 확인할 수 있는 횟수를 모두 썼습니다. 내일 다시 확인해 주세요.';
    case 'ROUTE_FAILED':
      return '도보 경로를 확인하지 못했습니다. 직선거리만 참고해 주세요.';
    default:
      return '도보 시간은 아직 확인하지 않았습니다.';
  }
}

function FacilityRow({ facility, target }: { facility: Facility; target: Target }) {
  const { id, name, straightMeters } = facility;
  const [result, setResult] = useState<WalkingResult>();
  const { busy, error, run } = useAction((reason) =>
    errorMessage(reason, {}, '도보 시간을 불러오지 못했습니다.'),
  );
  return (
    <li>
      <strong>{name}</strong>
      <small>
        직선거리 {countText(straightMeters ?? 0)}m
        {(straightMeters ?? Infinity) <= REFERENCE_METERS && ' · 도보 10분 참고 범위'}
      </small>
      {result ? (
        <p role="status">{walkingText(result)}</p>
      ) : (
        <button
          type="button"
          disabled={busy}
          aria-label={`${name} 도보 시간 확인`}
          onClick={() =>
            void run(async () =>
              setResult(await request('walkingRoute', { params: { ...target, facilityId: id } })),
            )
          }
        >
          {busy ? '확인하고 있습니다' : '도보 시간 확인'}
        </button>
      )}
      {error && <ErrorFeedback message={error} />}
    </li>
  );
}

interface CategoryProps {
  category: FacilityCategory;
  /** 가까운 순서입니다. */
  facilities: Facility[];
  target: Target;
  preferred: boolean;
}
function Category({ category, facilities, target, preferred }: CategoryProps) {
  const [open, setOpen] = useState(preferred);
  const name = facilityNames[category];
  const number = Object.keys(facilityNames).indexOf(category) + 1;
  const icon = (
    <span className={`facility-icon facility-${number}`}>
      <FacilityIcon name={name} />
    </span>
  );
  if (!facilities.length) {
    return (
      <li className="nearby-category">
        <p>
          {icon} <strong>{name}</strong> <small>1km 안에 없음</small>
        </p>
      </li>
    );
  }
  return (
    <li className="nearby-category">
      <details open={open} onToggle={({ currentTarget }) => setOpen(currentTarget.open)}>
        <summary>
          {icon} <strong>{name}</strong>{' '}
          <small>
            {countText(facilities.length)}곳 · 가장 가까운 곳{' '}
            {countText(facilities[0]?.straightMeters ?? 0)}m
          </small>
        </summary>
        <ul>
          {facilities.slice(0, SHOWN_COUNT).map((facility) => (
            <FacilityRow key={facility.id} facility={facility} target={target} />
          ))}
        </ul>
        {facilities.length > SHOWN_COUNT && <p>가까운 {SHOWN_COUNT}곳만 보여줍니다.</p>}
      </details>
    </li>
  );
}

interface ComplexProps {
  target: Target;
  preferred: readonly FacilityCategory[];
}
function ComplexFacilities({ target, preferred }: ComplexProps) {
  const { data, error, isFetching, refetch } = useQuery(
    facilitiesQuery(target.announcementId, target.complexId),
  );
  if (isFetching) return <p role="status">주변 시설을 불러오고 있습니다.</p>;
  if (!data) {
    return (
      <ErrorFeedback
        message={errorMessage(
          error,
          { 404: '이 단지의 시설 정보를 찾을 수 없습니다.' },
          '주변 시설을 불러오지 못했습니다.',
        )}
      >
        <button type="button" onClick={() => void refetch()}>
          시설 다시 조회
        </button>
      </ErrorFeedback>
    );
  }
  if (data.status !== 'AVAILABLE') {
    return <p>단지 위치를 확인하지 못해 주변 시설을 찾을 수 없습니다.</p>;
  }
  if (!data.items.length) {
    return (
      <p>이 단지 주변에서 확인된 시설이 없습니다. 시설 자료를 아직 모으지 못했을 수 있습니다.</p>
    );
  }
  const shown = data.items.filter(
    ({ straightMeters }) => straightMeters != null && straightMeters <= SHOWN_METERS,
  );
  const categories = (Object.keys(facilityNames) as FacilityCategory[]).sort(
    (a, b) => Number(preferred.includes(b)) - Number(preferred.includes(a)),
  );
  return (
    <>
      <ul className="nearby-list" aria-label="주변 시설 종류">
        {categories.map((category) => (
          <Category
            // 선호를 나중에 받아도 펼친 상태로 시작합니다.
            key={`${category}-${preferred.includes(category)}`}
            category={category}
            facilities={shown.filter((facility) => facility.category === category)}
            target={target}
            preferred={preferred.includes(category)}
          />
        ))}
      </ul>
      <p>
        직선거리 1km 안의 시설입니다. 500m 안은 도보 10분 참고 범위이며, 실제 도보 시간은 시설마다
        눌러 확인할 수 있습니다.
      </p>
    </>
  );
}

interface Props {
  notice: AnnouncementDetail;
  /** 회원이 고른 생활시설입니다. 먼저 보여줍니다. */
  preferred: readonly FacilityCategory[];
}
export function NearbyFacilities({ notice: { id, complexes }, preferred }: Props) {
  const [selected, setSelected] = useState(complexes[0]?.id);
  return (
    <div className="nearby-facilities">
      <h3>주변 시설</h3>
      {complexes.length > 1 && (
        <label>
          단지{' '}
          <select value={selected} onChange={({ target }) => setSelected(target.value)}>
            {complexes.map((complex, index) => (
              <option key={complex.id} value={complex.id}>
                {complex.name ?? `단지 ${index + 1}`}
              </option>
            ))}
          </select>
        </label>
      )}
      {selected ? (
        <ComplexFacilities
          key={selected}
          target={{ announcementId: id, complexId: selected }}
          preferred={preferred}
        />
      ) : (
        <p>공고에 확인된 단지가 없어 주변 시설을 찾을 수 없습니다.</p>
      )}
    </div>
  );
}
