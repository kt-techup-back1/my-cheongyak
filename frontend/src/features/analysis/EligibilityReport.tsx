import { Fragment } from 'react';
import type { ConditionCheck, EligibilityResult } from '../../shared/api/types';
import { priorityName } from '../../shared/domain/labels';
import { UNKNOWN } from '../../shared/lib/format';
import { ExternalLink } from '../../shared/ui/Links';

const reasons: Partial<Record<EligibilityResult['reason'], string>> = {
  NOTICE_CANCELED: '취소가 확인된 공고라 조건을 분석하지 않았습니다.',
  MISSING_NOTICE_EVIDENCE: '공고 근거가 부족해 일부 또는 전체 조건을 판단하지 않았습니다.',
  UNSUPPORTED_SUPPLY: '이 공급 유형은 아직 조건별 분석을 지원하지 않습니다.',
  RULE_NOT_VERIFIED: '이 공고에 적용할 검증된 규칙이 없습니다.',
  MORE_INPUT_REQUIRED: '답변이나 주택형 선택이 더 필요합니다.',
  PARTIAL_RULES: '검증된 조건만 확인했습니다. 나머지 조건은 공식 공고문에서 확인하세요.',
};

const statusNames: Record<ConditionCheck['status'], string> = {
  MET: '충족',
  NOT_MET: '미충족',
  NOT_ANSWERED: '답변 없음',
  UNKNOWN: '판단 불가',
};

const scopes: [ConditionCheck['scope'], string][] = [
  ['APPLICATION', '신청 자격'],
  ['REGIONAL_PRIORITY', '지역 우선순위'],
  ['SUBSCRIPTION_ACCOUNT', '청약통장'],
];

function Condition({ check }: { check: ConditionCheck }) {
  return (
    <li data-condition={check.conditionCode}>
      <div className="condition-title">
        <strong>{check.label}</strong>
        <span className="condition-status" data-status={check.status}>
          {statusNames[check.status] ?? check.status}
        </span>
      </div>
      <p>{check.reason}</p>
      <ExternalLink url={check.evidenceUrl}>근거 공고문 ↗</ExternalLink>
    </li>
  );
}

interface Props {
  result: EligibilityResult;
  /** 청약통장 조건은 주택형을 골라야 판정합니다. */
  modelSelected: boolean;
}

export function EligibilityReport({ result, modelSelected }: Props) {
  const accountSkipped =
    !modelSelected && result.checks.some(({ scope }) => scope === 'SUBSCRIPTION_ACCOUNT');
  return (
    <>
      <h2>분석 결과</h2>
      <p className="analysis-summary">
        <strong>{result.status === 'NEEDS_REVIEW' ? '추가 확인 필요' : result.status}</strong>{' '}
        <span>{reasons[result.reason] ?? '공식 공고문에서 조건을 확인하세요.'}</span>
      </p>
      <dl>
        <dt>판단 기준일</dt>
        <dd>{result.referenceDate ?? UNKNOWN}</dd>
        <dt>지역 우선 그룹</dt>
        <dd>{priorityName(result.priorityGroup)}</dd>
      </dl>
      {accountSkipped && (
        <p className="note">주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.</p>
      )}
      {scopes.map(([scope, title]) => {
        const checks = result.checks.filter((check) => check.scope === scope);
        return checks.length ? (
          <Fragment key={scope}>
            <h3>{title}</h3>
            <ul className="condition-list">
              {checks.map((check) => (
                <Condition key={check.conditionCode} check={check} />
              ))}
            </ul>
          </Fragment>
        ) : null;
      })}
      <p className="analysis-disclaimer">
        참고용 결과입니다. 최종 신청 자격은 공식 모집공고에서 확인하세요.{' '}
        <ExternalLink url={result.officialUrl}>공식 공고문 ↗</ExternalLink>
      </p>
    </>
  );
}
