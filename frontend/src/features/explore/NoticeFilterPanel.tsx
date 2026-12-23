import { useState } from 'react';
import {
  areaUnitLabel,
  fromSquareMeters,
  toSquareMeters,
  useAreaUnit,
} from '../../shared/lib/area';
import { examples, housingTypes } from '../../shared/samples/examples';
import { AreaUnitSwitch } from '../../shared/ui/Area';
import { MultiDropdown } from '../../shared/ui/MultiDropdown';
import type { NoticeFilters, NoticeSearch } from './search';

const options = (labels: Iterable<string>) => [...labels].map((label) => ({ value: label, label }));
const regionOptions = options(new Set(['서울', '경기', ...examples.map(({ area }) => area)]));
const kindOptions = options(['본청약', '임대 모집', '잔여세대']);
const housingOptions = housingTypes.map((label, index) => ({ value: String(index), label }));
const supplyOptions = options(new Set(examples.flatMap(({ supply }) => supply)));

function MinimumAreaInput({
  value,
  onChange,
}: {
  value: number | null;
  onChange: (m2: number | null) => void;
}) {
  const unit = useAreaUnit();
  const [text, setText] = useState(() =>
    value === null ? '' : String(Number(fromSquareMeters(value, unit).toFixed(6))),
  );
  return (
    <input
      type="number"
      min="0"
      step="any"
      id="size"
      placeholder="전체"
      aria-label={`최소 전용면적 (${areaUnitLabel(unit)})`}
      value={text}
      onChange={({ target }) => {
        setText(target.value);
        const entered = target.valueAsNumber;
        onChange(Number.isFinite(entered) && entered >= 0 ? toSquareMeters(entered, unit) : null);
      }}
    />
  );
}

interface Props {
  search: NoticeSearch;
  /** 서버 목록은 지역·공급 방식만 구분할 수 있어 나머지 필터를 숨깁니다. */
  backend: boolean;
  resetCount: number;
  onChange: (change: Partial<NoticeFilters>) => void;
}

export function NoticeFilterPanel({ search, backend, resetCount, onChange }: Props) {
  const [expanded, setExpanded] = useState(false);
  const unit = useAreaUnit();
  return (
    <div className={`filters${expanded ? ' filters-open' : ''}`} id="notice-filters">
      <label>
        공고 검색
        <input
          type="search"
          id="query"
          placeholder={backend ? '공고명 또는 시·도' : '공고명 또는 지역'}
          value={search.query}
          onChange={({ target }) => onChange({ query: target.value })}
        />
      </label>
      <MultiDropdown
        id="region"
        title="지역"
        options={regionOptions.map((option) => ({
          ...option,
          hidden: backend && option.value.includes(' ') && !search.region.includes(option.value),
        }))}
        selected={search.region}
        onApply={(region) => onChange({ region })}
      />
      <button
        type="button"
        className="filter-toggle"
        aria-controls="kind housing supply size-filter day"
        aria-expanded={expanded}
        onClick={() => setExpanded(!expanded)}
      >
        {expanded ? '필터 접기' : '필터 더 보기'}
      </button>
      <MultiDropdown
        id="kind"
        title="모집 유형"
        extra
        hidden={backend}
        options={kindOptions}
        selected={search.kind}
        onApply={(kind) => onChange({ kind })}
      />
      <MultiDropdown
        id="housing"
        title="주택 유형"
        extra
        hidden={backend}
        options={housingOptions}
        selected={search.housing}
        onApply={(housing) => onChange({ housing })}
      />
      <MultiDropdown
        id="supply"
        title="공급 방식"
        extra
        options={supplyOptions}
        selected={search.supply}
        onApply={(supply) => onChange({ supply })}
      />
      <div className="filter-extra size-filter" id="size-filter" hidden={backend}>
        <div className="size-filter-heading">
          <label htmlFor="size">최소 전용면적</label>
          <AreaUnitSwitch />
        </div>
        {/* 단위를 바꾸거나 조건을 비우면 저장한 ㎡ 값으로 입력칸을 다시 채웁니다. */}
        <MinimumAreaInput
          key={`${unit}-${resetCount}`}
          value={search.minimumAreaM2}
          onChange={(minimumAreaM2) => onChange({ minimumAreaM2 })}
        />
      </div>
      <label className="filter-extra" hidden={backend}>
        예시 접수일
        <input
          type="number"
          min="1"
          max="31"
          id="day"
          placeholder="전체"
          value={search.day}
          onChange={({ target }) => onChange({ day: target.value })}
        />
      </label>
    </div>
  );
}
