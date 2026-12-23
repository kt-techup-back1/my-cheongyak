import { expect, it } from 'vitest';
import { fromLegacyAddress, isMailLink } from './legacy-address';

it.each([
  ['/', '#explore', '/explore'],
  ['/', '#notice/1024', '/notice/1024'],
  ['/', '#analysis/1024/2050/3101', '/analysis/1024/2050/3101'],
  ['/', '#profile/restore', '/profile/restore'],
  ['/', '#home', '/'],
  ['/prototype-layout', '', '/'],
  ['/prototype-layout', '#calendar', '/calendar'],
  ['/first-integration', '', '/explore'],
  ['/first-integration', '#notice/1024', '/notice/1024'],
])('%s%s → %s', (pathname, hash, expected) => {
  expect(fromLegacyAddress({ pathname, hash })).toBe(expected);
});

it.each(['reset-password', 'verify-email'])(
  '메일 링크 #%s의 토큰을 경로로 옮기거나 지우지 않는다',
  (name) => {
    const address = { pathname: '/', hash: `#${name}/secret-token` };
    expect(isMailLink(address)).toBe(true);
    expect(fromLegacyAddress(address)).toBeNull();
  },
);

it('모르는 해시는 값을 버린다', () => {
  expect(isMailLink({ pathname: '/', hash: '#unknown/value' })).toBe(false);
  expect(fromLegacyAddress({ pathname: '/', hash: '#unknown/value' })).toBe('/not-found');
});

it('새 주소와 홈은 그대로 둔다', () => {
  expect(fromLegacyAddress({ pathname: '/', hash: '' })).toBeNull();
  expect(fromLegacyAddress({ pathname: '/notice/1024', hash: '#main' })).toBeNull();
  expect(fromLegacyAddress({ pathname: '/constructor', hash: '#x' })).toBeNull();
});

it.each(['#//evil.example', '#/%2Fevil.example', '#%2F%2Fevil.example', '#/\\evil.example', '#%'])(
  '%s로 다른 사이트에 보내지 않는다',
  (hash) => {
    const moved = fromLegacyAddress({ pathname: '/', hash });
    expect(new URL(moved ?? '/', 'http://localhost').origin).toBe('http://localhost');
  },
);
