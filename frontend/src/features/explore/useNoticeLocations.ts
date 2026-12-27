import { useEffect, useState } from 'react';
import { ApiError } from '../../shared/api/errors';
import { fetchNoticeDetail } from '../../shared/api/queries';
import type { Coordinates } from '../../shared/maps/kakao-map';
import { resolveNoticeLocationWithPlaces } from '../../shared/maps/notice-location';
import { extractNoticePinMetrics, type NoticePinMetrics } from '../../shared/maps/pin-summary';

/** 상세 조회와 지도 검색을 동시에 보내는 수입니다. 요청 제한(IP당 분당 300회)을 다른 화면과 나눠 씁니다. */
const CONCURRENCY = 4;

export interface NoticeLocationEntry {
  /** 찾지 못한 공고는 null입니다. */
  location: Coordinates | null;
  metrics: NoticePinMetrics;
}

interface Lookup {
  key: string;
  results: ReadonlyMap<string, NoticeLocationEntry>;
  failed: number;
  error?: unknown;
}

async function locate(
  id: string,
  appKey: string,
  signal: AbortSignal,
): Promise<NoticeLocationEntry> {
  const detail = await fetchNoticeDetail(id, signal);
  const metrics = extractNoticePinMetrics(detail);
  const location = await resolveNoticeLocationWithPlaces(
    {
      region: detail.region,
      noticeAddress: detail.noticeAddress,
      complexes: detail.complexes.map(({ name, address }) => ({ name, address })),
      title: detail.title,
    },
    appKey,
    signal,
  );
  return { location, metrics };
}

/**
 * 현재 화면에 표시할 공고 ID마다 위치와 주택형 가격·면적을 찾습니다.
 * 카카오 정책에 따라 좌표는 현재 화면 표시에 필요한 동안만 상태에 두고, 화면 조건이 바뀌거나
 * 떠나면 재사용 캐시에 남기지 않고 즉시 비웁니다.
 */
export function useNoticeLocations(ids: string[], appKey: string, enabled: boolean) {
  const [attempt, setAttempt] = useState(0);
  const [lookup, setLookup] = useState<Lookup>();
  const idList = ids.join();
  const key = `${attempt}:${idList}`;

  useEffect(() => {
    if (!enabled || !idList) return;
    const controller = new AbortController();
    const { signal } = controller;
    const all = idList.split(',');
    const queue = [...all];
    const resolved = new Map<string, NoticeLocationEntry>();
    let failed = 0;
    let error: unknown;
    const publish = () => {
      setLookup({ key, results: new Map(resolved), failed, error });
    };
    async function work() {
      for (let id = queue.shift(); id && !signal.aborted; id = queue.shift()) {
        try {
          const entry = await locate(id, appKey, signal);
          if (signal.aborted) return;
          resolved.set(id, entry);
        } catch (reason) {
          if (signal.aborted) return;
          failed += 1;
          error = reason;
          // 요청 제한에 걸리면 남은 공고도 거절되므로 보내지 않고 실패로 셉니다.
          if (reason instanceof ApiError && reason.status === 429) failed += queue.splice(0).length;
        }
        publish();
      }
    }
    publish();
    for (let index = 0; index < CONCURRENCY; index += 1) void work();
    return () => controller.abort();
  }, [appKey, enabled, idList, key]);

  return {
    lookup: enabled && lookup?.key === key ? lookup : undefined,
    retry: () => setAttempt((current) => current + 1),
  };
}
