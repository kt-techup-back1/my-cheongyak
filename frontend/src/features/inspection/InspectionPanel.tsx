import { useEffect, useRef } from 'react';
import { catalog } from './catalog';
import { highlight, select, setOpen, useInspectionState } from './store';

const TOGGLE_ID = 'inspection-toggle';
const liveCount = Object.values(catalog).filter(({ live }) => live).length;

/** 본문 옆에 고정된 패널을 여닫을 때는 보던 위치를 유지합니다. */
const isDocked = (panel: Element | null) =>
  panel !== null && ['sticky', 'fixed'].includes(getComputedStyle(panel).position);

export function InspectionToggle() {
  const { open } = useInspectionState();
  return (
    <button
      id={TOGGLE_ID}
      type="button"
      aria-expanded={open}
      aria-controls="inspection-panel"
      onClick={() => setOpen(!open)}
    >
      {open ? '서비스 모드' : 'API 검증'}
    </button>
  );
}

function OperationDetails() {
  const { selected, traces, results, retries } = useInspectionState();
  if (!selected) return <p>이 화면에 연결된 검증 항목이 없습니다.</p>;
  const item = catalog[selected];
  const trace = traces[selected];
  const result = results[selected];
  const retry = item.method === 'GET' ? retries[selected] : undefined;
  const state = trace
    ? [
        trace.state,
        trace.status && `HTTP ${trace.status}`,
        trace.ms !== undefined && `${Math.round(trace.ms)} ms`,
      ]
        .filter(Boolean)
        .join(' · ')
    : item.live
      ? '요청 기록 없음'
      : '백엔드 API 미연동';
  return (
    <section key={selected}>
      <h3>{item.title}</h3>
      {item.action && <p>화면 동작 · {item.action}</p>}
      <code className="inspection-request">
        {item.method} {trace?.path ?? item.path}
      </code>
      <p className="inspection-state" role="status">
        {state}
      </p>
      {result && <p className="inspection-result">{result}</p>}
      {item.outputs ? (
        <>
          <h4>응답이 반영되는 화면</h4>
          {item.outputs.map(([field, label, elementId]) => {
            const shown =
              trace?.state === '성공' && result && document.getElementById(elementId) !== null;
            return (
              <div key={field} className="inspection-output">
                <code>{field}</code>
                {shown ? (
                  <button type="button" onClick={() => highlight(elementId)}>
                    → {label}
                  </button>
                ) : (
                  <span>→ {label}</span>
                )}
              </div>
            );
          })}
        </>
      ) : (
        <p>{item.fields}</p>
      )}
      {item.private ? (
        <p>개인정보 보호를 위해 요청 본문과 응답 JSON을 숨깁니다.</p>
      ) : (
        trace?.data !== undefined && (
          <details>
            <summary>응답 JSON</summary>
            <pre>{JSON.stringify(trace.data, null, 2)}</pre>
          </details>
        )
      )}
      {retry && (
        <button type="button" disabled={trace?.state === '요청 중'} onClick={retry}>
          조회 실행
        </button>
      )}
    </section>
  );
}

export function InspectionPanel() {
  const { open, current, selected } = useInspectionState();
  const panel = useRef<HTMLElement>(null);
  const title = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (open) title.current?.focus({ preventScroll: isDocked(panel.current) });
  }, [open]);

  function close() {
    const preventScroll = isDocked(panel.current);
    setOpen(false);
    document.getElementById(TOGGLE_ID)?.focus({ preventScroll });
  }
  return (
    <aside
      ref={panel}
      className="inspection"
      id="inspection-panel"
      hidden={!open}
      aria-label="API 검증 패널"
    >
      <header className="inspection-heading">
        <h2 ref={title} tabIndex={-1}>
          이 화면의 API 검증
        </h2>
        <button type="button" onClick={close}>
          검증 닫기
        </button>
      </header>
      {open && (
        <div>
          <p className="inspection-progress">
            전체 화면 매핑 {liveCount}/{Object.keys(catalog).length} 연동
          </p>
          {selected && (
            <div className="inspection-picker" role="group" aria-label="화면 동작 선택">
              {current.map((key) => (
                <button
                  key={key}
                  type="button"
                  aria-pressed={key === selected}
                  onClick={() => select(key)}
                >
                  {catalog[key].title}
                </button>
              ))}
            </div>
          )}
          <OperationDetails />
        </div>
      )}
    </aside>
  );
}
