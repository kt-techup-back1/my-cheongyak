import { useState } from 'react';
import { popoverFocus, supportsPopover, useDropdown } from './dropdown';

export interface MultiOption {
  value: string;
  label: string;
}

interface Props {
  id: string;
  title: string;
  options: MultiOption[];
  selected: string[];
  /** 좁은 화면에서 "필터 더 보기"를 눌러야 보이는 항목입니다. */
  extra?: boolean;
  /** 서버가 값을 하나만 받는 필터입니다. */
  single?: boolean;
  onApply: (selected: string[]) => void;
}

function summarize(labels: string[]) {
  return labels.length > 1 ? `${labels[0]} 외 ${labels.length - 1}개` : (labels[0] ?? '전체');
}

/** 값을 고르고 "적용"을 눌러야 반영되는 필터입니다. 적용하지 않고 닫으면 고른 값을 버립니다. */
export function MultiDropdown({ id, title, options, selected, extra, single, onApply }: Props) {
  const [pending, setPending] = useState(selected);
  const { open, trigger, panel, onBeforeToggle, close } = useDropdown(320, () =>
    setPending(selected),
  );
  if (!supportsPopover()) {
    return (
      <label className={extra ? 'filter-extra' : undefined}>
        {title}
        <select
          id={id}
          value={selected[0] ?? ''}
          onChange={({ target }) => onApply(target.value ? [target.value] : [])}
        >
          <option value="">전체</option>
          {options.map(({ value, label }) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </select>
      </label>
    );
  }
  const labels = options.filter(({ value }) => selected.includes(value)).map(({ label }) => label);
  return (
    <div id={id} className={`filter-picker${extra ? ' filter-extra' : ''}`}>
      <span id={`filter-label-${id}`}>{title}</span>
      <button
        ref={trigger}
        type="button"
        className="filter-trigger"
        popoverTarget={`filter-options-${id}`}
        aria-expanded={open}
        aria-labelledby={`filter-label-${id} filter-value-${id}`}
        data-filter-active={labels.length ? '' : undefined}
      >
        <span id={`filter-value-${id}`}>{summarize(labels)}</span>
        <svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true">
          <path
            d="m4 6 4 4 4-4"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.5"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </svg>
      </button>
      <section
        ref={panel}
        className="filter-popover"
        id={`filter-options-${id}`}
        popover="auto"
        aria-label={`${title} 필터`}
        onBeforeToggle={onBeforeToggle}
      >
        <header>
          <strong>{title}</strong>
          <small>{single ? '하나만 선택 가능' : '복수 선택 가능'}</small>
        </header>
        <div className="filter-options" role="group" aria-label={`${title} 선택`}>
          <label className="filter-option">
            <input
              ref={popoverFocus(true)}
              type={single ? 'radio' : 'checkbox'}
              name={`filter-${id}`}
              checked={pending.length === 0}
              onChange={() => setPending([])}
            />
            <span>전체</span>
          </label>
          {options.map(({ value, label }) => (
            <label key={value} className="filter-option">
              <input
                type={single ? 'radio' : 'checkbox'}
                name={`filter-${id}`}
                value={value}
                checked={pending.includes(value)}
                onChange={({ target }) =>
                  setPending((values) =>
                    single
                      ? [value]
                      : target.checked
                        ? [...values, value]
                        : values.filter((item) => item !== value),
                  )
                }
              />
              <span>{label}</span>
            </label>
          ))}
        </div>
        <footer>
          <button type="button" onClick={() => setPending([])}>
            초기화
          </button>
          <button
            type="button"
            className="button"
            data-filter-apply=""
            onClick={() => {
              close();
              onApply(options.map(({ value }) => value).filter((value) => pending.includes(value)));
            }}
          >
            적용
          </button>
        </footer>
      </section>
    </div>
  );
}
