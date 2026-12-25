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
  expect(
    section('5. 보관 기간').getByText(/^처음 저장한 때부터 7일\. 답변을 고쳐도/),
  ).toBeVisible();
  // 비회원도 가족 정보를 답할 수 있어, 묻지 않는다는 예전 설명이 남으면 안 됩니다.
  expect(section('3. 가족 정보').getByText(/로그인하지 않아도 입력할 수 있고/)).toBeVisible();
  expect(section('5. 보관 기간').getByText('로그인하지 않고 입력한 가족 정보')).toBeVisible();
  expect(screen.getByRole('main')).not.toHaveTextContent('가족 정보를 묻지 않습니다');
  expect(screen.getByRole('main')).not.toHaveTextContent('가족 정보도 묻지 않습니다');
  expect(section('10. 이용자의 권리').getByText(/계정 삭제는 아직 화면에서/)).toBeVisible();
  expect(section('11. 문의 창구').getByText(/가족 정보의 출처 확인/)).toBeVisible();
  // 입력 화면이 안내하는 항목이 처리방침에도 있어야 합니다(#397).
  const family = screen.getByRole('region', { name: '3. 가족 정보' });
  for (const item of [
    '해외 장기 체류 여부와 이유, 현재 국내 거주 여부',
    '부적격 당첨 취소 여부·발표일',
    '세대가 가진 주택 수',
    '공동 소유자끼리 지분이나 취득 이유가 다른지',
    '소유 관계를 다시 확인할 때 고른 처리와 처분일',
  ]) {
    expect(family).toHaveTextContent(item);
  }
});

it('화면은 묻지 않고 API로 보내면 저장하는 항목을 본인과 가족으로 나눠 알린다', async () => {
  openScreen('/privacy');
  await screen.findByRole('heading', { level: 1, name: '개인정보 처리방침' });
  const own = screen.getByRole('region', { name: '2. 동의 없이 처리하는 본인 정보' });
  const family = screen.getByRole('region', { name: '3. 가족 정보' });
  for (const region of [own, family]) {
    expect(region).toHaveTextContent('화면에서는 묻지 않습니다');
    expect(region).toHaveTextContent('API에 직접 보낸 경우에만 저장');
  }
  for (const item of [
    '현재 직장 취업 시작일',
    '누적 근무 개월 수',
    '청년 구분(재학·졸업·취업·기타)',
    '졸업일',
    '지원 대상 구분',
    '답변 기준일',
    '청약통장 인정 금액',
    '당첨 유형을 적은 글(40자 이내)',
    '특별공급 예외 종류',
    '공시가격과 기준연도',
    '취득가격, 취득 이유',
    '최초 분양 계약자인지',
    '수도권인지',
    '비도시지역이나 면 지역인지',
    '다른 주택건설지역으로 이사했는지',
    '취득 전 1년 이상 세 들어 살았는지',
    '사용승인일, 건축연도',
    '희망 지역, 생활시설, 선호 주택 유형, 소득세를 낸 햇수',
  ]) {
    expect(own).toHaveTextContent(item);
  }
  for (const item of [
    '청약통장 인정 금액',
    '누구의 등본에 있는지, 해외 장기 체류 여부',
    '가족별 당첨 이력',
    '부모의 월평균 소득과 총자산',
    '직접 정한 가족·주택 구분값',
  ]) {
    expect(family).toHaveTextContent(item);
  }
  // 화면에서 받지만 목록에 빠져 있던 항목입니다.
  expect(own).toHaveTextContent('확인했다고 고른 날짜');
  expect(own).toHaveTextContent('세대가 가진 주택을 모두 적었는지');
  expect(family).toHaveTextContent('세대가 가진 주택을 모두 적었는지');
});

it('태아 수는 비회원에게도 동의를 받고 묻는다고 알리고, 기간과 철회 방법이 화면 동작과 같다', async () => {
  openScreen('/privacy');
  await screen.findByRole('heading', { level: 1, name: '개인정보 처리방침' });
  const text = (name: string) => screen.getByRole('region', { name }).textContent;
  expect(screen.getByRole('main')).not.toHaveTextContent('회원에게만 묻습니다');

  // 동의 없이 처리하는 항목 사이에 있으므로 예외임을 같은 곳에서 밝힙니다.
  const items = text('2. 동의 없이 처리하는 본인 정보');
  expect(items).toContain('태아 수는 예외로, 따로 동의한 경우에만 받습니다');
  expect(items?.match(/태아 수\(선택, 별도 동의\)/g)).toHaveLength(2);

  const consent = text('4. 따로 동의받는 민감정보');
  expect(consent).toContain('로그인 여부와 관계없이');
  expect(consent).toContain('추가 정보의 가구 정보까지 답하면 분석 결과에 반영합니다');
  expect(consent).not.toContain('반영하지 않습니다');
  expect(consent).toContain('동의 철회하고 지우기');

  const period = text('5. 보관 기간');
  expect(period).toContain('로그인하지 않고 답했다면 처음 저장한 때부터 7일');
  expect(period).toContain('계정에 저장했다면 직접 지우거나 계정을 삭제할 때까지');
  expect(text('10. 이용자의 권리')).toContain('태아 수 동의');
});

it('지운 정보가 복구용 백업에 남는 기간과 쓰임을 태아 수와 비회원 답변까지 포함해 알린다', async () => {
  openScreen('/privacy');
  const destroy = await screen.findByRole('region', { name: '6. 지우는 방법' });
  expect(destroy).toHaveTextContent('복구용 백업에는 최대 30일 동안 남을 수 있습니다');
  expect(destroy).toHaveTextContent('백업은 복구에만 씁니다');
  expect(destroy).toHaveTextContent('비회원 답변과 따로 동의받은 태아 수도 같습니다');
  expect(screen.getByRole('region', { name: '5. 보관 기간' })).toHaveTextContent(
    '복구용 백업에 남는 기간은 6번에서',
  );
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
