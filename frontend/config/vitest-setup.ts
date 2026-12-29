import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach, beforeEach, vi } from 'vitest';

// jsdom에 없는 화면 기능입니다.
if (typeof window !== 'undefined') {
  window.scrollTo = vi.fn();
  HTMLDialogElement.prototype.showModal = function showModal() {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function close() {
    this.open = false;
    this.dispatchEvent(new Event('close'));
  };
  Object.assign(window, { matchMedia: () => ({ matches: true }) });
  // 화면 테스트는 가입·로그인을 연 환경을 기본으로 합니다. 닫힌 환경은 테스트에서 값을 바꿉니다.
  const openSignIn = () => {
    document.documentElement.dataset.signIn = 'on';
  };
  openSignIn(); // 모듈을 불러올 때 읽는 값(session.ts)에도 적용합니다.
  beforeEach(openSignIn);
}
afterEach(cleanup);
