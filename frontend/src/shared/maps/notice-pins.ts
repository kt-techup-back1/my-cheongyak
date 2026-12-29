import type { Coordinates, KakaoOverlay, MountedMap } from './kakao-map';
import type { PinDisplay } from './pin-summary';

const SINGLE_LEVEL = 3;
const BOUNDS_PADDING = 48;
const Z_DEFAULT = 10;
const Z_ACTIVE = 30;
const Z_SELECTED = 40;

export interface NoticePin {
  id: string;
  location: Coordinates;
  display: PinDisplay;
  onSelect: (viaKeyboard: boolean) => void;
}

export interface ShowNoticePinsOptions {
  /** 오버레이 재생성 시 기존 선택 핀의 aria-pressed·data-selected·zIndex를 즉시 복원합니다. */
  initialSelectedId?: string;
  /** 오버레이 재생성 직전에 포커스돼 있던 핀의 키보드 포커스를 선택 없이 복원합니다. */
  initialFocusedId?: string;
  /** 기본값 true. 축척 재묶음처럼 좌표 집합이 같을 때는 false로 지도 범위를 유지합니다. */
  fitViewport?: boolean;
  /** 핀에 맞춰 지도 범위를 옮긴 뒤 부릅니다. */
  onFit?: () => void;
}

export interface NoticePinController {
  setSelected(id: string | undefined): void;
  focusPin(id: string): void;
  getFocusedPinId(): string | undefined;
  clear(): void;
}

function createPinElement(
  pin: NoticePin,
  initialSelected: boolean,
  onElevate: (elevated: boolean) => void,
): { anchor: HTMLDivElement; button: HTMLButtonElement; cleanup: () => void } {
  const anchor = document.createElement('div');
  anchor.className = 'notice-pin-anchor';

  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'notice-pin';
  button.dataset.state = pin.display.hasData ? 'priced' : 'unknown';
  button.dataset.selected = initialSelected ? 'true' : 'false';
  if (pin.display.count > 1) button.dataset.grouped = 'true';
  button.setAttribute('aria-pressed', initialSelected ? 'true' : 'false');
  button.setAttribute('aria-label', pin.display.ariaLabel);

  if (pin.display.areaText) {
    const area = document.createElement('span');
    area.className = 'notice-pin-area';
    area.textContent = pin.display.areaText;
    button.append(area, ' ');
  }

  const price = document.createElement('span');
  price.className = 'notice-pin-price';
  price.textContent = pin.display.priceText;
  button.append(price);

  const onClick = (event: MouseEvent) => {
    event.stopPropagation();
    pin.onSelect(event.detail === 0);
  };
  const onEnter = () => onElevate(true);
  const onLeave = () => onElevate(false);

  button.addEventListener('click', onClick);
  button.addEventListener('mouseenter', onEnter);
  button.addEventListener('mouseleave', onLeave);
  button.addEventListener('focus', onEnter);
  button.addEventListener('blur', onLeave);

  anchor.append(button);
  return {
    anchor,
    button,
    cleanup: () => {
      button.removeEventListener('click', onClick);
      button.removeEventListener('mouseenter', onEnter);
      button.removeEventListener('mouseleave', onLeave);
      button.removeEventListener('focus', onEnter);
      button.removeEventListener('blur', onLeave);
    },
  };
}

/**
 * 카카오맵 clickable CustomOverlay로 가격·평수 핀을 찍고 모두 보이게 지도를 맞춥니다.
 * 선택 상태는 오버레이를 다시 만들지 않고 돌려준 제어 객체로 갱신합니다.
 */
export function showNoticePins(
  { maps, map }: MountedMap,
  viewport: HTMLElement,
  pins: NoticePin[],
  options: ShowNoticePinsOptions = {},
): NoticePinController {
  let selectedId: string | undefined = options.initialSelectedId;
  const fitViewport = options.fitViewport ?? true;

  const shown: Array<{
    id: string;
    position: object;
    overlay: KakaoOverlay;
    button: HTMLButtonElement;
    cleanupDom: () => void;
  }> = pins.map((pin) => {
    const position = new maps.LatLng(pin.location.latitude, pin.location.longitude);
    const initiallySelected = selectedId === pin.id;
    const { anchor, button, cleanup } = createPinElement(pin, initiallySelected, (elevated) => {
      const isSelected = selectedId === pin.id;
      overlay.setZIndex?.(isSelected ? Z_SELECTED : elevated ? Z_ACTIVE : Z_DEFAULT);
    });
    const overlay = new maps.CustomOverlay({
      map,
      position,
      content: anchor,
      xAnchor: 0.5,
      yAnchor: 1,
      clickable: true,
      zIndex: initiallySelected ? Z_SELECTED : Z_DEFAULT,
    });
    return {
      id: pin.id,
      position,
      overlay,
      button,
      cleanupDom: cleanup,
    };
  });

  if (options.initialFocusedId) {
    shown
      .find((item) => item.id === options.initialFocusedId)
      ?.button.focus({ preventScroll: true });
  }

  const [first, ...rest] = shown;
  let observer: ResizeObserver | undefined;
  if (fitViewport) {
    observer = new ResizeObserver(([entry]) => {
      if (!first || !entry?.contentRect.width || !entry.contentRect.height) return;
      observer?.disconnect();
      map.relayout();
      if (rest.length) {
        const bounds = new maps.LatLngBounds();
        for (const { position } of shown) bounds.extend(position);
        map.setBounds(bounds, BOUNDS_PADDING, BOUNDS_PADDING, BOUNDS_PADDING, BOUNDS_PADDING);
      } else {
        map.setCenter(first.position);
        map.setLevel(SINGLE_LEVEL);
      }
      options.onFit?.();
    });
    observer.observe(viewport);
  }

  return {
    setSelected(id: string | undefined) {
      selectedId = id;
      for (const item of shown) {
        const active = item.id === id;
        item.button.dataset.selected = active ? 'true' : 'false';
        item.button.setAttribute('aria-pressed', active ? 'true' : 'false');
        item.overlay.setZIndex?.(active ? Z_SELECTED : Z_DEFAULT);
      }
    },
    focusPin(id: string) {
      shown.find((item) => item.id === id)?.button.focus({ preventScroll: true });
    },
    getFocusedPinId() {
      const active = document.activeElement;
      return shown.find((item) => item.button === active)?.id;
    },
    clear() {
      observer?.disconnect();
      for (const { overlay, cleanupDom } of shown) {
        cleanupDom();
        overlay.setMap(null);
      }
    },
  };
}
