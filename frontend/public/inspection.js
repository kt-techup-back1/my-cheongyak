import { operations } from './api.js';

export function mount() {
  const traces = new Map();
  const toggle = document.createElement('button');
  toggle.type = 'button';
  toggle.textContent = 'API 검증';
  toggle.setAttribute('aria-expanded', 'false');
  toggle.setAttribute('aria-controls', 'inspection-panel');
  document.querySelector('#inspection-controls, .header-inner').append(toggle);

  const panel = document.createElement('aside');
  panel.id = 'inspection-panel';
  panel.hidden = true;
  panel.setAttribute('aria-label', 'API 검증 패널');
  panel.className = 'inspection';
  document.body.append(panel);

  let current = [];
  let retries = {};
  function paragraph(parent, text) {
    const node = document.createElement('p');
    node.textContent = text;
    parent.append(node);
  }

  function render() {
    if (panel.hidden) return;
    const focused = document.activeElement?.dataset.operation;
    panel.replaceChildren();
    const title = document.createElement('h2');
    title.textContent = 'API 검증';
    panel.append(title);
    const all = Object.values(operations);
    paragraph(panel, `화면 매핑 ${all.filter((item) => item.live).length}/${all.length} 연동`);
    for (const key of new Set([...current, ...Object.keys(operations)])) {
      const op = operations[key];
      const trace = traces.get(key);
      const section = document.createElement('section');
      const label = document.createElement('h3');
      label.textContent = op.title;
      section.append(label);
      const code = document.createElement('code');
      code.textContent = `${op.method} ${trace?.path ?? op.path}`;
      section.append(code);
      paragraph(section, op.fields);
      paragraph(section, op.live ? 'API 연동' : '미연동 · 일부 화면은 예시 데이터 사용');
      if (trace) {
        paragraph(section, [trace.state, trace.status ? `HTTP ${trace.status}` : '', trace.ms === undefined ? '' : `${Math.round(trace.ms)} ms`].filter(Boolean).join(' · '));
        if (trace.data !== undefined) {
          const details = document.createElement('details');
          const summary = document.createElement('summary');
          summary.textContent = '응답 JSON';
          const pre = document.createElement('pre');
          pre.textContent = JSON.stringify(trace.data, null, 2);
          details.append(summary, pre);
          section.append(details);
        }
      }
      if (key === 'save') paragraph(section, '요청 본문과 응답은 개인정보 보호를 위해 숨깁니다.');
      if (retries[key]) {
        const retry = document.createElement('button');
        retry.type = 'button';
        retry.dataset.operation = key;
        retry.textContent = '조회 실행';
        retry.onclick = retries[key];
        section.append(retry);
      }
      panel.append(section);
    }
    if (focused) panel.querySelector(`[data-operation="${focused}"]`)?.focus({ preventScroll: true });
  }

  toggle.onclick = () => {
    panel.hidden = !panel.hidden;
    toggle.setAttribute('aria-expanded', String(!panel.hidden));
    toggle.textContent = panel.hidden ? 'API 검증' : '서비스 모드';
    render();
  };

  return {
    observe(key, trace) { traces.set(key, trace); render(); },
    context(keys, handlers = {}) { current = keys; retries = handlers; render(); },
    isOpen() { return !panel.hidden; }
  };
}
