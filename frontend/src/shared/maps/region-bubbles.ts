import type { Region } from '../api/queries';
import type { RegionNoticeCount } from '../api/types';
import { regionName } from '../domain/labels';
import type { Coordinates, MountedMap } from './kakao-map';

/** 카카오맵 축척은 클수록 멉니다. 이 값 이상이면 핀 대신 지역 말풍선을 보입니다. */
export const REGION_BUBBLE_LEVEL = 10;
/** 말풍선을 눌렀을 때의 축척입니다. 핀이 보이도록 전환 축척보다 가까워야 합니다. */
export const REGION_FOCUS_LEVEL = REGION_BUBBLE_LEVEL - 1;

/**
 * 지역 이름표를 두는 고정 위치이며 공고 위치가 아닙니다. 서울은 점 위에, 더 남쪽의 경기는 점 아래에 그려
 * 어느 축척에서도 두 말풍선이 겹치지 않습니다.
 */
const spots: Record<Region, { location: Coordinates; yAnchor: number }> = {
  SEOUL: { location: { latitude: 37.5665, longitude: 126.978 }, yAnchor: 1 },
  GYEONGGI: { location: { latitude: 37.4, longitude: 127.1 }, yAnchor: 0 },
};

function line(className: string, text: string): HTMLSpanElement {
  const element = document.createElement('span');
  element.className = className;
  element.textContent = text;
  return element;
}

function bubbleElement(
  count: RegionNoticeCount,
  closingWithinDays: number,
  onSelect: (viaKeyboard: boolean) => void,
): HTMLButtonElement {
  const name = regionName[count.region];
  const closing = count.closingSoonCount
    ? `${closingWithinDays}일 내 마감 ${count.closingSoonCount}건`
    : undefined;
  const open = `접수 중 ${count.openCount}건`;
  const upcoming = `예정 ${count.upcomingCount}건`;

  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'region-bubble';
  // 접근성 이름은 보이는 문구를 같은 순서로 담아야 음성 명령으로도 고를 수 있습니다.
  const visible = [closing, name, open, upcoming].filter(Boolean).join(' ');
  button.setAttribute('aria-label', `${visible}, 이 지역 공고 보기`);
  // 문구 사이의 공백은 화면에는 보이지 않지만 버튼의 글자를 읽을 때 낱말이 붙지 않게 합니다.
  if (closing) button.append(line('region-bubble-closing', closing), ' ');
  button.append(
    line('region-bubble-name', name),
    ' ',
    line('region-bubble-open', open),
    ' ',
    line('region-bubble-upcoming', upcoming),
  );
  button.addEventListener('click', (event) => {
    event.stopPropagation();
    onSelect(event.detail === 0);
  });
  return button;
}

/** 지역 말풍선을 지도에 올리고, 내릴 때 부를 함수를 돌려줍니다. */
export function showRegionBubbles(
  { maps, map }: MountedMap,
  regions: RegionNoticeCount[],
  closingWithinDays: number,
  onSelect: (region: Region, viaKeyboard: boolean) => void,
): () => void {
  const overlays = regions.map((count) => {
    const { location, yAnchor } = spots[count.region];
    return new maps.CustomOverlay({
      map,
      position: new maps.LatLng(location.latitude, location.longitude),
      content: bubbleElement(count, closingWithinDays, (viaKeyboard) =>
        onSelect(count.region, viaKeyboard),
      ),
      xAnchor: 0.5,
      yAnchor,
      clickable: true,
    });
  });
  return () => overlays.forEach((overlay) => overlay.setMap(null));
}

export function focusRegion({ maps, map }: MountedMap, region: Region): void {
  const { latitude, longitude } = spots[region].location;
  map.setCenter(new maps.LatLng(latitude, longitude));
  map.setLevel(REGION_FOCUS_LEVEL);
}
