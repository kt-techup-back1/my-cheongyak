import { useEffect, useRef, type RefObject } from 'react';

const reducesMotion = () =>
  window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;

export function animatePage(element: HTMLElement | null) {
  if (!element?.animate) return;
  for (const animation of element.getAnimations()) animation.cancel();
  if (reducesMotion()) return;
  element.animate(
    [
      { opacity: 0.9, transform: 'translateY(4px)' },
      { opacity: 1, transform: 'translateY(0)' },
    ],
    { duration: 200, easing: 'cubic-bezier(.2,.7,.3,1)' },
  );
}

/** 처음 그릴 때는 두고, 숨겨졌다가 다시 보일 때만 살짝 나타나게 합니다. */
export function useRevealAnimation(ref: RefObject<HTMLElement | null>, visible: boolean) {
  const previous = useRef(visible);
  useEffect(() => {
    const revealed = visible && !previous.current;
    previous.current = visible;
    if (!revealed || !ref.current?.animate || reducesMotion()) return;
    ref.current.animate([{ opacity: 0.75 }, { opacity: 1 }], { duration: 145, easing: 'ease-out' });
  }, [ref, visible]);
}

export const scrollBehavior = (): ScrollBehavior => (reducesMotion() ? 'instant' : 'smooth');
