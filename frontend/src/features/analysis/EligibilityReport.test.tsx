import { render, screen, within } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { expect, it } from 'vitest';
import type { ConditionCheck, EligibilityResult } from '../../shared/api/types';
import { EligibilityReport } from './EligibilityReport';

const check = (value: Partial<ConditionCheck>): ConditionCheck => ({
  conditionCode: 'HOUSEHOLDER',
  label: '세대주',
  scope: 'APPLICATION',
  status: 'MET',
  reason: '조건을 충족합니다.',
  evidenceUrl: null,
  unknownCause: null,
  ...value,
});
function show(value: Partial<EligibilityResult>) {
  const result: EligibilityResult = {
    announcementId: '1024',
    supplyId: '2050',
    housingModelId: '3101',
    receiptRouteScheduleIds: [],
    referenceDate: '2026-11-13',
    officialUrl: null,
    status: 'NEEDS_REVIEW',
    reason: 'PARTIAL_RULES',
    checks: [],
    announcementRevision: 1,
    lawRuleSetKey: null,
    noticeRuleSetKey: null,
    rankGroup: 'UNKNOWN',
    priorityGroup: 'UNKNOWN',
    score: null,
    ...value,
  };
  render(
    <MemoryRouter>
      <EligibilityReport result={result} profile={undefined} modelSelected />
    </MemoryRouter>,
  );
}

it('순위와 가점 조건을 빠뜨리지 않는다', () => {
  show({
    rankGroup: 'FIRST',
    checks: [
      check({ scope: 'RANK' }),
      check({ scope: 'SCORE', conditionCode: 'APPLICANT_HOMELESS', label: '본인 무주택' }),
    ],
  });
  expect(screen.getByRole('heading', { name: '순위' })).toBeVisible();
  expect(screen.getByText('세대주')).toBeVisible();
  expect(screen.getByRole('heading', { name: '가점' })).toBeVisible();
  expect(screen.getByText('본인 무주택')).toBeVisible();
  expect(screen.getByText('1순위')).toBeVisible();
});

it('종합 결과를 코드 대신 우리말로 알린다', () => {
  show({ status: 'MET', reason: 'ALL_REQUIRED_CONDITIONS_MET' });
  expect(screen.getByText('신청 자격 충족')).toBeVisible();
  expect(screen.getByText('확인한 필수 신청 조건을 모두 충족합니다.')).toBeVisible();
});

it('미충족을 코드 대신 우리말로 알린다', () => {
  show({ status: 'NOT_MET', reason: 'REQUIRED_CONDITION_NOT_MET' });
  expect(screen.getByText('신청 자격 미충족')).toBeVisible();
  expect(screen.getByText('충족하지 않는 필수 신청 조건이 있습니다.')).toBeVisible();
});

it('미래 공고는 예상 분석이라고 알리고 겹친 보류 이유를 모두 보여준다', () => {
  show({
    reason: 'MORE_INPUT_REQUIRED',
    evaluationBasis: 'PROJECTED_FUTURE',
    deferralCauses: ['USER_INPUT_MISSING', 'FUTURE_REFERENCE_DATE'],
  });
  expect(screen.getByText(/현재 정보로 미리 본 예상 결과/)).toBeVisible();
  const causes = screen.getByRole('list', { name: '확인이 더 필요한 이유' });
  expect(within(causes).getAllByRole('listitem')).toHaveLength(2);
});

it('현재 상태로 가정한 조건을 표시하고 고칠 곳을 안내한다', () => {
  show({
    assumedCurrentStateGroups: ['HOUSEHOLD'],
    checks: [check({ assumedCurrentState: true })],
  });
  expect(screen.getByText('현재 정보 기준')).toBeVisible();
  expect(screen.getByText(/공고일 이후 바뀐 점이 있으면/)).toBeVisible();
});

it('판단하지 못한 이유를 알린다', () => {
  show({ checks: [check({ status: 'UNKNOWN', unknownCause: 'CHANGED_AFTER_REFERENCE_DATE' })] });
  expect(screen.getByText(/공고일 이후 바뀐 정보/)).toBeVisible();
});

it('배우자 명의 결과를 구분한다', () => {
  show({ applicant: 'SPOUSE' });
  expect(screen.getByText('배우자 명의')).toBeVisible();
});
