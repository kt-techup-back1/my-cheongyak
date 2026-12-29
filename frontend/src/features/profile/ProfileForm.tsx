import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { Link, useNavigate } from 'react-router';
import { isFamilyEnabled, isInspectionEnabled } from '../../shared/config/runtime';
import { depositAgainReason, needsDepositAgain } from '../../shared/domain/guest-answers';
import { inspection, useInspectionContext } from '../../shared/inspection/port';
import { animatePage } from '../../shared/lib/motion';
import { PrivacyLink, type ReturnState } from '../../shared/ui/Links';
import { PageHeading } from '../../shared/ui/PageHeading';
import {
  demoProfile,
  emptyDate,
  emptyProfile,
  fromAnswers,
  mergeAnswers,
  pastDateProblem,
  type ProfileValues,
} from './answers';
import { QuestionField } from './fields';
import { isAccountQuestion, visibleQuestions } from './questions';
import { useDraftRequests } from './useDraftRequests';

interface Props {
  /** 저장한 답변이 없을 때도 결과를 알려야 하는 "이어보기" 진입입니다. */
  restoreRequested: boolean;
  returnTo: string;
  onStored: () => void;
}

export function ProfileForm({ restoreRequested, returnTo, onStored }: Props) {
  const navigate = useNavigate();
  const { control, getValues, reset, setValue } = useForm<ProfileValues>({
    defaultValues: emptyProfile,
  });
  const [sidoCode, accountType] = useWatch({ control, name: ['sidoCode', 'accountType'] });
  /** 전에는 인정 금액을 물었습니다. 뜻이 달라 예치금으로 옮기지 않고 다시 묻습니다. */
  const [depositNeeded, setDepositNeeded] = useState(false);
  /** 사용자가 직접 고를 때만 켭니다. 답을 다시 불러오거나 앞 질문으로 가면 다시 고르게 합니다. */
  const [confirmed, setConfirmed] = useState(false);
  const [confirmedOn, setConfirmedOn] = useState<string>();
  const {
    message,
    setMessage,
    busy,
    unbornStored,
    storedAnswers,
    restore,
    store,
    remove,
    withdrawUnborn,
  } = useDraftRequests({
    onRestored: ({ answers }) => {
      reset(fromAnswers(answers));
      setDepositNeeded(needsDepositAgain(answers.subscriptionAccount));
      setConfirmed(false);
      setConfirmedOn(answers.factConfirmationDates?.subscriptionConfirmedOn ?? undefined);
    },
    onRemoved: () => {
      reset(emptyProfile);
      setDepositNeeded(false);
      setConfirmed(false);
      setConfirmedOn(undefined);
    },
    onStored,
  });
  useInspectionContext(['draft', 'save', 'replace', 'remove'], { draft: () => void restore() });
  useEffect(() => {
    void restore(!restoreRequested);
  }, [restore, restoreRequested]);

  const questions = visibleQuestions({ sidoCode, accountType });
  const [position, setPosition] = useState(0);
  const step = Math.min(position, questions.length - 1);
  const question = questions[step];
  const last = step === questions.length - 1;
  const pane = useRef<HTMLElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const moved = useRef(false);

  function moveTo(next: number) {
    moved.current = true;
    setPosition(next);
    setConfirmed(false);
  }
  useEffect(() => {
    if (!moved.current) return;
    moved.current = false;
    heading.current?.focus({ preventScroll: true });
    animatePage(pane.current);
  }, [step]);

  /** 검증 패널에서는 조회만 실행합니다. 저장·삭제는 패널을 닫고 하도록 안내합니다. */
  function blockedByInspection(action: 'save' | 'remove', text: string, result: string) {
    if (!inspection.isOpen()) return false;
    setMessage({ text });
    inspection.select(action);
    inspection.result(action, result, { local: true });
    return true;
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!last) {
      // 날짜를 고치고 넘어가면 앞서 알린 오류는 더 맞지 않습니다.
      if (message.tone === 'error') setMessage({ text: '' });
      moveTo(step + 1);
      return;
    }
    // 복원한 답변에는 화면에서 지나간 질문의 잘못된 날짜가 있을 수 있습니다.
    for (const [index, item] of questions.entries()) {
      const problem = item.kind === 'date' && pastDateProblem(getValues(item.name));
      if (problem) {
        moveTo(index);
        setMessage({ text: `${item.label}: ${problem}`, tone: 'error' });
        return;
      }
    }
    const answers = mergeAnswers(storedAnswers(), getValues(), confirmed);
    if (!Object.keys(answers).length) {
      const text = '항목을 하나 이상 입력해 주세요.';
      setMessage({ text });
      inspection.select('save');
      inspection.result('save', text, { local: true });
      return;
    }
    const blocked = blockedByInspection(
      'save',
      '저장 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.',
      '서비스 모드에서 임시 저장 버튼을 누르면 요청이 전송됩니다.',
    );
    if (!blocked) void store(answers);
  }

  function removeDraft() {
    const blocked = blockedByInspection(
      'remove',
      '삭제 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.',
      '서비스 모드에서 저장 답변 삭제 버튼을 누르면 요청이 전송됩니다.',
    );
    if (!blocked) void remove();
  }

  async function withdraw() {
    const blocked = blockedByInspection(
      'save',
      '동의 철회 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.',
      '서비스 모드에서 동의 철회 버튼을 누르면 요청이 전송됩니다.',
    );
    if (blocked) return undefined;
    const result = await withdrawUnborn();
    if (result) setValue('unbornChildCount', '');
    return result;
  }

  if (!question) return null;
  const accountStep = isAccountQuestion(question);
  const headingId = `profile-question-${question.name}`;
  return (
    <>
      <button
        type="button"
        className="profile-back"
        onClick={() => (step === 0 ? void navigate(returnTo) : moveTo(step - 1))}
      >
        <span aria-hidden="true">←</span> 뒤로
      </button>
      <PageHeading
        title={accountStep ? '청약통장 정보' : '나의 기본 정보'}
        description="답변은 마지막에 임시 저장되며, 이 브라우저에서 7일 동안 복원할 수 있어요."
      >
        <div className="profile-header-actions">
          {isInspectionEnabled() && (
            <button
              type="button"
              className="profile-inline-button"
              onClick={() => reset(demoProfile)}
            >
              테스트 답변 채우기
            </button>
          )}
          <button
            type="button"
            className="profile-inline-button"
            disabled={busy}
            onClick={() => void restore()}
          >
            저장 답변 복원
          </button>
          <button
            type="button"
            className="profile-inline-button"
            disabled={busy}
            onClick={removeDraft}
          >
            저장 답변 삭제
          </button>
          <Link to={returnTo}>닫기</Link>
        </div>
      </PageHeading>
      <section className="form-panel">
        <form id="draft-form" aria-busy={busy || undefined} onSubmit={submit}>
          <div className="profile-progress">
            <p>
              <span>
                질문 {step + 1} / {questions.length}
              </span>
              <span>단계 {accountStep ? 2 : 1} / 2</span>
            </p>
            <progress aria-label="청약 정보 입력 진행률" max={questions.length} value={step + 1} />
          </div>
          <section ref={pane} className="profile-question" aria-labelledby={headingId}>
            <h2 ref={heading} id={headingId} tabIndex={-1}>
              {question.title}
            </h2>
            {question.guide && (
              <div className="profile-question-guide">
                <p>{question.guide.lead}</p>
                <ul>
                  {question.guide.items.map((item) => (
                    <li key={item}>{item}</li>
                  ))}
                </ul>
              </div>
            )}
            <QuestionField
              key={question.name}
              question={question}
              control={control}
              disabled={busy}
              headingId={headingId}
              unbornStored={unbornStored}
              onWithdraw={withdraw}
              onChoose={(name) => {
                // 거주 시작일은 선택한 시·도의 값이라, 시·도를 바꾸면 다시 입력받습니다.
                if (name === 'sidoCode') setValue('sidoSince', emptyDate);
              }}
            />
            <p className="profile-question-tip">{question.tip}</p>
            {question.name === 'deposit' && depositNeeded && (
              <p className="note">{depositAgainReason}</p>
            )}
          </section>
          {last && (
            <div className="confirm-answers">
              <label>
                <input
                  type="checkbox"
                  checked={confirmed}
                  disabled={busy}
                  onChange={({ target }) => setConfirmed(target.checked)}
                />
                통장·거주 답변을 오늘 기준으로 확인했어요 (선택)
              </label>
              <p>
                사는 시·도, 거주 시작일, 해외 체류, 청약통장 답변에만 해당합니다.{' '}
                {confirmedOn
                  ? `마지막 확인일 ${confirmedOn}. 답을 바꾸고 확인하지 않으면 확인일이 지워집니다.`
                  : '확인하지 않아도 저장되지만, 분석에서 예치금은 "답변 없음"으로 남습니다.'}
              </p>
            </div>
          )}
          <div className="form-actions">
            <button key={last ? 'save' : 'next'} className="button" type="submit" disabled={busy}>
              {last ? '임시 저장' : '계속'}
            </button>
          </div>
        </form>
        <p>
          답변은 청약 자격을 분석하는 데 쓰고 7일 뒤 만료됩니다. <PrivacyLink />
        </p>
        <p id="draft-status" role="status" data-tone={message.tone}>
          {message.text}
        </p>
      </section>
      <section className="note" aria-labelledby="profile-details-title">
        <h2 id="profile-details-title">더 많은 조건을 확인하고 싶다면 (선택)</h2>
        <p>
          {isFamilyEnabled()
            ? '가구·배우자·주택·소득 정보를 더 답하면 무주택, 가점, 특별공급 조건까지 분석합니다.'
            : '세대주 여부와 소득·자산 정보를 더 답하면 더 많은 조건을 분석합니다.'}{' '}
          위에서 고치던 답은 먼저 임시 저장해 주세요.
        </p>
        <Link to="/profile/details" state={{ returnTo } satisfies ReturnState}>
          추가 정보 입력하기
        </Link>
      </section>
    </>
  );
}
