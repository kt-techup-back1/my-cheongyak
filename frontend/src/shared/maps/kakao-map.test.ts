import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { loadKakaoMaps as load } from './kakao-map';

const sdkScript = () => document.head.querySelector<HTMLScriptElement>('script[src*="sdk.js"]');
let loadKakaoMaps: typeof load;

beforeEach(async () => {
  vi.resetModules();
  ({ loadKakaoMaps } = await import('./kakao-map'));
});
afterEach(() => {
  sdkScript()?.remove();
  delete window.kakao;
});

it('autoload=false, libraries=services로 불러오고 실패 뒤 다시 열면 새로 요청한다', async () => {
  const first = loadKakaoMaps('js-key');
  const firstScript = sdkScript();
  expect(firstScript?.src).toContain('appkey=js-key');
  expect(firstScript?.src).toContain('libraries=services');
  expect(firstScript?.src).toContain('autoload=false');
  firstScript!.onerror!(new Event('error'));
  await expect(first).rejects.toThrow('카카오맵을 불러오지 못했습니다.');

  const second = loadKakaoMaps('js-key');
  const maps = {
    Map: class {},
    load: (callback: () => void) => callback(),
  };
  window.kakao = { maps: maps as never };
  sdkScript()!.onload!(new Event('load'));
  await expect(second).resolves.toBe(maps);
});

it('maps.load가 없거나 초기화에 실패하면 오류를 돌려주고 다음 호출에서 재시도할 수 있다', async () => {
  const first = loadKakaoMaps('js-key');
  window.kakao = {};
  sdkScript()!.onload!(new Event('load'));
  await expect(first).rejects.toThrow('카카오맵 초기화에 실패했습니다.');
  expect(sdkScript()).toBeNull();
});
