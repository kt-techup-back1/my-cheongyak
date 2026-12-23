import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import { naverMapClientId } from '../../shared/config/runtime';
import { naverSearchUrl } from '../../shared/lib/links';
import { mountNaverMap } from '../../shared/maps/naver-map';
import type { ExampleNotice } from '../../shared/samples/examples';

interface Props {
  items: ExampleNotice[];
  highlighted: string | undefined;
  /** 실제 공고처럼 표시할 좌표가 없을 때의 설명입니다. */
  label?: string;
}

function ReferenceMap({ items, highlighted, label = '가상 핀 · 실제 위치와 무관' }: Props) {
  return (
    <figure className="map-example">
      <figcaption>{label}</figcaption>
      <div className="map-grid">
        {items.map(({ id, name }) => (
          <Link
            key={id}
            to={`/example/${id}`}
            aria-label={`${id} ${name}`}
            title={name}
            data-notice={id}
            className={`map-pin pin-${id}${highlighted === String(id) ? ' notice-highlight' : ''}`}
          >
            {id}
          </Link>
        ))}
      </div>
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

export function NoticeMap(props: Props) {
  const clientId = naverMapClientId();
  const viewport = useRef<HTMLDivElement>(null);
  const [ready, setReady] = useState(false);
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
      () => !signal.aborted && setReady(true),
      onFailure,
    );
    return () => controller.abort();
  }, [clientId]);

  const live = Boolean(clientId) && !failure;
  const status = failure
    ? `${failure} 예시 위치도를 표시합니다.`
    : clientId
      ? ready
        ? '네이버지도 · 실제 공고 위치 연동 준비 중'
        : '네이버지도 불러오는 중'
      : props.label
        ? '참고 지도'
        : '예시 위치도';
  return (
    <div id="variant-map">
      <div className="map-provider">
        <p role="status">{status}</p>
        <a href={naverSearchUrl('서울특별시')} target="_blank" rel="noopener noreferrer">
          네이버지도에서 열기 ↗
        </a>
      </div>
      <div
        ref={viewport}
        className="naver-map"
        aria-label="네이버지도 서울·경기"
        role="region"
        hidden={!live}
      />
      <div className="map-fallback" hidden={live}>
        {!live && <ReferenceMap {...props} />}
      </div>
    </div>
  );
}
