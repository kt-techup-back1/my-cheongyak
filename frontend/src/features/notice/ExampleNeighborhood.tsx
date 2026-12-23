import { useRef, useState, type MouseEvent, type RefCallback } from 'react';
import markUrl from '../../shared/assets/mark.svg';
import { scrollBehavior, useRevealAnimation } from '../../shared/lib/motion';
import { facilityNames, type ExampleNotice } from '../../shared/samples/examples';
import { FacilityIcon } from './FacilityIcon';
import { QualificationCard } from './QualificationCard';

interface Facility {
  name: string;
  number: number;
  known: boolean;
  label: string;
}

interface PinProps {
  facility: Facility;
  visible: boolean;
  highlighted: boolean;
  register: RefCallback<HTMLSpanElement>;
}

function FacilityPin({ facility, visible, highlighted, register }: PinProps) {
  const { name, number, label } = facility;
  const element = useRef<HTMLSpanElement>(null);
  useRevealAnimation(element, visible);
  return (
    <span
      ref={(node) => {
        element.current = node;
        register(node);
      }}
      className={[
        `neighborhood-pin facility-${number}`,
        !visible && 'facility-hidden',
        highlighted && 'facility-highlight',
      ]
        .filter(Boolean)
        .join(' ')}
      data-facility-pin={number}
      aria-hidden="true"
    >
      <FacilityIcon name={name} />
      <small>
        {name}
        <br />
        {label}
      </small>
    </span>
  );
}

export function ExampleNeighborhood({ notice }: { notice: ExampleNotice }) {
  const facilities: Facility[] = facilityNames.map((name, index) => {
    const minutes = notice.walk[index];
    const known = minutes != null;
    return { name, number: index + 1, known, label: known ? `도보 ${minutes}분` : '시간 미확인' };
  });
  const shown = facilities.filter(({ known }) => known);
  const [visible, setVisible] = useState(() => new Set(shown.map(({ number }) => number)));
  const [highlighted, setHighlighted] = useState<Facility | null>(null);
  const pins = useRef(new Map<number, HTMLElement>());

  function toggle({ number }: Facility) {
    const next = new Set(visible);
    if (next.delete(number)) {
      if (highlighted?.number === number) setHighlighted(null);
    } else next.add(number);
    setVisible(next);
  }

  function locate(facility: Facility, event: MouseEvent) {
    setVisible(new Set(visible).add(facility.number));
    setHighlighted(facility);
    // 키보드로 누르면 초점이 있는 버튼에서 화면이 멀어지지 않게 스크롤하지 않습니다.
    if (event.detail > 0) {
      const pin = pins.current.get(facility.number);
      requestAnimationFrame(() =>
        pin?.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: scrollBehavior() }),
      );
    }
  }

  return (
    <section className="neighborhood-panel" aria-labelledby="neighborhood-title">
      <header className="neighborhood-header">
        <div>
          <h2 id="neighborhood-title">주변 생활환경</h2>
          <p>아이콘으로 위치를 강조하고, 시설 이름으로 핀을 켜거나 끌 수 있습니다.</p>
        </div>{' '}
        <span className="neighborhood-reference">도보 10분 기준 · 예시</span>
      </header>
      <div className="neighborhood-actions">
        <button
          type="button"
          onClick={() => setVisible(new Set(shown.map(({ number }) => number)))}
        >
          전체 표시
        </button>{' '}
        <button
          type="button"
          onClick={() => {
            setVisible(new Set());
            setHighlighted(null);
          }}
        >
          전체 해제
        </button>
      </div>
      <div className="neighborhood-grid">
        <figure className="neighborhood-map">
          <div
            className="neighborhood-map-image"
            role="img"
            aria-label="생활환경 예시 지도. 이 지도는 실제 단지와 시설의 위치를 나타내지 않습니다."
          >
            <span className="neighborhood-radius" aria-hidden="true" />
            <span className="neighborhood-home" aria-hidden="true">
              <img src={markUrl} width="29" height="29" alt="" />
            </span>
            {shown.map((facility) => (
              <FacilityPin
                key={facility.number}
                facility={facility}
                visible={visible.has(facility.number)}
                highlighted={highlighted?.number === facility.number}
                register={(node) => {
                  if (node) pins.current.set(facility.number, node);
                  else pins.current.delete(facility.number);
                }}
              />
            ))}
          </div>
          <figcaption>
            창동 참고 지도 ·{' '}
            <a
              href="https://www.openstreetmap.org/copyright"
              target="_blank"
              rel="noopener noreferrer"
            >
              © OpenStreetMap 기여자 · ODbL
            </a>
          </figcaption>
        </figure>
        <div className="neighborhood-sidebar">
          <ul className="facility-list" aria-label="표시할 주변 시설">
            {facilities.map((facility) => {
              const { name, number, known, label } = facility;
              return (
                <li key={number} className={`facility-item facility-${number}`}>
                  <button
                    type="button"
                    className="facility-icon"
                    aria-label={`${name} 위치 강조`}
                    aria-pressed={highlighted?.number === number}
                    disabled={!known}
                    onClick={(event) => locate(facility, event)}
                  >
                    <FacilityIcon name={name} />
                  </button>{' '}
                  <button
                    type="button"
                    className="facility-button"
                    data-facility={number}
                    aria-pressed={visible.has(number)}
                    disabled={!known}
                    onClick={() => toggle(facility)}
                  >
                    <strong>{name}</strong>
                    <small>{label}</small>
                  </button>
                </li>
              );
            })}
          </ul>
          <p className="neighborhood-selection" role="status">
            {highlighted && `${highlighted.name} 위치를 지도에서 강조했습니다.`}
          </p>
          <QualificationCard />
        </div>
      </div>
      <p className="neighborhood-note">
        시설 위치와 도보 시간은 예시입니다. 원은 생활권을 설명하기 위한 표시입니다.
      </p>
    </section>
  );
}
