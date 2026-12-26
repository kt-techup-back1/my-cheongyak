import { Fragment } from 'react';
import type { ConditionCheck, EligibilityResult, Profile } from '../../shared/api/types';
import { deferralCauseName, priorityName } from '../../shared/domain/labels';
import { UNKNOWN } from '../../shared/lib/format';
import { ExternalLink, ProfileLink, ProfileQuestionLink } from '../../shared/ui/Links';
import { questionFor } from './profile-question';

const reasons: Record<EligibilityResult['reason'], string> = {
  ALL_REQUIRED_CONDITIONS_MET: '확인한 필수 신청 조건을 모두 충족합니다.',
  REQUIRED_CONDITION_NOT_MET: '충족하지 않는 필수 신청 조건이 있습니다.',
  FUTURE_REFERENCE_DATE: '모집공고일이 아직 오지 않아 결과를 확정하지 않았습니다.',
  NOTICE_CANCELED: '취소가 확인된 공고라 조건을 분석하지 않았습니다.',
  MISSING_NOTICE_EVIDENCE: '공고 근거가 부족해 일부 또는 전체 조건을 판단하지 않았습니다.',
  UNSUPPORTED_SUPPLY: '이 공급 유형은 아직 조건별 분석을 지원하지 않습니다.',
  RULE_NOT_VERIFIED: '이 공고에 적용할 검증된 규칙이 없습니다.',
  MORE_INPUT_REQUIRED: '답변이나 주택형 선택이 더 필요합니다.',
  PARTIAL_RULES: '검증된 조건만 확인했습니다. 나머지 조건은 공식 공고문에서 확인하세요.',
};

const resultNames: Record<EligibilityResult['status'], string> = {
  MET: '신청 자격 충족',
  NOT_MET: '신청 자격 미충족',
  NEEDS_REVIEW: '추가 확인 필요',
};

const unknownNames: Record<NonNullable<ConditionCheck['unknownCause']>, string> = {
  USER_UNSURE: '답변이 확실하지 않아 판단하지 않았습니다.',
  SOURCE_MISSING: '공고에서 필요한 정보를 확인하지 못했습니다.',
  RULE_NOT_VERIFIED: '적용할 규칙을 아직 검증하지 못했습니다.',
  OUT_OF_INPUT_SCOPE: '지금 입력할 수 있는 정보로는 판단할 수 없습니다.',
  CHANGED_AFTER_REFERENCE_DATE:
    '공고일 이후 바뀐 정보가 있어 공고일 당시 상태를 확인할 수 없습니다.',
};

const statusNames: Record<ConditionCheck['status'], string> = {
  MET: '충족',
  NOT_MET: '미충족',
  NOT_ANSWERED: '답변 없음',
  UNKNOWN: '판단 불가',
};

/** 계약에 묶음이 늘면 타입 검사가 이름을 빠뜨렸다고 알려 줍니다. 화면에는 이 순서로 보여줍니다. */
const scopeNames: Record<ConditionCheck['scope'], string> = {
  APPLICATION: '신청 자격',
  SUBSCRIPTION_ACCOUNT: '청약통장',
  RANK: '순위',
  REGIONAL_PRIORITY: '지역 우선순위',
  SCORE: '가점',
};
const scopes = Object.entries(scopeNames) as [ConditionCheck['scope'], string][];

/** 서버가 1순위를 정할 때 보는 청약통장 조건입니다. */
const rankAccountConditions = ['SUBSCRIPTION_ACCOUNT_PERIOD', 'SUBSCRIPTION_ACCOUNT_AMOUNT'];

/**
 * 필수 조건은 충족했는데 순위가 UNKNOWN일 때의 안내입니다. 순위 묶음의 조건이 없으면 순위가 없는 공급입니다.
 * 통장 조건에 답이 없다고 서버가 알려 준 때만 통장 답변 탓으로 안내합니다.
 */
function unknownRankNote(result: EligibilityResult, modelSelected: boolean): string | undefined {
  const { status, rankGroup, checks } = result;
  if (status !== 'MET' || rankGroup !== 'UNKNOWN') return undefined;
  if (!checks.some(({ scope }) => scope === 'RANK')) return undefined;
  const unanswered =
    modelSelected &&
    checks.some(
      (check) =>
        rankAccountConditions.includes(check.conditionCode) &&
        (check.status === 'NOT_ANSWERED' || check.unknownCause === 'USER_UNSURE'),
    );
  return unanswered
    ? '청약통장 답변이 부족해 1·2순위는 확인하지 못했습니다.'
    : '1·2순위는 확인하지 못했습니다. 아래 조건별 판정 이유를 확인해 주세요.';
}

