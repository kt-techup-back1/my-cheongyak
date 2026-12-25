import type { Coordinates, MountedMap } from './naver-map';

const ZOOM = 16;
const MARGIN = { top: 48, right: 48, bottom: 48, left: 48, maxZoom: ZOOM };

export interface NoticePin {
  location: Coordinates;
  onSelect: () => void;
}

/**
 * 핀을 찍고 모두 보이게 지도를 맞춥니다. 돌려준 함수를 부르면 핀을 지웁니다.
 * 숨은 영역에서는 범위를 계산할 수 없어 크기가 생긴 뒤에 한 번만 맞춥니다.
 */
export function showNoticePins(
  { maps, map }: MountedMap,
  viewport: HTMLElement,
  pins: NoticePin[],
): () => void {
  const shown = pins.map(({ location, onSelect }) => {
    const position = new maps.LatLng(location.latitude, location.longitude);
    // SDK가 문자열을 HTML로 다룰 수 있어 서버에서 받은 공고 이름은 넘기지 않습니다.
    const marker = new maps.Marker({ map, position, title: '공고 위치' });
    return { position, marker, listener: maps.Event.addListener(marker, 'click', onSelect) };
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
  return () => {
    observer.disconnect();
    for (const { marker, listener } of shown) {
      maps.Event.removeListener(listener);
      marker.setMap(null);
    }
  };
}
