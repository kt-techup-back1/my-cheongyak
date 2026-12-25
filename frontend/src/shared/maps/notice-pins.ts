import type { Coordinates, MountedMap, NaverMarker } from './naver-map';
import type { PinDisplay } from './pin-summary';

const ZOOM = 16;
const MARGIN = { top: 48, right: 48, bottom: 48, left: 48, maxZoom: ZOOM };
const Z_DEFAULT = 10;
const Z_ACTIVE = 30;
const Z_SELECTED = 40;

export interface NoticePin {
  id: string;
  location: Coordinates;
  display: PinDisplay;
  onSelect: (viaKeyboard: boolean) => void;
}

export interface NoticePinController {
  setSelected(id: string | undefined): void;
  focusPin(id: string): void;
  clear(): void;
}

function createPinElement(
  pin: NoticePin,
  onElevate: (elevated: boolean) => void,
): { anchor: HTMLDivElement; button: HTMLButtonElement; cleanup: () => void } {
  const anchor = document.createElement('div');
  anchor.className = 'notice-pin-anchor';

  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'notice-pin';
  button.dataset.state = pin.display.hasData ? 'priced' : 'unknown';
  button.dataset.selected = 'false';
  if (pin.display.count > 1) button.dataset.grouped = 'true';
  button.setAttribute('aria-pressed', 'false');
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
 * 가격·평수 커스텀 핀을 찍고 모두 보이게 지도를 맞춥니다.
 * 선택 상태는 마커를 다시 만들지 않고 돌려준 제어 객체로 갱신합니다.
 */
export function showNoticePins(
  { maps, map }: MountedMap,
  viewport: HTMLElement,
  pins: NoticePin[],
): NoticePinController {
  let selectedId: string | undefined;

  const shown: Array<{
    id: string;
    position: object;
    marker: NaverMarker;
    button: HTMLButtonElement;
    listener: object;
    cleanupDom: () => void;
  }> = pins.map((pin) => {
    const position = new maps.LatLng(pin.location.latitude, pin.location.longitude);
    const { anchor, button, cleanup } = createPinElement(pin, (elevated) => {
      const isSelected = selectedId === pin.id;
      marker.setZIndex?.(isSelected ? Z_SELECTED : elevated ? Z_ACTIVE : Z_DEFAULT);
    });
    // SDK가 문자열을 HTML로 다룰 수 있어 서버에서 받은 공고 이름은 title에 넘기지 않습니다.
    const marker = new maps.Marker({
      map,
      position,
      title: '공고 위치',
      icon: { content: anchor },
      zIndex: Z_DEFAULT,
    });
    return {
      id: pin.id,
      position,
      marker,
      button,
      listener: maps.Event.addListener(marker, 'click', () => pin.onSelect(false)),
      cleanupDom: cleanup,
    };
  });

  const [first, ...rest] = shown;
  const observer = new ResizeObserver(([entry]) => {
    if (!first || !entry?.contentRect.width || !entry.contentRect.height) return;
    observer.disconnect();
    map.autoResize();
    if (rest.length) {
      map.fitBounds(
        shown.map(({ position }) => position),
        MARGIN,
      );
    } else {
      map.setCenter(first.position);
      map.setZoom(ZOOM);
    }
  });
  observer.observe(viewport);

  return {
    setSelected(id: string | undefined) {
      selectedId = id;
      for (const item of shown) {
        const active = item.id === id;
        item.button.dataset.selected = active ? 'true' : 'false';
        item.button.setAttribute('aria-pressed', active ? 'true' : 'false');
        item.marker.setZIndex?.(active ? Z_SELECTED : Z_DEFAULT);
      }
    },
    focusPin(id: string) {
      shown.find((item) => item.id === id)?.button.focus();
    },
    clear() {
      observer.disconnect();
      for (const { marker, listener, cleanupDom } of shown) {
        cleanupDom();
        maps.Event.removeListener(listener);
        marker.setMap(null);
      }
    },
  };
}
