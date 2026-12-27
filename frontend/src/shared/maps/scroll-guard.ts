/** 페이지 스크롤 직후에는 손이 조금 움직여도 지도를 켜지 않는 시간입니다. */
const SETTLE_MS = 300;

/**
 * 페이지를 내리다가 지도가 포인터 밑으로 들어와도 휠이 계속 페이지를 내리게 합니다. 지도 위에서 포인터를
 * 움직이거나 누른 뒤에만 휠이 SDK에 닿습니다. SDK는 지도 영역의 자식 요소에서 휠을 듣기 때문에 capture에서
 * 전파만 멈추며, 기본 동작은 막지 않아 페이지가 스크롤됩니다. 터치 확대·끌기는 건드리지 않습니다.
 */
export function holdWheelWhileScrolling(viewport: HTMLElement, signal: AbortSignal): void {
  let active = false;
  let scrolledAt = -SETTLE_MS;
  /** 스크롤만으로도 좌표가 같은 이동 이벤트가 올 수 있어 직전 위치와 비교합니다. */
  let last: string | undefined;
  const positionOf = ({ clientX, clientY }: MouseEvent) => `${clientX},${clientY}`;
  const settled = () => performance.now() - scrolledAt >= SETTLE_MS;

  viewport.addEventListener(
    'wheel',
    (event) => {
      if (active) return;
      // 페이지 끝에서는 scroll이 오지 않으므로 지나가는 휠도 스크롤로 봅니다.
      scrolledAt = performance.now();
      event.stopPropagation();
    },
    { capture: true, passive: true, signal },
  );
  viewport.addEventListener('pointerenter', (event) => (last = positionOf(event)), { signal });
  viewport.addEventListener(
    'pointermove',
    (event) => {
      const position = positionOf(event);
      if (last !== undefined && last !== position && settled()) active = true;
      last = position;
    },
    { capture: true, signal },
  );
  viewport.addEventListener('pointerdown', () => (active = true), { capture: true, signal });
  viewport.addEventListener(
    'pointerleave',
    ({ clientX, clientY }) => {
      // 확대로 핀·말풍선이 바뀌면 포인터가 그대로여도 leave가 옵니다. 실제로 벗어난 경우만 끕니다.
      const { left, right, top, bottom } = viewport.getBoundingClientRect();
      if (clientX >= left && clientX < right && clientY >= top && clientY < bottom) return;
      active = false;
      last = undefined;
    },
    { signal },
  );
  window.addEventListener(
    'scroll',
    ({ target }) => {
      // 목록처럼 지도를 옮기지 않는 영역의 스크롤은 제외합니다.
      if (!(target as Node).contains(viewport)) return;
      active = false;
      scrolledAt = performance.now();
    },
    { capture: true, passive: true, signal },
  );
}
