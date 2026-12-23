import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach, vi } from 'vitest';

// jsdom에 없는 화면 기능입니다.
if (typeof window !== 'undefined') {
  window.scrollTo = vi.fn();
  Object.assign(window, { matchMedia: () => ({ matches: true }) });
}
afterEach(cleanup);
