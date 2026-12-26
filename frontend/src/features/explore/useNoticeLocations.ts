import { useEffect, useRef, useState } from 'react';
import { ApiError } from '../../shared/api/errors';
import { fetchNoticeDetail } from '../../shared/api/queries';
import type { Coordinates } from '../../shared/maps/naver-map';
import { resolveNoticeLocation } from '../../shared/maps/notice-location';

/** 상세 조회와 주소 검색을 동시에 보내는 수입니다. 요청 제한(IP당 분당 300회)을 다른 화면과 나눠 씁니다. */
const CONCURRENCY = 4;

interface Lookup {
  key: string;
  /** 찾지 못한 공고는 null입니다. */
  results: ReadonlyMap<string, Coordinates | null>;
  failed: number;
  error?: unknown;
}

async function locate(id: string, clientId: string, signal: AbortSignal) {
  const { noticeAddress, complexes } = await fetchNoticeDetail(id, signal);
  const addresses = new Set(
    [noticeAddress, ...complexes.map(({ address }) => address)]
      .map((address) => address?.trim())
      .filter((address): address is string => Boolean(address)),
  );
  for (const address of addresses) {
    const location = await resolveNoticeLocation(address, clientId, signal);
    if (location) return location;
  }
  return null;
}

/**
 * 공고 ID마다 위치를 찾습니다. 찾은 결과는 화면을 떠날 때까지 메모리에만 두고, 실패는 남기지 않아
 * 다시 조회할 수 있습니다. 공고 구성이 바뀌면 진행 중인 조회를 취소합니다.
 */
export function useNoticeLocations(ids: string[], clientId: string, enabled: boolean) {
  const cache = useRef(new Map<string, Coordinates | null>());
  const [attempt, setAttempt] = useState(0);
  const [lookup, setLookup] = useState<Lookup>();
  const idList = ids.join();
  const key = `${attempt}:${idList}`;

  useEffect(() => {
    if (!enabled || !idList) return;
    const controller = new AbortController();
    const { signal } = controller;
    const all = idList.split(',');
    const queue = all.filter((id) => !cache.current.has(id));
    let failed = 0;
    let error: unknown;
    const publish = () => {
      const results = new Map<string, Coordinates | null>();
      for (const id of all) {
        const location = cache.current.get(id);
        if (location !== undefined) results.set(id, location);
      }
      setLookup({ key, results, failed, error });
    };
    async function work() {
      for (let id = queue.shift(); id && !signal.aborted; id = queue.shift()) {
        try {
          const location = await locate(id, clientId, signal);
          if (signal.aborted) return;
          cache.current.set(id, location);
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
  }, [clientId, enabled, idList, key]);

  return {
    lookup: enabled && lookup?.key === key ? lookup : undefined,
    retry: () => setAttempt((current) => current + 1),
  };
}
