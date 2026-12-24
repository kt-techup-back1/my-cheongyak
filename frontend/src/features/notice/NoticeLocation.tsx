import { useEffect, useRef, useState } from 'react';
import { naverMapClientId } from '../../shared/config/runtime';
import { naverSearchUrl } from '../../shared/lib/links';
import { mountNaverMap, type Coordinates } from '../../shared/maps/naver-map';
import { resolveNoticeLocation } from '../../shared/maps/notice-location';
import { ExternalLink } from '../../shared/ui/Links';

type MapState =
  | { step: 'searching' }
  | { step: 'found'; location: Coordinates; ready: boolean }
  | { step: 'failed'; message: string };

const messageOf = (error: unknown) =>
  (error instanceof Error && error.message) || '네이버지도를 불러오지 못했습니다.';

/** 주소를 찾은 뒤에만 지도를 보여줍니다. 실패하면 이유와 네이버지도 검색 링크를 남깁니다. */
export function NoticeLocation({ address }: { address: string }) {
  const clientId = naverMapClientId();
  const enabled = Boolean(address && clientId);
  const viewport = useRef<HTMLDivElement>(null);
  const [map, setMap] = useState<MapState>({ step: 'searching' });

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const { signal } = controller;
    resolveNoticeLocation(address, clientId, signal).then(
      (location) => {
        if (signal.aborted) return;
        setMap(
          location
            ? { step: 'found', location, ready: false }
            : { step: 'failed', message: '공고 주소와 일치하는 위치를 찾지 못했습니다.' },
        );
      },
      (error: unknown) => {
        if (!signal.aborted) setMap({ step: 'failed', message: messageOf(error) });
      },
    );
    return () => controller.abort();
  }, [address, clientId, enabled]);

  const location = map.step === 'found' ? map.location : undefined;
  useEffect(() => {
    if (!location || !viewport.current) return;
    const controller = new AbortController();
    const { signal } = controller;
    const onFailure = (error: unknown) => {
      if (!signal.aborted) setMap({ step: 'failed', message: messageOf(error) });
    };
    mountNaverMap(viewport.current, {
      clientId,
      signal,
      location,
      onLateFailure: onFailure,
    }).then(() => !signal.aborted && setMap({ step: 'found', location, ready: true }), onFailure);
    return () => controller.abort();
  }, [clientId, location]);

  const status = !address
    ? '공고에 확인된 주소가 없습니다.'
    : !clientId
      ? '네이버지도 연결이 준비 중입니다.'
      : map.step === 'failed'
        ? map.message
        : map.step === 'found' && map.ready
          ? '네이버지도 · 공고 주소 기준 위치'
          : '네이버지도에서 공고 위치를 찾고 있습니다.';
  return (
    <figure className="neighborhood-map notice-location">
      <div
        ref={viewport}
        className="naver-map"
        role="region"
        aria-label="네이버지도 공고 위치"
        hidden={map.step !== 'found'}
      />
      <figcaption>
        <p role="status">{status}</p>
        <p>
          <strong>공고 주소</strong> {address || '미확인'}
        </p>
        {address && (
          <ExternalLink url={naverSearchUrl(address)}>네이버지도에서 주소 검색 ↗</ExternalLink>
        )}
      </figcaption>
    </figure>
  );
}
