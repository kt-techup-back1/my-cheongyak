import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { loadNaverMaps as load } from './naver-map';

const sdkScript = () => document.head.querySelector<HTMLScriptElement>('script[src*="maps.js"]');
let loadNaverMaps: typeof load;

beforeEach(async () => {
  vi.resetModules();
  ({ loadNaverMaps } = await import('./naver-map'));
});
afterEach(() => {
  sdkScript()?.remove();
  delete window.naver;
});

it('불러오지 못한 뒤 다시 열면 새로 불러온다', async () => {
  const first = loadNaverMaps('client');
  sdkScript()!.onerror!(new Event('error'));
  await expect(first).rejects.toThrow('네이버지도를 불러오지 못했습니다.');

  const second = loadNaverMaps('client');
  const maps = { Map: class {}, jsContentLoaded: true };
  window.naver = { maps: maps as never };
  sdkScript()!.onload!(new Event('load'));
  await expect(second).resolves.toBe(maps);
});

it('인증이 거절된 키로는 다시 요청하지 않는다', async () => {
  const first = loadNaverMaps('client');
  window.navermap_authFailure!();
  await expect(first).rejects.toThrow('인증');
  await expect(loadNaverMaps('client')).rejects.toThrow('인증');
  expect(sdkScript()).toBeNull();
});
