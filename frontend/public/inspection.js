import { operations } from './api.js';

function append(parent, tag, text, className) {
  const node = document.createElement(tag);
  if (text) node.textContent = text;
  if (className) node.className = className;
  parent.append(node);
  return node;
}

export function mount() {
  const traces = new Map();
  const results = new Map();
  const toggle = append(document.querySelector('#inspection-controls, .header-inner'), 'button', 'API 검증');
  toggle.type = 'button';
  toggle.setAttribute('aria-expanded', 'false');
  toggle.setAttribute('aria-controls', 'inspection-panel');

  const panel = append(document.querySelector('.service-workspace'), 'aside', '', 'inspection');
  panel.id = 'inspection-panel';
  panel.hidden = true;
  panel.setAttribute('aria-label', 'API 검증 패널');
  const heading = append(panel, 'header', '', 'inspection-heading');
  const title = append(heading, 'h2', '이 화면의 API 검증');
  title.tabIndex = -1;
  button(heading, '검증 닫기', 'close', () => {
    const floating = ['sticky', 'fixed'].includes(getComputedStyle(panel).position);
    setOpen(false);
    toggle.focus({ preventScroll: floating });
  });
  const content = append(panel, 'div');

  let current = [];
  let retries = {};
  let selected;
  let highlighted;

  function clearHighlight() {
    highlighted?.classList.remove('inspection-highlight');
    highlighted = undefined;
  }

  function select(key) {
    if (!current.includes(key)) return;
    if (selected !== key) clearHighlight();
    selected = key;
    render();
  }

  function button(parent, label, control, action) {
    const node = append(parent, 'button', label);
    node.type = 'button';
    node.dataset.inspectionControl = control;
    node.onclick = action;
    return node;
  }

  function render() {
    if (panel.hidden) return;
    const focused = content.contains(document.activeElement) ? document.activeElement.dataset.inspectionControl : undefined;
    const jsonOpen = content.querySelector('section')?.dataset.inspectionOperation === selected
      && content.querySelector('details')?.open;
    content.replaceChildren();
    const all = Object.entries(operations);
    const connected = all.filter(([key, op]) => op.live || (op.probe && traces.get(key)?.state === '성공')).length;
    append(content, 'p', `전체 화면 매핑 ${connected}/${all.length} 연동`, 'inspection-progress');
    if (!selected) {
      append(content, 'p', '이 화면에 연결된 검증 항목이 없습니다.');
      return;
    }

    const picker = append(content, 'div', '', 'inspection-picker');
    picker.setAttribute('role', 'group');
    picker.setAttribute('aria-label', '화면 동작 선택');
    for (const key of current) {
      const option = button(picker, operations[key].title, `select-${key}`, () => select(key));
      option.setAttribute('aria-pressed', String(key === selected));
    }

    const op = operations[selected];
    const trace = traces.get(selected);
    const section = append(content, 'section');
    section.dataset.inspectionOperation = selected;
    append(section, 'h3', op.title);
    if (op.action) append(section, 'p', `화면 동작 · ${op.action}`);
    append(section, 'code', `${op.method} ${trace?.path ?? op.path}`, 'inspection-request');
    const state = trace
      ? [trace.state, trace.status ? `HTTP ${trace.status}` : '', trace.ms === undefined ? '' : `${Math.round(trace.ms)} ms`].filter(Boolean).join(' · ')
      : op.live ? '요청 기록 없음' : '백엔드 API 미연동';
    append(section, 'p', state, 'inspection-state').setAttribute('role', 'status');

    if (results.has(selected)) append(section, 'p', results.get(selected), 'inspection-result');
    if (op.outputs) {
      append(section, 'h4', '응답이 반영되는 화면');
      for (const [field, label, id] of op.outputs) {
        const target = document.getElementById(id);
        const row = append(section, 'div', '', 'inspection-output');
        append(row, 'code', field);
        const description = `→ ${label}`;
        if (target && trace?.state === '성공' && results.has(selected)) {
          button(row, description, `output-${id}`, () => {
            clearHighlight();
            highlighted = target;
            target.classList.add('inspection-highlight');
            target.scrollIntoView({ block: 'center', inline: 'nearest' });
          });
        } else {
          append(row, 'span', description);
        }
      }
    } else {
      append(section, 'p', op.fields);
    }

    if (op.private) {
      append(section, 'p', '개인정보 보호를 위해 요청 본문과 응답 JSON을 숨깁니다.');
    } else if (trace?.data !== undefined) {
      const details = append(section, 'details');
      details.open = Boolean(jsonOpen);
      append(details, 'summary', '응답 JSON');
      append(details, 'pre', JSON.stringify(trace.data, null, 2));
    }
    if (retries[selected] && op.method === 'GET') {
      const retry = button(section, '조회 실행', 'retry', retries[selected]);
      retry.disabled = trace?.state === '요청 중';
    }
    if (focused) content.querySelector(`[data-inspection-control="${focused}"]`)?.focus({ preventScroll: true });
  }

  function setOpen(open) {
    panel.hidden = !open;
    document.documentElement.toggleAttribute('data-inspecting', open);
    toggle.setAttribute('aria-expanded', String(open));
    toggle.textContent = open ? '서비스 모드' : 'API 검증';
    if (!open) clearHighlight();
    render();
    if (open) title.focus({ preventScroll: ['sticky', 'fixed'].includes(getComputedStyle(panel).position) });
  }

  toggle.onclick = () => setOpen(panel.hidden);

  return {
    select,
    observe(key, trace) {
      traces.set(key, trace);
      if (trace.state === '요청 중') {
        results.delete(key);
        select(key);
      } else if (key === selected) render();
    },
    result(key, text, { local = false } = {}) {
      results.set(key, text);
      if (local) traces.delete(key);
      if (key === selected) render();
    },
    context(keys, handlers = {}) {
      if (keys.length === 0) clearHighlight();
      current = keys;
      retries = handlers;
      selected = current.includes(selected) ? selected : current[0];
      render();
    },
    isOpen() { return !panel.hidden; }
  };
}
