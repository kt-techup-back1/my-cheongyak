import { screen, within } from '@testing-library/react';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';

const contact = vi.hoisted(() => ({ PRIVACY_EMAIL: '', PRIVACY_EFFECTIVE_DATE: '' }));
vi.mock('../shared/config/privacy', () => contact);

const server = setupServer(...handlers);
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(() => {
  contact.PRIVACY_EMAIL = '';
  contact.PRIVACY_EFFECTIVE_DATE = '';
});
afterEach(() => {
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const LINK = { name: '개인정보 처리방침(새 창)' };

it('로그인하지 않아도 가족 정보의 근거, 보관 기간, 권리와 문의 창구를 볼 수 있다', async () => {
  openScreen('/privacy');
  await screen.findByRole('heading', { level: 1, name: '개인정보 처리방침' });
  const section = (name: string) => within(screen.getByRole('region', { name }));
  expect(screen.getByText(/가입·로그인을 열지 않은 동안에는/)).toBeVisible();
  expect(section('3. 가족 정보').getByText(/제15조 제1항 제6호/)).toBeVisible();
  expect(section('4. 따로 동의받는 민감정보').getByText(/동의한 경우에만 받아/)).toBeVisible();
  expect(section('5. 보관 기간').getByText(/처음 저장한 때부터 7일/)).toBeVisible();
  // 비회원도 가족 정보와 태아 수를 답할 수 있어 회원만 묻는다고 적지 않습니다.
  expect(section('3. 가족 정보').getByText(/로그인하지 않아도 입력할 수 있고/)).toBeVisible();
  expect(
    section('5. 보관 기간').getByText(/로그인하지 않고 입력한 가족 정보와 태아 수/),
  ).toBeVisible();
  expect(screen.queryByText(/회원에게만 묻습니다/)).toBeNull();
  expect(section('10. 이용자의 권리').getByText(/계정 삭제는 아직 화면에서/)).toBeVisible();
  expect(section('11. 문의 창구').getByText(/가족 정보의 출처 확인/)).toBeVisible();
});

it('문의 이메일이 없으면 준비 중이라고 알리고, 정하면 메일 링크와 시행일을 보여 준다', async () => {
  openScreen('/privacy');
  expect(await screen.findByText('문의 이메일을 준비하고 있습니다.')).toBeVisible();
  expect(screen.queryByText(/^시행일/)).not.toBeInTheDocument();
  signOutScreen();

  contact.PRIVACY_EMAIL = 'privacy@example.com';
  contact.PRIVACY_EFFECTIVE_DATE = '2027년 1월 5일';
  openScreen('/privacy');
  expect(await screen.findByRole('link', { name: 'privacy@example.com' })).toHaveAttribute(
    'href',
    'mailto:privacy@example.com',
  );
  expect(screen.getByText('시행일: 2027년 1월 5일')).toBeVisible();
});

it('가입, 답변 입력, 가족 정보 입력과 화면 아래에서 새 창으로 연다', async () => {
  for (const address of ['/signup', '/profile', '/profile/edit/household']) {
    if (address === '/profile/edit/household') {
      await fetch('/api/v1/auth/login', {
        method: 'POST',
        body: JSON.stringify({ email: 'member@example.com', password: 'mock-password' }),
      });
      signInScreen();
    }
    openScreen(address);
    const main = within(await screen.findByRole('main'));
    for (const link of [
      await main.findByRole('link', LINK),
      within(screen.getByRole('contentinfo')).getByRole('link', LINK),
    ]) {
      expect(link).toHaveAttribute('href', '/privacy');
      expect(link).toHaveAttribute('target', '_blank');
    }
    signOutScreen();
  }
});
