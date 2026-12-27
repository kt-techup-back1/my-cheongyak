import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { mapSummaryQuery, type Region } from '../../shared/api/queries';
import type { MountedMap } from '../../shared/maps/kakao-map';
import {
  focusRegion,
  REGION_BUBBLE_LEVEL,
  showRegionBubbles,
} from '../../shared/maps/region-bubbles';

/**
 * 멀리서 보는 동안 지역별 공고 수를 조회해 말풍선으로 올립니다. 조회 중이거나 실패하면 shown이 false라 기존 핀이
 * 남으며, 실패를 0건으로 보이지 않습니다.
 */
export function useRegionBubbles(
  mounted: MountedMap | undefined,
  allowed: boolean,
  onSelect: (region: Region, viaKeyboard: boolean) => void,
) {
  const [far, setFar] = useState(false);
  const select = useRef(onSelect);
  useEffect(() => {
    select.current = onSelect;
  });

  useEffect(() => {
    if (!mounted) return;
    const read = () => setFar((mounted.map.getLevel?.() ?? 0) >= REGION_BUBBLE_LEVEL);
    read();
    mounted.maps.event.addListener(mounted.map, 'zoom_changed', read);
    return () => mounted.maps.event.removeListener(mounted.map, 'zoom_changed', read);
  }, [mounted]);

  const wanted = allowed && far && Boolean(mounted);
  const { data, error, refetch } = useQuery({ ...mapSummaryQuery, enabled: wanted });
  const shown = wanted && Boolean(data);

  useEffect(() => {
    if (!shown || !mounted || !data) return;
    return showRegionBubbles(mounted, data.regions, data.closingWithinDays, (region, keyboard) => {
      select.current(region, keyboard);
      focusRegion(mounted, region);
    });
  }, [shown, mounted, data]);

  return { shown, error: wanted && !data ? error : null, retry: () => void refetch() };
}
