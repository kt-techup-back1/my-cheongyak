/** 페이지 스크롤 직후에는 손이 조금 움직여도 지도를 켜지 않는 시간입니다. */
const SETTLE_MS = 300;
/** 이보다 크게 움직인 터치는 탭이 아니라 쓸기입니다. */
const TAP_SLOP_PX = 10;
const HINT_MS = 2000;

/**
 * 페이지를 내리다가 지도가 포인터 밑으로 들어와도 휠이 계속 페이지를 내리게 합니다. 지도 위에서 포인터를
 * 움직이거나 누른 뒤에만 휠이 SDK에 닿습니다. SDK는 지도 영역의 자식 요소에서 휠을 듣기 때문에 capture에서
 * 전파만 멈추며, 기본 동작은 막지 않아 페이지가 스크롤됩니다.
 *
 * 터치는 지도를 탭하기 전까지 `data-touch="locked"`입니다. SDK가 touch-action: none과 touchmove의
 * preventDefault로 스크롤을 막으므로, CSS로 touch-action을 되돌리고 한 손가락 touchmove만 SDK에 보내지
 * 않습니다. touchstart·touchend는 그대로 두어 핀·말풍선·단추는 첫 탭에 눌리고, 두 손가락 확대도 됩니다.
 */
export function holdMapWhileScrolling(viewport: HTMLElement, signal: AbortSignal): void {
  let active = false;
  let scrolledAt = -SETTLE_MS;
  /** 스크롤만으로도 좌표가 같은 이동 이벤트가 올 수 있어 직전 위치와 비교합니다. */
  let last: string | undefined;
  const positionOf = ({ clientX, clientY }: MouseEvent) => `${clientX},${clientY}`;
  const settled = () => performance.now() - scrolledAt >= SETTLE_MS;

  /** 탭으로 볼 수 있는 한 손가락 터치의 시작 위치입니다. */
  let tap: { x: number; y: number } | undefined;
  let hint: HTMLElement | undefined;
  let hintTimer: ReturnType<typeof setTimeout> | undefined;
  const lockTouch = () => (viewport.dataset.touch = 'locked');
  const locked = () => viewport.dataset.touch === 'locked';
  const showHint = () => {
    if (!hint) {
      hint = document.createElement('p');
      hint.className = 'map-touch-hint';
      // 쓸 때마다 화면 읽기 프로그램이 읽지 않게 합니다. 화면 읽기의 탭(두 번 두드리기)은 그대로 동작합니다.
      hint.setAttribute('aria-hidden', 'true');
      hint.textContent = '지도를 한 번 누르면 움직일 수 있어요';
      viewport.append(hint);
    }
    hint.dataset.shown = '';
    clearTimeout(hintTimer);
    hintTimer = setTimeout(() => delete hint?.dataset.shown, HINT_MS);
  };
  const hideHint = () => {
    clearTimeout(hintTimer);
    delete hint?.dataset.shown;
  };
  lockTouch();
  signal.addEventListener('abort', () => {
    clearTimeout(hintTimer);
    hint?.remove();
    delete viewport.dataset.touch;
  });

  viewport.addEventListener(
    'touchstart',
    ({ touches }) => {
      const [first] = touches;
      // 흘러가던 스크롤을 멈추려는 탭은 지도를 풀지 않습니다.
      tap =
        touches.length === 1 && first && settled()
          ? { x: first.clientX, y: first.clientY }
          : undefined;
    },
    { capture: true, passive: true, signal },
  );
  viewport.addEventListener(
    'touchmove',
    (event) => {
      const [first] = event.touches;
      if (event.touches.length !== 1 || !first) {
        // 지도 밖에 닿은 손가락은 touchstart가 여기 오지 않아, 움직일 때 탭이 아님을 확인합니다.
        tap = undefined;
        return;
      }
      const moved = !tap || Math.hypot(first.clientX - tap.x, first.clientY - tap.y) > TAP_SLOP_PX;
      if (moved) tap = undefined;
      if (!locked()) return;
      event.stopPropagation();
      if (moved) showHint();
    },
    { capture: true, passive: true, signal },
  );
  viewport.addEventListener(
    'touchend',
    ({ touches }) => {
      if (!tap || touches.length) return;
      tap = undefined;
      viewport.dataset.touch = 'open';
      hideHint();
    },
    { capture: true, passive: true, signal },
  );
  document.addEventListener(
    'touchstart',
    ({ target }) => {
      if (!viewport.contains(target as Node)) lockTouch();
    },
    { capture: true, passive: true, signal },
  );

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
      lockTouch();
    },
    { capture: true, passive: true, signal },
  );
}
