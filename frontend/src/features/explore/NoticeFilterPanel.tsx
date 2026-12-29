import { useState } from 'react';
import { regionName, supplyLabels } from '../../shared/domain/labels';
import { MultiDropdown } from '../../shared/ui/MultiDropdown';
import type { NoticeFilters, NoticeSearch } from './search';

const options = (labels: string[]) => labels.map((label) => ({ value: label, label }));
const regionOptions = options(Object.values(regionName));
const supplyOptions = options(supplyLabels);

interface Props {
  search: NoticeSearch;
  onChange: (change: Partial<NoticeFilters>) => void;
  /** 맞춤 추천으로 찾습니다. 단지명도 찾고, 공급 방식은 하나만 고릅니다. */
  personal: boolean;
  onSearch: (query: string) => void;
}

export function NoticeFilterPanel({ search, onChange, personal, onSearch }: Props) {
  const [expanded, setExpanded] = useState(false);
  return (
    <div className={`filters${expanded ? ' filters-open' : ''}`} id="notice-filters">
      <label>
        공고 검색
        <input
          type="search"
          id="query"
          placeholder={personal ? '공고명·단지명 또는 시·도' : '공고명 또는 시·도'}
          value={search.query}
          onChange={({ target }) => onChange({ query: target.value })}
          onKeyDown={({ key, nativeEvent, currentTarget }) => {
            if (key === 'Enter' && !nativeEvent.isComposing) onSearch(currentTarget.value);
          }}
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
        single={personal}
        selected={personal ? search.supply.slice(0, 1) : search.supply}
        onApply={(supply) => onChange({ supply })}
      />
    </div>
  );
}
