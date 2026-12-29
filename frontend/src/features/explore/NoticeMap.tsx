import { useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router';
import type { Region } from '../../shared/api/queries';
import { kakaoMapsJsKey } from '../../shared/config/runtime';
import { kakaoMapSearchUrl } from '../../shared/lib/links';
import {
  mountKakaoMap,
  type Coordinates,
  type KakaoPoint,
  type MountedMap,
} from '../../shared/maps/kakao-map';
import { showNoticePins, type NoticePinController } from '../../shared/maps/notice-pins';
import {
  buildPinDisplay,
  formatNoticeSelectionMeta,
  type PinDisplay,
} from '../../shared/maps/pin-summary';
import { RetryButton } from './RetryButton';
import { useNoticeLocations, type NoticeLocationEntry } from './useNoticeLocations';
import { useRegionBubbles } from './useRegionBubbles';

const OVERLAP_Y = 48;
const MIN_PIN_WIDTH = 64;
const MAX_PIN_WIDTH = 176;
const PIN_HORIZONTAL_CHROME = 20;

function estimateLineWidth(text: string, cjkPx: number, asciiPx: number): number {
  let width = 0;
  for (const ch of text) {
    width += /[\uAC00-\uD7A3\u3131-\u318E]/.test(ch) ? cjkPx : asciiPx;
  }
  return width;
}

/** 실제 `.notice-pin` 텍스트 폭과 패딩을 반영해 픽셀 겹침 판정용 폭을 추정합니다. */
function estimatePinWidth(display: PinDisplay): number {
  const areaWidth = display.areaText ? estimateLineWidth(display.areaText, 11.5, 6.8) : 0;
  const priceWidth = estimateLineWidth(display.priceText, 13.5, 8);
  const raw = Math.ceil(Math.max(areaWidth, priceWidth)) + PIN_HORIZONTAL_CHROME;
  return Math.min(MAX_PIN_WIDTH, Math.max(MIN_PIN_WIDTH, raw));
}

interface Notice {
  id: string;
  title: string;
}

interface PinGroup {
  key: string;
  location: Coordinates;
  ids: string[];
  display: PinDisplay;
}

/** 지도를 옮겼는지 비교하기 위한 값입니다. 축척이나 중심을 읽을 수 없으면 옮기지 않은 것으로 봅니다. */
function viewOf({ map }: MountedMap): string | undefined {
  const center = map.getCenter?.();
  return (
    center && `${map.getLevel?.()}:${center.getLat().toFixed(4)},${center.getLng().toFixed(4)}`
  );
}

/** 지도를 쓸 수 없으면 핀 없이 배경만 보여줍니다. */
function ReferenceMap() {
  return (
    <figure className="map-example">
      <figcaption>참고 지도 · 공고 위치를 표시하지 않습니다</figcaption>
      <div className="map-grid" />
      <p className="map-credit">
        지도 배경(2014){' '}
        <a
          href="https://commons.wikimedia.org/wiki/File:Map_Seoul.jpg"
          target="_blank"
          rel="noopener noreferrer"
        >
          XIIIfromTOKYO · OpenStreetMap 기여자
        </a>{' '}
        ·{' '}
        <a
          href="https://creativecommons.org/licenses/by-sa/2.0/"
          target="_blank"
          rel="noopener noreferrer"
        >
          CC BY-SA 2.0
        </a>{' '}
        (크기·형식 변경)
      </p>
    </figure>
  );
}

function projectPoint(mounted: MountedMap | undefined, location: Coordinates): KakaoPoint | null {
  if (!mounted) return null;
  const projection = mounted.map.getProjection?.();
  if (!projection) return null;
  const latlng = new mounted.maps.LatLng(location.latitude, location.longitude);
  const point =
    projection.containerPointFromCoords?.(latlng) ?? projection.pointFromCoords?.(latlng);
  if (!point || !Number.isFinite(point.x) || !Number.isFinite(point.y)) return null;
  return point;
}

/**
 * 좌표가 같은 공고를 먼저 묶고, 현재 축척의 픽셀 투영이 가능하면 화면상 겹치는 핀도
 * 하나의 겹침 핀으로 묶어 선택 패널에서 모든 공고에 접근할 수 있게 합니다.
 */
function groupByLocation(
  results: ReadonlyMap<string, NoticeLocationEntry>,
  notices: readonly Notice[],
  mounted: MountedMap | undefined,
): PinGroup[] {
  const exact = new Map<
    string,
    {
      location: Coordinates;
      ids: string[];
      entries: Array<{ title: string; metrics: NoticeLocationEntry['metrics'] }>;
    }
  >();
  for (const { id, title } of notices) {
    const entry = results.get(id);
    if (!entry?.location) continue;
    const { location, metrics } = entry;
    const key = `${location.latitude},${location.longitude}`;
    const group = exact.get(key) ?? { location, ids: [], entries: [] };
    group.ids.push(id);
    group.entries.push({ title, metrics });
    exact.set(key, group);
  }

  const clusters: Array<{
    location: Coordinates;
    point: KakaoPoint | null;
    ids: string[];
    entries: Array<{ title: string; metrics: NoticeLocationEntry['metrics'] }>;
    display: PinDisplay;
    width: number;
  }> = [];

  for (const group of exact.values()) {
    const point = projectPoint(mounted, group.location);
    const groupDisplay = buildPinDisplay(group.entries);
    const groupWidth = estimatePinWidth(groupDisplay);
    const overlapping =
      point &&
      clusters.find(
        (cluster) =>
          cluster.point &&
          Math.abs(cluster.point.x - point.x) < (cluster.width + groupWidth) / 2 &&
          Math.abs(cluster.point.y - point.y) < OVERLAP_Y,
      );
    if (overlapping) {
      overlapping.ids.push(...group.ids);
      overlapping.entries.push(...group.entries);
      overlapping.display = buildPinDisplay(overlapping.entries);
      overlapping.width = estimatePinWidth(overlapping.display);
    } else {
      clusters.push({
        location: group.location,
        point,
        ids: [...group.ids],
        entries: [...group.entries],
        display: groupDisplay,
        width: groupWidth,
      });
    }
  }

  return clusters.map(({ location, ids, display }) => ({
    key: `${location.latitude},${location.longitude}:${ids.join(',')}`,
    location,
    ids,
    display,
  }));
}

interface Props {
  /** 목록에 보이는 공고입니다. 목록을 아직 받지 못했으면 undefined입니다. */
  notices: Notice[] | undefined;
  /** 핀을 고르거나 해제하면 목록에서 강조할 공고를 알립니다. */
  onSelect: (id: string | undefined) => void;
  /** 어떤 서버 목록을 보는지 나타냅니다. 같으면 화면 안 필터만 바뀐 것입니다. */
  listKey: string;
  /** 지역 말풍선을 보여도 되는 목록인지 여부입니다. */
  regionSummary: boolean;
  onRegionSelect: (region: Region) => void;
  /** 말풍선으로 고른 지역 목록의 listKey입니다. 새 핀에 맞춰 누른 범위를 덮어쓰지 않습니다. */
  regionListKey: (region: Region) => string;
}

export function NoticeMap({
  notices,
  onSelect,
  listKey,
  regionSummary,
  onRegionSelect,
  regionListKey,
}: Props) {
  const appKey = kakaoMapsJsKey();
  const viewport = useRef<HTMLDivElement>(null);
  const controllerRef = useRef<NoticePinController | undefined>(undefined);
  const selectionRef = useRef<HTMLDivElement>(null);
  const focusSelectionRef = useRef(false);
  const focusedNoticeIdsRef = useRef<string[] | undefined>(undefined);
  const selectedKeyRef = useRef<string | undefined>(undefined);
  const lastFittedLocationsRef = useRef<string>('');
  const fittedRef = useRef<{ view: string | undefined; listKey: string } | undefined>(undefined);
  const heldListRef = useRef<{ from: string; to: string } | undefined>(undefined);
  const [mounted, setMounted] = useState<MountedMap>();
  const [failure, setFailure] = useState<string>();
  const [clusterVersion, setClusterVersion] = useState(0);

  useEffect(() => {
    if (!appKey || !viewport.current) return;
    const controller = new AbortController();
    const { signal } = controller;
    const onFailure = (error: unknown) => {
      if (!signal.aborted) {
        setFailure(error instanceof Error ? error.message : '카카오맵을 불러오지 못했습니다.');
      }
    };
    mountKakaoMap(viewport.current, { appKey, signal, onLateFailure: onFailure }).then(
      (map) => !signal.aborted && setMounted(map),
      onFailure,
    );
    return () => controller.abort();
  }, [appKey]);

  useEffect(() => {
    if (!mounted) return;
    const onViewportChange = () => setClusterVersion((version) => version + 1);
    mounted.maps.event.addListener(mounted.map, 'zoom_changed', onViewportChange);
    mounted.maps.event.addListener(mounted.map, 'idle', onViewportChange);
    return () => {
      mounted.maps.event.removeListener(mounted.map, 'zoom_changed', onViewportChange);
      mounted.maps.event.removeListener(mounted.map, 'idle', onViewportChange);
    };
  }, [mounted]);

  const live = Boolean(appKey) && !failure;
  const ids = useMemo(() => (notices ?? []).map(({ id }) => id), [notices]);
  const idList = ids.join(',');
  const { lookup, retry } = useNoticeLocations(ids, appKey, live && Boolean(mounted));
  const results = lookup?.results;
  const groups = useMemo(() => {
    void clusterVersion;
    return results && notices ? groupByLocation(results, notices, mounted) : [];
  }, [results, notices, mounted, clusterVersion]);

  const [selection, setSelection] = useState<string[]>();

  const regions = useRegionBubbles(
    live ? mounted : undefined,
    regionSummary,
    (region, viaKeyboard) => {
      heldListRef.current = { from: listKey, to: regionListKey(region) };
      // 누른 말풍선은 사라지므로 키보드 사용자의 위치를 지도에 남깁니다.
      if (viaKeyboard) viewport.current?.focus({ preventScroll: true });
      setSelection(undefined);
      onRegionSelect(region);
    },
  );

  // 필터·검색·페이지 변경으로 공고 목록이 바뀌어 선택 공고가 사라지면 상태를 비워 재오픈을 막습니다.
  useEffect(() => {
    const visible = new Set(idList ? idList.split(',') : []);
    setSelection((current) => {
      if (!current?.length) return current;
      const next = current.filter((id) => visible.has(id));
      if (next.length) return next.length === current.length ? current : next;
      focusSelectionRef.current = false;
      return undefined;
    });
  }, [idList]);

  const selected = selection?.length
    ? groups.find(({ ids: groupIds }) => selection.some((id) => groupIds.includes(id)))
    : undefined;
  const selectedKey = selected?.key;

  const locationSignature = useMemo(() => {
    if (!results) return '';
    return [...results.entries()]
      .filter(([, entry]) => entry.location !== null)
      .map(([id, entry]) => `${id}:${entry.location!.latitude},${entry.location!.longitude}`)
      .join('|');
  }, [results]);

  /* 핀 위치와 표시 문구가 같으면 다시 그리지 않아, 사용자가 옮긴 지도 범위를 유지합니다. */
  const signature = JSON.stringify(groups);
  useEffect(() => {
    if (!live || !mounted || !viewport.current) return;
    const pins = JSON.parse(signature) as PinGroup[];
    const held = heldListRef.current;
    if (held && listKey !== held.from && listKey !== held.to) heldListRef.current = undefined;
    // 사용자가 지도를 옮긴 뒤 화면 안 필터만 바꾸면 옮긴 범위를 그대로 둡니다.
    const fitted = fittedRef.current;
    const keepUserView = fitted?.listKey === listKey && fitted.view !== viewOf(mounted);
    const fitViewport =
      locationSignature !== lastFittedLocationsRef.current &&
      heldListRef.current?.to !== listKey &&
      !keepUserView;
    lastFittedLocationsRef.current = locationSignature;
    const pendingFocusIds = focusedNoticeIdsRef.current;
    focusedNoticeIdsRef.current = undefined;
    const initialFocusedId = pendingFocusIds?.length
      ? pins.find(({ ids: pinIds }) => pendingFocusIds.some((id) => pinIds.includes(id)))?.key
      : undefined;
    const controller = showNoticePins(
      mounted,
      viewport.current,
      pins.map(({ key, location, ids: pinIds, display }) => ({
        id: key,
        location,
        display,
        onSelect: (viaKeyboard) => {
          focusSelectionRef.current = viaKeyboard;
          setSelection(pinIds);
        },
      })),
      {
        initialSelectedId: selectedKeyRef.current,
        initialFocusedId,
        fitViewport,
        onFit: () => {
          fittedRef.current = { view: viewOf(mounted), listKey };
        },
      },
    );
    controllerRef.current = controller;
    return () => {
      const focusedKey = controller.getFocusedPinId();
      focusedNoticeIdsRef.current = focusedKey
        ? pins.find(({ key }) => key === focusedKey)?.ids
        : undefined;
      controller.clear();
      if (controllerRef.current === controller) controllerRef.current = undefined;
    };
  }, [live, mounted, signature, locationSignature, listKey]);

  useEffect(() => {
    selectedKeyRef.current = selectedKey;
    controllerRef.current?.setSelected(selectedKey);
    if (selectedKey && focusSelectionRef.current) {
      focusSelectionRef.current = false;
      selectionRef.current?.querySelector<HTMLAnchorElement>('a')?.focus();
    }
  }, [selectedKey, signature]);

  const selectedId = selected?.ids[0];
  useEffect(() => onSelect(selectedId), [selectedId, onSelect]);

  const searching = (lookup?.results.size ?? 0) + (lookup?.failed ?? 0) < ids.length;
  function pinStatus() {
    if (!notices) return '공고 목록을 받으면 위치를 표시합니다';
    if (!notices.length) return '표시할 공고가 없습니다';
    const found = groups.reduce((count, group) => count + group.ids.length, 0);
    if (searching) return `위치를 찾는 중 · 표시 ${found}건`;
    const missing = (lookup?.results.size ?? 0) - found;
    return [
      `표시 ${found}건`,
      missing > 0 && `위치를 못 찾은 ${missing}건`,
      lookup?.failed && `조회 실패 ${lookup.failed}건`,
    ]
      .filter(Boolean)
      .join(' · ');
  }

  const closeSelection = (pinKey: string) => {
    focusSelectionRef.current = false;
    setSelection(undefined);
    controllerRef.current?.focusPin(pinKey);
  };

  const mapText = regions.shown ? '지역별 접수 중·예정 공고 수(전체 공고 기준)' : pinStatus();
  const status = failure
    ? `${failure} 참고 지도를 표시합니다.`
    : appKey
      ? mounted
        ? `카카오맵 · ${mapText}`
        : '카카오맵 불러오는 중'
      : '참고 지도';
  return (
    <div id="variant-map">
      <div className="map-provider">
        <p role="status">{status}</p>
        {live && !searching && Boolean(lookup?.failed) && (
          <RetryButton key={lookup?.key} error={lookup?.error} onRetry={retry}>
            위치 다시 조회
          </RetryButton>
        )}
        {regions.error && (
          <>
            <p role="alert">지역별 공고 수를 불러오지 못했습니다.</p>
            <RetryButton error={regions.error} onRetry={regions.retry}>
              공고 수 다시 조회
            </RetryButton>
          </>
        )}
        <a href={kakaoMapSearchUrl('서울특별시')} target="_blank" rel="noopener noreferrer">
          카카오맵에서 열기 ↗
        </a>
      </div>
      <div className="map-stage">
        <div
          ref={viewport}
          className="kakao-map"
          aria-label="카카오맵 서울·경기"
          role="region"
          tabIndex={-1}
          data-regions={regions.shown || undefined}
          hidden={!live}
        />
        {live && selected && !regions.shown && (
          <div
            ref={selectionRef}
            className="map-selection"
            onKeyDown={(event) => {
              if (event.key === 'Escape') closeSelection(selected.key);
            }}
          >
            <ul>
              {notices
                ?.filter(({ id }) => selected.ids.includes(id))
                .map(({ id, title }) => {
                  const entry = results?.get(id);
                  return (
                    <li key={id}>
                      <Link to={`/notice/${id}`}>
                        <strong>{title}</strong> 상세 보기
                      </Link>
                      {entry && (
                        <span className="map-selection-meta">
                          {formatNoticeSelectionMeta(entry.metrics)}
                        </span>
                      )}
                    </li>
                  );
                })}
            </ul>
            <button type="button" onClick={() => closeSelection(selected.key)}>
              닫기
            </button>
          </div>
        )}
      </div>
      <div className="map-fallback" hidden={live}>
        {!live && <ReferenceMap />}
      </div>
    </div>
  );
}
