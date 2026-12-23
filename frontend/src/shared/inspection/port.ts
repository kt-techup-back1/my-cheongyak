import { useEffect, useRef } from 'react';
import type { EndpointKey } from '../api/endpoints';

/** 화면이 API 검증 패널에 알리는 항목입니다. 뒤쪽 항목은 아직 연결하지 않은 API입니다. */
export type InspectionKey =
  | EndpointKey
  | 'map'
  | 'calendar'
  | 'finance'
  | 'dashboard'
  | 'interests'
  | 'notifications'
  | 'account';

export type InspectionRetries = Partial<Record<InspectionKey, () => void>>;

export interface InspectionPort {
  select: (key: InspectionKey) => void;
  result: (key: InspectionKey, text: string, options?: { local?: boolean }) => void;
  context: (keys: readonly InspectionKey[], retries?: InspectionRetries) => void;
  isOpen: () => boolean;
}

let port: InspectionPort | undefined;

/** 패널은 검증 환경에서만 불러옵니다. 연결되지 않으면 아래 호출은 아무 일도 하지 않습니다. */
export function connectInspection(next: InspectionPort | undefined) {
  port = next;
}

export const inspection: InspectionPort = {
  select: (key) => port?.select(key),
  result: (key, text, options) => port?.result(key, text, options),
  context: (keys, retries) => port?.context(keys, retries),
  isOpen: () => port?.isOpen() ?? false,
};

/** 화면이 떠 있는 동안 검증할 API와 다시 조회하는 방법을 등록합니다. 요청보다 먼저 호출하세요. */
export function useInspectionContext(
  keys: readonly InspectionKey[],
  retries: InspectionRetries = {},
) {
  const latest = useRef(retries);
  useEffect(() => {
    latest.current = retries;
  });
  const signature = keys.join();
  const retryable = Object.keys(retries).join();
  useEffect(() => {
    const split = (value: string) => (value ? (value.split(',') as InspectionKey[]) : []);
    inspection.context(
      split(signature),
      Object.fromEntries(split(retryable).map((key) => [key, () => latest.current[key]?.()])),
    );
    return () => inspection.context([]);
  }, [signature, retryable]);
}
