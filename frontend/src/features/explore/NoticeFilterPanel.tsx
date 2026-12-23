import { useState } from 'react';
import { regionName, supplyLabels } from '../../shared/domain/labels';
import { MultiDropdown } from '../../shared/ui/MultiDropdown';
import type { NoticeFilters, NoticeSearch } from './search';

const options = (labels: string[]) => labels.map((label) => ({ value: label, label }));
const regionOptions = options(Object.values(regionName));
const supplyOptions = options(supplyLabels);

/** 서버 목록이 주는 값(지역·공급 방식)으로만 거릅니다. */
interface Props {
  search: NoticeSearch;
  onChange: (change: Partial<NoticeFilters>) => void;
}

export function NoticeFilterPanel({ search, onChange }: Props) {
  const [expanded, setExpanded] = useState(false);
  return (
    <div className={`filters${expanded ? ' filters-open' : ''}`} id="notice-filters">
      <label>
        공고 검색
        <input
          type="search"
          id="query"
          placeholder="공고명 또는 시·도"
          value={search.query}
          onChange={({ target }) => onChange({ query: target.value })}
        />
      </label>
      <MultiDropdown
        id="region"
        title="지역"
        options={regionOptions}
        selected={search.region}
        onApply={(region) => onChange({ region })}
      />
      <button
        type="button"
        className="filter-toggle"
        aria-controls="supply"
        aria-expanded={expanded}
        onClick={() => setExpanded(!expanded)}
      >
        {expanded ? '필터 접기' : '필터 더 보기'}
      </button>
      <MultiDropdown
        id="supply"
        title="공급 방식"
        extra
        options={supplyOptions}
        selected={search.supply}
        onApply={(supply) => onChange({ supply })}
      />
    </div>
  );
}
