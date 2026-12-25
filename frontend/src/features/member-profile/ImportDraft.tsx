import { useQuery } from '@tanstack/react-query';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { request } from '../../shared/api/client';
import { ApiError, errorMessage, isMissingDraft } from '../../shared/api/errors';
import { draftQuery } from '../../shared/api/queries';
import type { DraftImport, GuestAnswers, Profile } from '../../shared/api/types';
import { toProfile, withoutClosedAnswers } from '../../shared/domain/guest-answers';
import { useAction } from '../../shared/lib/use-action';
import { DraftConsent } from '../../shared/ui/DraftConsent';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { findLosses, type Change } from './describe';
import { missingForConfirmation } from './model';

const importError = (error: unknown) =>
  errorMessage(
    error,
    {
      404: '이 브라우저에 저장한 답변이 없거나 7일이 지나 지워졌습니다.',
      409: '계정에 저장된 정보가 그사이 바뀌었거나, 옮기면 잃게 되는 가족·주택 정보가 있어 옮기지 않았습니다. 두 정보 모두 그대로 있습니다.',
    },
    '답변을 옮기지 못했습니다. 두 정보 모두 그대로 있으니 잠시 뒤 다시 시도해 주세요.',
  );

/** 기본 질문에서 남긴 통장·거주 확인일은 회원 프로필이 요구하는 항목이 빠져 있을 수 있습니다. */
const lacksForConfirmation = (answers: GuestAnswers) =>
  answers.factConfirmationDates?.subscriptionConfirmedOn != null &&
  missingForConfirmation('subscription', toProfile(answers)).length > 0;

/**
 * 지금 받지 않는 항목이나 회원 기준을 채우지 못한 확인일이 든 답변은 서버가 이관을 거절하므로 빼고 옮깁니다.
 * 뺄 것이 없으면 그대로 돌려줍니다.
 */
function importable(answers: GuestAnswers): GuestAnswers {
  const rest = withoutClosedAnswers(answers);
  if (lacksForConfirmation(rest)) {
    const dates = { ...rest.factConfirmationDates };
    delete dates.subscriptionConfirmedOn;
    if (Object.keys(dates).length) rest.factConfirmationDates = dates;
    else delete rest.factConfirmationDates;
    return rest;
  }
  return Object.keys(rest).length === Object.keys(answers).length ? answers : rest;
}

interface Props {
  /** 로그인·가입 화면에서 이미 저장에 동의했습니다. */
  consented: boolean;
  onImported: (profile: Profile) => void;
}

/** 비회원 답변을 계정으로 옮깁니다. 동의한 뒤에만 요청하고, 있던 정보는 확인받은 뒤에만 바꿉니다. */
export function ImportDraft({ consented, onImported }: Props) {
  const draft = useQuery(draftQuery());
  const [consent, setConsent] = useState(consented);
  const [review, setReview] = useState<{ profile: Profile; changes: Change[] }>();
  const { busy, error, run } = useAction(importError);
  // 결과를 모르는 채 다시 보내도 한 번만 처리되도록, 같은 본문에는 같은 키를 씁니다.
  const attempt = useRef<{ body: string; key: string }>(undefined);
  const saved = draft.data?.answers;
  const answers = useMemo(() => saved && importable(saved), [saved]);
  const prepared = useRef(false);
  const dropsConfirmation = saved != null && lacksForConfirmation(saved);
  const confirmationNotice = dropsConfirmation && (
    <p className="note">
      시·군·구, 통장 가입일처럼 계정에 필요한 항목이 없어 통장·거주 확인일은 옮기지 않습니다. 옮긴
      뒤 청약 정보에서 채우고 확인해 주세요.
    </p>
  );

  const send = useCallback(
    (overwrite: Pick<DraftImport, 'overwriteExisting' | 'revision'>) =>
      run(async () => {
        const body: DraftImport = { consent: true, ...overwrite };
        const text = JSON.stringify(body);
        if (attempt.current?.body !== text) {
          attempt.current = { body: text, key: crypto.randomUUID() };
        }
        try {
          // 이관은 서버에 저장된 답변을 그대로 옮기므로 먼저 저장된 답변에서 뺍니다.
          if (answers !== saved && !prepared.current) {
            await request('replace', { body: answers });
            prepared.current = true;
          }
          const imported = await request('importDraft', {
            body,
            idempotencyKey: attempt.current.key,
          });
          onImported(imported);
        } catch (reason) {
          if (!(reason instanceof ApiError && reason.code === 'PROFILE_EXISTS')) {
            // 버전이 달라졌으면 새로 비교한 뒤 다시 확인받습니다.
            setReview(undefined);
            throw reason;
          }
          const profile = await request('profile');
          setReview({ profile, changes: findLosses(profile, answers ?? {}) });
          return;
        }
      }),
    [run, answers, saved, onImported],
  );

  const started = useRef(false);
  useEffect(() => {
    if (!consented || !answers || started.current) return;
    started.current = true;
    void send({ overwriteExisting: false });
  }, [consented, answers, send]);

  if (draft.isFetching) return <LoadingRows />;
  if (!answers) {
    return (
      <ErrorFeedback message={importError(draft.error)}>
        {!isMissingDraft(draft.error) && (
          <button type="button" onClick={() => void draft.refetch()}>
            다시 조회
          </button>
        )}
      </ErrorFeedback>
    );
  }
  if (review) {
    return (
      <section className="form-panel">
        <h2>계정에 이미 저장된 정보가 있습니다</h2>
        <p>
          바꾸면 계정의 청약 정보 전체가 이 브라우저의 답변으로 바뀝니다. 여기에 없는 답변은
          지워지고 되돌릴 수 없습니다. 선호 지역과 생활시설은 그대로 둡니다.
        </p>
        {review.changes.length > 0 && (
          <table className="answer-changes">
            <caption>바뀌거나 지워지는 항목</caption>
            <thead>
              <tr>
                <th scope="col">항목</th>
                <th scope="col">계정</th>
                <th scope="col">바꾼 뒤</th>
              </tr>
            </thead>
            <tbody>
              {review.changes.map(({ label, before, after }) => (
                <tr key={label}>
                  <th scope="row">{label}</th>
                  <td>{before}</td>
                  <td>{after ?? '지워짐'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
        {error && <ErrorFeedback message={error} />}
        {confirmationNotice}
        <p>가족·주택·당첨 내역의 세부와 확인일은 표에 나오지 않지만, 함께 바뀌거나 지워집니다.</p>
        <div className="form-actions">
          <button
            type="button"
            disabled={busy}
            onClick={() =>
              void send({ overwriteExisting: true, revision: review.profile.revision ?? null })
            }
          >
            저장한 답변으로 바꾸기
          </button>
        </div>
      </section>
    );
  }
  return (
    <section className="form-panel">
      <p>생년월일, 사는 곳, 청약통장처럼 로그인하기 전에 답한 내용을 옮깁니다.</p>
      {confirmationNotice}
      <DraftConsent answers={saved} checked={consent} onChange={setConsent} />
      {error && <ErrorFeedback message={error} />}
      <div className="form-actions">
        <button
          className="button"
          type="button"
          disabled={busy || !consent}
          onClick={() => void send({ overwriteExisting: false })}
        >
          계정으로 가져오기
        </button>
      </div>
    </section>
  );
}
