import { popoverFocus, supportsPopover, useDropdown } from './dropdown';

export interface DropdownOption {
  value: string;
  label: string;
  disabled?: boolean;
}

interface Props {
  id: string;
  title: string;
  value: string;
  options: DropdownOption[];
  onChange: (value: string) => void;
}

export function SingleDropdown({ id, title, value, options, onChange }: Props) {
  const { open, trigger, panel, onBeforeToggle, close } = useDropdown(200);
  if (!supportsPopover()) {
    return (
      <label>
        {title}{' '}
        <select value={value} onChange={(event) => onChange(event.target.value)}>
          {options.map((option) => (
            <option key={option.value} value={option.value} disabled={option.disabled}>
              {option.label}
            </option>
          ))}
        </select>
      </label>
    );
  }
  return (
    <div className="single-dropdown">
      <span id={`${id}-label`}>{title}</span>
      <button
        ref={trigger}
        type="button"
        className="filter-trigger"
        popoverTarget={`${id}-options`}
        aria-expanded={open}
        aria-labelledby={`${id}-label ${id}-value`}
      >
        <span id={`${id}-value`}>{options.find((option) => option.value === value)?.label}</span>
        <i aria-hidden="true" />
      </button>
      <section
        ref={panel}
        popover="auto"
        className="filter-popover single-dropdown-popover"
        id={`${id}-options`}
        aria-label={`${title} 선택`}
        onBeforeToggle={onBeforeToggle}
      >
        <div className="filter-options">
          {options.map((option) => (
            <button
              key={option.value}
              ref={popoverFocus(option.value === value && !option.disabled)}
              type="button"
              className="single-dropdown-option"
              disabled={option.disabled}
              aria-pressed={option.value === value}
              onClick={() => {
                onChange(option.value);
                close();
              }}
            >
              {option.label}
            </button>
          ))}
        </div>
      </section>
    </div>
  );
}
