import { screen, within } from '@testing-library/react';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';

const server = setupServer(...handlers);
const api = (path: string, method = 'GET', body?: object) =>
  fetch(`/api/v1${path}`, { method, body: body && JSON.stringify(body) });

/** 배우자 질문이 모두 나오는 상태입니다. */
const answers = { maritalStatus: 'MARRIED', applyingWith: 'SPOUSE' };

/**
 * 화면마다 "저장합니다"라고 알린 항목입니다. 그 화면의 입력(section-fields.tsx, person-fields.tsx)이
 * 늘면 여기와 처리방침에도 더합니다.
 */
const screens = {
  household: [
    '혼인 상태',
    '혼인 예정일',
    '누구 이름으로 청약할지',
    '세대원 수',
    '자녀 수',
    '한부모가족 여부',
    '가족을 모두 적었는지',
    '나와의 관계',
    '생년월일',
    '같은 등본인지',
    '전입일',
    '실제로 함께 사는지',
    '미혼 여부',
    '입양 여부와 입양 신고일',
    '주택 소유·처분 여부와 처분일',
    '부모·조부모는 그 배우자의 주택 소유 여부',
  ],
  spouse: [
    '혼인신고일',
    '같은 등본인지',
    '주택 소유·처분 여부와 처분일',
    '당첨 여부',
    '당첨자 발표일',
    '공급 유형',
    '재당첨 제한 종료일',
    '월평균 소득',
    '청약통장의 종류',
    '가입일',
    '가입기간 계산 시작일',
    '예치금',
    '인정 납입 회차와 금액',
    '당첨에 쓴 적',
    '생년월일',
    '세대주 여부',
    '사는 시·도와 시·군·구',
    '거주 시작일',
    '해외 장기 체류 여부와 이유',
    '현재 국내 거주 여부',
    '5년 이상 소득세 납부 여부',
    '부적격 당첨 취소 여부와 발표일',
  ],
  housing: [
    '세대가 가진 주택 수',
    '소유자',
    '형태',
    '주택 유형',
    '전용면적',
    '취득일',
    '공동 소유자끼리 지분이나 취득 이유가 다른지',
    '지분',
    '처분일',
  ],
} as const;

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  document.documentElement.dataset.family = 'on';
  await api('/guest/draft', 'DELETE');
});
afterEach(() => {
  delete document.documentElement.dataset.family;
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
});
afterAll(() => server.close());

const sources = {
  회원: {
    retention: '지우거나 계정을 삭제할 때까지 보관합니다.',
    prepare: async () => {
      await api('/auth/login', 'POST', { email: 'member@example.com', password: 'mock-password' });
      await api('/members/me/profile', 'PUT', answers);
      signInScreen();
    },
  },
  비회원: {
    retention:
      '이 브라우저의 임시 답변으로 처음 저장한 때부터 7일 동안 보관하고, 계정으로 옮기면 지우거나 계정을 삭제할 때까지 보관합니다.',
    prepare: async () => {
      await api('/guest/draft', 'POST', answers);
    },
  },
};

describe.each(Object.entries(sources))('%s 가족 정보 안내', (_, { retention, prepare }) => {
  it.each(Object.entries(screens))(
    '%s 화면에서 목적, 받는 항목, 보관 기간과 알림 요청을 보여 준다',
    async (section, items) => {
      await prepare();
      openScreen(`/profile/edit/${section}`);

      const purpose = await screen.findByText('가족 정보는 청약 자격을 분석하는 데만 씁니다.');
      const notice = purpose.closest<HTMLElement>('.note')!;
      expect(notice).toBeVisible();
      for (const text of [...items, retention, '가족에게 입력 사실을 알려 주세요.']) {
        expect(notice).toHaveTextContent(text);
      }
      expect(within(notice).getByRole('link', { name: /개인정보 처리방침/ })).toBeVisible();
    },
  );
});

it('주택 화면은 가족에 대해 받는 부분과 본인에 대한 답을 구분해 알린다', async () => {
  await sources.비회원.prepare();
  openScreen('/profile/edit/housing');

  const purpose = await screen.findByText('가족 정보는 청약 자격을 분석하는 데만 씁니다.');
  expect(purpose.closest('.note')).toHaveTextContent(
    '이 화면에서 가족에 대해 받는 것은 ‘세대가 가진 주택’입니다.',
  );
});
