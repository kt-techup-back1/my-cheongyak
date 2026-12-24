import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { Link, useNavigate } from 'react-router';
import { isInspectionEnabled } from '../../shared/config/runtime';
import { inspection, useInspectionContext } from '../../shared/inspection/port';
import { animatePage } from '../../shared/lib/motion';
import { PrivacyLink } from '../../shared/ui/Links';
import { PageHeading } from '../../shared/ui/PageHeading';
import {
  demoProfile,
  emptyDate,
  emptyProfile,
  fromAnswers,
  toAnswers,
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
  const { message, setMessage, busy, unbornStored, restore, store, remove, withdrawUnborn } =
    useDraftRequests({
      onRestored: ({ answers }) => reset(fromAnswers(answers)),
      onRemoved: () => reset(emptyProfile),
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
      moveTo(step + 1);
      return;
    }
    const answers = toAnswers(getValues());
    if (!answers) {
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
          </section>
          <div className="form-actions">
            <button key={last ? 'save' : 'next'} className="button" type="submit" disabled={busy}>
              {last ? '임시 저장' : '저장 후 계속'}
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
    </>
  );
}
