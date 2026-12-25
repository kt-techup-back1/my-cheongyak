import { useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router';
import { naverMapClientId } from '../../shared/config/runtime';
import { naverSearchUrl } from '../../shared/lib/links';
import { mountNaverMap, type Coordinates, type MountedMap } from '../../shared/maps/naver-map';
import { showNoticePins, type NoticePinController } from '../../shared/maps/notice-pins';
import {
  buildPinDisplay,
  formatNoticeSelectionMeta,
  type PinDisplay,
} from '../../shared/maps/pin-summary';
import { RetryButton } from './RetryButton';
import { useNoticeLocations, type NoticeLocationEntry } from './useNoticeLocations';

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

/** 좌표가 같은 공고는 핀 하나에 모읍니다. */
function groupByLocation(
  results: ReadonlyMap<string, NoticeLocationEntry>,
  notices: readonly Notice[],
): PinGroup[] {
  const titleById = new Map(notices.map(({ id, title }) => [id, title]));
  const groups = new Map<
    string,
    {
      key: string;
      location: Coordinates;
      ids: string[];
      entries: Array<{ title: string; metrics: NoticeLocationEntry['metrics'] }>;
    }
  >();
  for (const [id, { location, metrics }] of results) {
    if (!location) continue;
    const key = `${location.latitude},${location.longitude}`;
    const group = groups.get(key) ?? { key, location, ids: [], entries: [] };
    group.ids.push(id);
    group.entries.push({ title: titleById.get(id) ?? '공고', metrics });
    groups.set(key, group);
  }
  return [...groups.values()].map(({ key, location, ids, entries }) => ({
    key,
    location,
    ids,
    display: buildPinDisplay(entries),
  }));
}

interface Props {
  /** 목록에 보이는 공고입니다. 목록을 아직 받지 못했으면 undefined입니다. */
  notices: Notice[] | undefined;
  /** 핀을 고르거나 해제하면 목록에서 강조할 공고를 알립니다. */
  onSelect: (id: string | undefined) => void;
}

export function NoticeMap({ notices, onSelect }: Props) {
  const clientId = naverMapClientId();
  const viewport = useRef<HTMLDivElement>(null);
  const controllerRef = useRef<NoticePinController | undefined>(undefined);
  const selectionRef = useRef<HTMLDivElement>(null);
  const focusSelectionRef = useRef(false);
  const [mounted, setMounted] = useState<MountedMap>();
  const [failure, setFailure] = useState<string>();

  useEffect(() => {
    if (!clientId || !viewport.current) return;
    const controller = new AbortController();
    const { signal } = controller;
    const onFailure = (error: unknown) => {
      if (!signal.aborted) {
        setFailure(error instanceof Error ? error.message : '네이버지도를 불러오지 못했습니다.');
      }
    };
    mountNaverMap(viewport.current, { clientId, signal, onLateFailure: onFailure }).then(
      (map) => !signal.aborted && setMounted(map),
      onFailure,
    );
    return () => controller.abort();
  }, [clientId]);

  const live = Boolean(clientId) && !failure;
  const ids = useMemo(() => (notices ?? []).map(({ id }) => id), [notices]);
  const { lookup, retry } = useNoticeLocations(ids, clientId, live && Boolean(mounted));
  const results = lookup?.results;
  const groups = useMemo(
    () => (results && notices ? groupByLocation(results, notices) : []),
    [results, notices],
  );
  // 검색 조건이 바뀌어 핀이 사라지면 같은 객체가 아니므로 선택도 함께 풀립니다.
  const [selection, setSelection] = useState<string[]>();
  const selected = groups.find(({ ids }) => ids.join() === selection?.join());

  /* 핀 위치와 표시 문구가 같으면 다시 그리지 않아, 사용자가 옮긴 지도 범위를 유지합니다. */
  const signature = JSON.stringify(groups);
  useEffect(() => {
    if (!live || !mounted || !viewport.current) return;
    const pins = JSON.parse(signature) as PinGroup[];
    const controller = showNoticePins(
      mounted,
      viewport.current,
      pins.map(({ key, location, ids, display }) => ({
        id: key,
        location,
        display,
        onSelect: (viaKeyboard) => {
          focusSelectionRef.current = viaKeyboard;
          setSelection(ids);
        },
      })),
    );
    controllerRef.current = controller;
    return () => {
      controller.clear();
      if (controllerRef.current === controller) controllerRef.current = undefined;
    };
  }, [live, mounted, signature]);

  const selectedKey = selected?.key;
  useEffect(() => {
    controllerRef.current?.setSelected(selectedKey);
    if (selectedKey && focusSelectionRef.current) {
      focusSelectionRef.current = false;
      selectionRef.current?.querySelector<HTMLAnchorElement>('a')?.focus();
    }
  }, [selectedKey]);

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
    setSelection(undefined);
    controllerRef.current?.focusPin(pinKey);
  };

  const status = failure
    ? `${failure} 참고 지도를 표시합니다.`
    : clientId
      ? mounted
        ? `네이버지도 · ${pinStatus()}`
        : '네이버지도 불러오는 중'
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
        <a href={naverSearchUrl('서울특별시')} target="_blank" rel="noopener noreferrer">
          네이버지도에서 열기 ↗
        </a>
      </div>
      <div className="map-stage">
        <div
          ref={viewport}
          className="naver-map"
          aria-label="네이버지도 서울·경기"
          role="region"
          hidden={!live}
        />
        {live && selected && (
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
