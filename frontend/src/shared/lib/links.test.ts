import { expect, it } from 'vitest';
import { safeExternalUrl } from './links';

it.each([
  'javascript:alert(1)',
  ' JavaScript:alert(1)',
  'java\nscript:alert(1)',
  'data:text/html,<script>alert(1)</script>',
  '//evil.example',
  '/notice/1024',
  '',
  null,
])('서버가 준 %j는 링크로 쓰지 않는다', (url) => {
  expect(safeExternalUrl(url)).toBeNull();
});

it('http·https 주소만 링크로 쓴다', () => {
  expect(safeExternalUrl('https://www.applyhome.co.kr/a?b=1')).toBe(
    'https://www.applyhome.co.kr/a?b=1',
  );
  expect(safeExternalUrl('http://example.com/')).toBe('http://example.com/');
});
