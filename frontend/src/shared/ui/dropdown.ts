import { useEffect, useRef, useState, type ToggleEvent } from 'react';

const GUTTER = 12;
const GAP = 6;

export const supportsPopover = () => 'showPopover' in HTMLElement.prototype;

function place(trigger: HTMLElement, panel: HTMLElement, minimumWidth: number, opening = false) {
  if (opening) {
    const below = innerHeight - trigger.getBoundingClientRect().bottom;
    const minimum = Math.min(340, Math.floor(innerHeight / 2));
    if (below < minimum) window.scrollBy({ top: minimum - below, behavior: 'instant' });
  }
  const bounds = trigger.getBoundingClientRect();
  const service = (trigger.closest('.service-content') ?? document.body).getBoundingClientRect();
  const width = Math.min(Math.max(minimumWidth, bounds.width), service.width - GUTTER * 2);
  const left = Math.min(
    Math.max(service.left + GUTTER, bounds.left),
    service.right - width - GUTTER,
  );
  const top = bounds.bottom + GAP;
  Object.assign(panel.style, {
    width: `${width}px`,
    left: `${left}px`,
    top: `${top}px`,
    maxHeight: `${Math.max(0, innerHeight - top - GUTTER)}px`,
  });
}

/** 브라우저 popover로 여닫는 선택 상자의 위치와 초점을 관리합니다. */
export function useDropdown(minimumWidth: number, onOpen?: () => void) {
  const trigger = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLElement>(null);
  const [open, setOpen] = useState(false);

  useEffect(() => {
    if (!open) return;
    const reposition = () => {
      if (trigger.current && panel.current) place(trigger.current, panel.current, minimumWidth);
    };
    window.addEventListener('resize', reposition);
    window.addEventListener('scroll', reposition, { passive: true });
    return () => {
      window.removeEventListener('resize', reposition);
      window.removeEventListener('scroll', reposition);
    };
  }, [open, minimumWidth]);

  return {
    open,
    trigger,
    panel,
    onBeforeToggle: (event: ToggleEvent<HTMLElement>) => {
      const opening = event.newState === 'open';
      setOpen(opening);
      if (!opening || !trigger.current) return;
      onOpen?.();
      place(trigger.current, event.currentTarget, minimumWidth, true);
    },
    close: () => {
      panel.current?.hidePopover();
      trigger.current?.focus({ preventScroll: true });
    },
  };
}

/** popover가 열릴 때 초점을 받을 요소입니다. React의 autoFocus는 속성을 남기지 않아 직접 적습니다. */
export const popoverFocus = (enabled: boolean) => (element: HTMLElement | null) => {
  element?.toggleAttribute('autofocus', enabled);
};
