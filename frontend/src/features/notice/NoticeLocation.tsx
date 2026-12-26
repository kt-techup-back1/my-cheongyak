import { useEffect, useMemo, useRef, useState } from 'react';
import { kakaoMapsJsKey } from '../../shared/config/runtime';
import { kakaoMapSearchUrl } from '../../shared/lib/links';
import { mountKakaoMap, type Coordinates } from '../../shared/maps/kakao-map';
import {
  resolveNoticeLocationWithPlaces,
  type NoticeComplexLocationInput,
  type NoticeRegionCode,
} from '../../shared/maps/notice-location';
import { ExternalLink } from '../../shared/ui/Links';

type MapState =
  | { step: 'searching' }
  | { step: 'found'; location: Coordinates; ready: boolean }
  | { step: 'failed'; message: string };

const messageOf = (error: unknown) =>
  (error instanceof Error && error.message) || '카카오맵을 불러오지 못했습니다.';

interface Props {
  address: string;
  region?: NoticeRegionCode;
  title?: string;
  complexes?: readonly NoticeComplexLocationInput[];
}

/** 주소를 찾은 뒤에만 지도를 보여줍니다. 공고 주소가 비어 있으면 단지 주소로 찾고, 실패하면 이유와 카카오맵 검색 링크를 남깁니다. */
export function NoticeLocation({ address, region, title, complexes }: Props) {
  const appKey = kakaoMapsJsKey();
  const trimmedAddress = address.trim();
  const uniqueComplexAddresses = useMemo(
    () => [
      ...new Set(
        (complexes ?? [])
          .map((complex) => complex.address?.trim())
          .filter((value): value is string => Boolean(value)),
      ),
    ],
    [complexes],
  );
  const singleComplexAddress =
    uniqueComplexAddresses.length === 1 ? uniqueComplexAddresses[0]! : '';
  const hasMultipleComplexAddresses = !trimmedAddress && uniqueComplexAddresses.length > 1;
  const displayAddress = trimmedAddress || singleComplexAddress;
  const hasLocationTarget = Boolean(trimmedAddress || uniqueComplexAddresses.length > 0);
  const enabled = Boolean(hasLocationTarget && appKey);
  const viewport = useRef<HTMLDivElement>(null);
  const [map, setMap] = useState<MapState>({ step: 'searching' });

  useEffect(() => {
    if (!enabled) return;
    const controller = new AbortController();
    const { signal } = controller;
    resolveNoticeLocationWithPlaces(
      { noticeAddress: trimmedAddress || null, region, title, complexes },
      appKey,
      signal,
    ).then(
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
  }, [appKey, complexes, enabled, region, title, trimmedAddress]);

  const location = map.step === 'found' ? map.location : undefined;
  useEffect(() => {
    if (!location || !viewport.current) return;
    const controller = new AbortController();
    const { signal } = controller;
    const onFailure = (error: unknown) => {
      if (!signal.aborted) setMap({ step: 'failed', message: messageOf(error) });
    };
    mountKakaoMap(viewport.current, {
      appKey,
      signal,
      location,
      onLateFailure: onFailure,
    }).then(() => !signal.aborted && setMap({ step: 'found', location, ready: true }), onFailure);
    return () => controller.abort();
  }, [appKey, location]);

  const status = !hasLocationTarget
    ? '공고에 확인된 주소가 없습니다.'
    : !appKey
      ? '카카오맵 연결이 준비 중입니다.'
      : map.step === 'failed'
        ? map.message
        : map.step === 'found' && map.ready
          ? trimmedAddress
            ? '카카오맵 · 공고 주소 기준 위치'
            : '카카오맵 · 단지 주소 기준 위치'
          : '카카오맵에서 공고 위치를 찾고 있습니다.';
  return (
    <figure className="neighborhood-map notice-location">
      <div
        ref={viewport}
        className="kakao-map"
        role="region"
        aria-label="카카오맵 공고 위치"
        hidden={map.step !== 'found'}
      />
      <figcaption>
        <p role="status">{status}</p>
        <p>
          <strong>{trimmedAddress ? '공고 주소' : '단지 주소'}</strong>{' '}
          {displayAddress ||
            (hasMultipleComplexAddresses ? '여러 단지 주소(하단 단지 목록 확인)' : '미확인')}
        </p>
        {displayAddress && (
          <ExternalLink url={kakaoMapSearchUrl(displayAddress)}>
            카카오맵에서 주소 검색 ↗
          </ExternalLink>
        )}
      </figcaption>
    </figure>
  );
}
