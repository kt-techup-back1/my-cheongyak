import { useState, type FocusEvent, type PointerEvent } from 'react';

const noticeOf = (target: EventTarget) =>
  target instanceof Element ? target.closest<HTMLElement>('[data-notice]') : null;

/** 목록과 지도에서 같은 공고를 함께 강조합니다. 보이는 공고(items)가 바뀌면 강조를 지웁니다. */
export function useHighlight(items: unknown) {
  const [state, setState] = useState<{ items: unknown; hovered?: string; focused?: string }>({
    items,
  });
  const current = state.items === items ? state : { items };

  const enter = (key: 'hovered' | 'focused') => (event: PointerEvent | FocusEvent) => {
    const notice = noticeOf(event.target);
    if (notice) setState({ ...current, [key]: notice.dataset.notice });
  };
  const leave = (key: 'hovered' | 'focused') => (event: PointerEvent | FocusEvent) => {
    const notice = noticeOf(event.target);
    if (!notice || (event.relatedTarget instanceof Node && notice.contains(event.relatedTarget))) {
      return;
    }
    setState({ ...current, [key]: undefined });
  };
  return {
    highlighted: current.focused ?? current.hovered,
    handlers: {
      onPointerOver: enter('hovered'),
      onPointerOut: leave('hovered'),
      onFocus: enter('focused'),
      onBlur: leave('focused'),
    },
  };
}
