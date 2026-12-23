import { useSyncExternalStore } from 'react';
import { readPreference, writePreference } from './preferences';

const formats = {
  pyeong: { label: '평', number: new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 2 }) },
  m2: { label: '㎡', number: new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 4 }) },
};
const PYEONG_PER_M2 = 0.3025;

export type AreaUnit = keyof typeof formats;
export const areaUnits = Object.keys(formats) as AreaUnit[];
export const areaUnitLabel = (unit: AreaUnit) => formats[unit].label;
export const fromSquareMeters = (m2: number, unit: AreaUnit) =>
  unit === 'pyeong' ? m2 * PYEONG_PER_M2 : m2;
export const toSquareMeters = (value: number, unit: AreaUnit) =>
  unit === 'pyeong' ? value / PYEONG_PER_M2 : value;
export const areaText = (m2: number, unit: AreaUnit) =>
  `${formats[unit].number.format(fromSquareMeters(m2, unit))}${formats[unit].label}`;

let current: AreaUnit = readPreference('mycheongyak-area-unit') === 'm2' ? 'm2' : 'pyeong';
const listeners = new Set<() => void>();

export function setAreaUnit(unit: AreaUnit) {
  if (unit === current) return;
  current = unit;
  writePreference('mycheongyak-area-unit', unit);
  for (const listener of listeners) listener();
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

export const useAreaUnit = () => useSyncExternalStore(subscribe, () => current);