interface ConditionProps {
  check: ConditionCheck;
  target: ReturnType<typeof questionFor>;
  /** 비회원은 통장 답변을 기본 질문에서도 확인할 수 있습니다. */
  guest: boolean;
}
function Condition({ check, target, guest }: ConditionProps) {
  return (
    <li data-condition={check.conditionCode}>
      <div className="condition-title">
        <strong>{check.label}</strong>
        <span className="condition-status" data-status={check.status}>
          {statusNames[check.status] ?? check.status}
        </span>
      </div>
      <p>{check.reason}</p>
      {check.unknownCause && <p>{unknownNames[check.unknownCause]}</p>}
      {check.assumedCurrentState && <p className="condition-assumed">현재 정보 기준</p>}
      {target && (
        <p>
          <ProfileQuestionLink {...target}>
            {check.label} {target.question === 'confirmation' ? '확인일 남기기' : '답하기'}
          </ProfileQuestionLink>
        </p>
      )}
      {guest &&
        check.conditionCode === 'SUBSCRIPTION_ACCOUNT_AMOUNT' &&
        target?.question === 'confirmation' && (
          <p>
            시·군·구나 통장 가입일을 모르면{' '}
            <ProfileLink restore>기본 질문에서 확인하기</ProfileLink>를 눌러 마지막 질문의 확인 칸을
            고르고 저장해 주세요.
          </p>
        )}
      <ExternalLink url={check.evidenceUrl}>근거 공고문 ↗</ExternalLink>
    </li>
  );
}

interface Props {
  result: EligibilityResult;
  /** 청약통장 조건은 주택형을 골라야 판정합니다. */
  modelSelected: boolean;
  /** 저장한 답변입니다. 답하지 않은 질문으로 바로 가는 링크를 만듭니다. */
  profile: Profile;
  /** 지금 답할 수 있는 항목입니다. 받지 않는 질문으로는 보내지 않습니다. */
  sections: readonly string[];
  /** 로그인하지 않고 저장한 답변입니다. */
  guest?: boolean;
}

export function EligibilityReport({
  result,
  modelSelected,
  profile,
  sections,
  guest = false,
}: Props) {
  const accountSkipped =
    !modelSelected && result.checks.some(({ scope }) => scope === 'SUBSCRIPTION_ACCOUNT');
  const targetFor = (check: ConditionCheck) => {
    const target = questionFor(check, result.applicant, profile);
    return target && sections.includes(target.section) ? target : undefined;
  };
  const causes = result.deferralCauses ?? [];
  const rankNote = unknownRankNote(result, modelSelected);
  return (
    <>
      <h2>분석 결과</h2>
      <p className="analysis-summary">
        <strong>{resultNames[result.status] ?? result.status}</strong>{' '}
        <span>{reasons[result.reason] ?? '공식 공고문에서 조건을 확인하세요.'}</span>
      </p>
      {result.evaluationBasis === 'PROJECTED_FUTURE' && (
        <p className="note">
          모집공고일 전이라 현재 정보로 미리 본 예상 결과입니다. 공고일이 지나면 다시 분석해 주세요.
        </p>
      )}
      {causes.length > 1 && (
        <ul aria-label="확인이 더 필요한 이유">
          {causes.map((cause) => (
            <li key={cause}>{deferralCauseName(cause)}</li>
          ))}
        </ul>
      )}
      <dl>
        {result.applicant && (
          <>
            <dt>분석 명의</dt>
            <dd>{result.applicant === 'SPOUSE' ? '배우자 명의' : '본인 명의'}</dd>
          </>
        )}
        <dt>판단 기준일</dt>
        <dd>{result.referenceDate ?? UNKNOWN}</dd>
        {result.rankGroup !== 'UNKNOWN' && (
          <>
            <dt>일반공급 순위</dt>
            <dd>{result.rankGroup === 'FIRST' ? '1순위' : '2순위'}</dd>
          </>
        )}
        <dt>지역 우선 그룹</dt>
        <dd>{priorityName(result.priorityGroup)}</dd>
      </dl>
      {rankNote && <p className="note">{rankNote}</p>}
      {accountSkipped && (
        <p className="note">주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.</p>
      )}
      {(result.assumedCurrentStateGroups?.length ?? 0) > 0 && (
        <p className="note">
          일부 조건은 지금 입력한 정보가 공고일에도 같았다고 보고 판단했습니다. 공고일 이후 바뀐
          점이 있으면 <ProfileLink>내 청약 정보</ProfileLink>에서 날짜와 함께 고쳐 주세요.
        </p>
      )}
      {scopes.map(([scope, title]) => {
        const checks = result.checks.filter((check) => check.scope === scope);
        return checks.length ? (
          <Fragment key={scope}>
            <h3>{title}</h3>
            <ul className="condition-list">
              {checks.map((check) => (
                <Condition
                  key={check.conditionCode}
                  check={check}
                  target={targetFor(check)}
                  guest={guest}
                />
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
