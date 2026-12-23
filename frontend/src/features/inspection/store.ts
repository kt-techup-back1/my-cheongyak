import { useSyncExternalStore } from 'react';
import { observeRequests, type RequestTrace } from '../../shared/api/client';
import {
  connectInspection,
  type InspectionKey,
  type InspectionRetries,
} from '../../shared/inspection/port';

interface InspectionState {
  open: boolean;
  current: readonly InspectionKey[];
  selected: InspectionKey | undefined;
  retries: InspectionRetries;
  traces: Partial<Record<InspectionKey, RequestTrace>>;
  results: Partial<Record<InspectionKey, string>>;
}

let state: InspectionState = {
  open: false,
  current: [],
  selected: undefined,
  retries: {},
  traces: {},
  results: {},
};
/** 화면의 주 조회에 딸려 자동으로 나갑니다. 보던 항목을 바꾸지 않고 기록만 남깁니다. */
const followUps: ReadonlySet<InspectionKey> = new Set(['interests', 'preferences', 'facilities']);
/** 화면이 항목을 등록하기 전에 먼저 나간 요청입니다. 화면을 떠나면 지웁니다. */
let requested: InspectionKey | undefined;
let highlighted: Element | null = null;
const listeners = new Set<() => void>();

function update(change: Partial<InspectionState>) {
  state = { ...state, ...change };
  for (const listener of listeners) listener();
}

function clearHighlight() {
  highlighted?.classList.remove('inspection-highlight');
  highlighted = null;
}

/** 응답이 반영된 화면 요소로 이동해 표시합니다. */
export function highlight(elementId: string) {
  clearHighlight();
  highlighted = document.getElementById(elementId);
  highlighted?.classList.add('inspection-highlight');
  highlighted?.scrollIntoView({ block: 'center', inline: 'nearest' });
}

export function select(key: InspectionKey) {
  if (!state.current.includes(key)) return;
  if (state.selected !== key) clearHighlight();
  update({ selected: key });
}

export function setOpen(open: boolean) {
  if (!open) clearHighlight();
  document.documentElement.toggleAttribute('data-inspecting', open);
  update({ open });
}

export function startInspection() {
  observeRequests((key, trace) => {
    const results = { ...state.results };
    if (trace.state === '요청 중') delete results[key];
    update({ traces: { ...state.traces, [key]: trace }, results });
    if (trace.state === '요청 중' && !followUps.has(key)) {
      requested = key;
      select(key);
    }
  });
  connectInspection({
    select,
    result(key, text, { local = false } = {}) {
      const traces = { ...state.traces };
      if (local) delete traces[key];
      update({ traces, results: { ...state.results, [key]: text } });
    },
    context(keys, retries = {}) {
      if (!keys.length) {
        clearHighlight();
        requested = undefined;
      }
      const selected =
        [state.selected, requested].find((key) => key && keys.includes(key)) ?? keys[0];
      update({ current: keys, retries, selected });
    },
    isOpen: () => state.open,
  });
}

export const useInspectionState = () =>
  useSyncExternalStore(
    (listener) => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    () => state,
  );
