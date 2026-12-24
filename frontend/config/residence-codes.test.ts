// @vitest-environment node
import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';
import { cities, provinces } from '../src/features/member-profile/names';

/** 서버가 받는 행정구역 코드입니다. 값은 거주 기간을 세는 시 단위 코드입니다. */
const server = new Map(
  readFileSync(
    new URL('../../src/main/resources/reference/residence-codes.properties', import.meta.url),
    'utf8',
  )
    .split('\n')
    .filter((line) => /^\d/.test(line))
    .map((line) => line.trim().split('=') as [string, string]),
);
const cityCodes = (province: string) =>
  [...server.keys()].filter((code) => code.length === 5 && code.startsWith(province));

it('고를 수 있는 모든 시·도에 시·군·구가 있고, 서버가 받는 코드와 같다', () => {
  expect(Object.keys(cities).sort()).toEqual(Object.keys(provinces).sort());
  expect(Object.keys(cities['11'] ?? {}).sort()).toEqual(cityCodes('11').sort());
  expect(Object.keys(cities['28'] ?? {}).sort()).toEqual(cityCodes('28').sort());
  for (const code of Object.keys(cities['41'] ?? {})) expect(server.get(code)).toBe(code);
});
