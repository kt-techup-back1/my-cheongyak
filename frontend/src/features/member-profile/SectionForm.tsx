import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { errorMessage } from '../../shared/api/errors';
import type { Profile } from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';
import { useAction } from '../../shared/lib/use-action';
import { ConfirmDialog } from '../../shared/ui/ConfirmDialog';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { UnbornChildField } from '../../shared/ui/UnbornChildField';
import { NumberInput } from './inputs';
import {
  asksPartner,
  awaitsDisposal,
  confirmationGroups,
  endsPartner,
  missingForConfirmation,
  profileProblem,
  todayInSeoul,
  type ConfirmationGroup,
} from './model';
import { FutureBirthDateFields, hasFutureBirthDateFields, sectionFields } from './section-fields';
import type { ProfileSection } from './sections';
import { needsReload, type ProfileSource } from './source';

const groupOf: Partial<Record<ProfileSection, ConfirmationGroup>> = {
  basic: 'subscription',
  household: 'household',
  housing: 'housing',
  income: 'income',
};

const saveError = (error: unknown) =>
  errorMessage(error, {
    400: '입력값을 확인해 주세요. 날짜와 혼인 상태가 서로 맞는지, 가족 정보를 저장할 수 없는 환경은 아닌지 확인이 필요합니다.',
    404: '저장 기간이 지났거나 답변이 지워졌습니다. 입력한 내용은 저장하지 않았습니다.',
    409: '다른 곳에서 먼저 바뀌었습니다. 입력한 내용은 저장하지 않았습니다.',
  });

/** 답변은 저장됐고 확인일만 남기지 못했습니다. */
class ConfirmationError extends Error {}

const describeError = (error: unknown) =>
  error instanceof ConfirmationError
    ? `답변은 저장했지만 확인일을 남기지 못했습니다. ${
        isConflict(error.cause)
          ? '그사이 다른 곳에서 정보가 바뀌었으니 최신 정보를 불러와 다시 확인해 주세요.'
          : errorMessage(error.cause, {}, '저장을 다시 눌러 주세요.')
      }`
    : saveError(error);
const isConflict = (error: unknown): boolean =>
  error instanceof ConfirmationError ? isConflict(error.cause) : needsReload(error);

/**
 * 서버는 확인일이 이전과 같으면 새로 확인한 것으로 보지 않고 비웁니다. 같은 날 고쳐서 다시 확인했다면
 * 저장된 응답에 이번 묶음의 확인일만 더해 한 번 더 보내야 합니다. 서버가 비운 다른 묶음은 되살리지 않습니다.
 */
function withConfirmation(saved: Profile, draft: Profile, group: ConfirmationGroup): Profile {
  const name = confirmationGroups[group];
  const {
    incomeReferenceYear,
    assetReferenceYear,
    [name]: date,
  } = draft.factConfirmationDates ?? {};
  return {
    ...saved,
    factConfirmationDates: {
      ...saved.factConfirmationDates,
      ...(group === 'income' && { incomeReferenceYear, assetReferenceYear }),
      [name]: date,
    },
  };
}

interface EditorProps {
  source: ProfileSource;
  base: Profile;
  section: ProfileSection;
  question: string | null;
  onSaved: () => void;
  onReload: () => void;
}

function Editor({ source, base: loaded, section, question, onSaved, onReload }: EditorProps) {
  // 답변만 저장되고 확인일이 실패하면 저장된 응답에서 이어 갑니다.
  const [initialBase] = useState(loaded);
  const [base, setBase] = useState(loaded);
  const [draft, setDraft] = useState(loaded);
  const [confirmed, setConfirmed] = useState(false);
  const [asking, setAsking] = useState(false);
  const [conflict, setConflict] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const { busy, error, setError, run } = useAction((reason) => {
    setConflict(isConflict(reason));
    return describeError(reason);
  });
  const Fields = sectionFields[section];
  const group = groupOf[section];
  const dates = draft.factConfirmationDates;
  const thisYear = Number(todayInSeoul().slice(0, 4));

  useEffect(() => {
    if (!question) return;
    // 화면을 옮길 때 본문으로 가는 초점(Layout) 다음에 질문으로 옮깁니다.
    const frame = requestAnimationFrame(() => {
      const field = [
        ...(form.current?.querySelectorAll<HTMLElement>('[data-question]') ?? []),
      ].find((element) => element.dataset.question === question);
      field?.querySelector<HTMLElement>('input, select')?.focus();
      field?.scrollIntoView?.({ block: 'center' });
    });
    return () => cancelAnimationFrame(frame);
  }, [question]);

  function send() {
    setAsking(false);
    setConflict(false);
    const next =
      confirmed && group
        ? {
            ...draft,
            factConfirmationDates: { ...dates, [confirmationGroups[group]]: todayInSeoul() },
          }
        : draft;
    void run(async () => {
      const name = confirmed && group ? confirmationGroups[group] : undefined;
      const saved = await source.save(base, next, name);
      if (
        group &&
        name &&
        saved.factConfirmationDates?.[name] !== next.factConfirmationDates?.[name]
      ) {
        const rest = withConfirmation(saved, next, group);
        setBase(saved);
        setDraft(rest);
        try {
          await source.save(saved, rest, name);
        } catch (reason) {
          throw new ConfirmationError('확인일 저장 실패', { cause: reason });
        }
      }
      onSaved();
    });
  }

  /** 저장 버튼을 기다리지 않고 저장된 태아 수만 지웁니다. 고치던 다른 답은 보내지 않고 화면에 남깁니다. */
  async function withdrawUnborn() {
    let result: string | undefined;
    setConflict(false);
    await run(async () => {
      const saved = await source.save(base, { ...base, unbornChildCount: null });
      setBase(saved);
      setDraft((current) => ({ ...current, unbornChildCount: null }));
      result = '동의를 철회하고 저장된 태아 수를 지웠습니다.';
    });
    return result;
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    const problem =
      profileProblem(draft, base) ??
      (confirmed && awaitsDisposal(draft)
        ? '처분을 먼저 저장하고, 바뀐 주택 정보를 확인한 뒤 확인일을 남겨 주세요.'
        : undefined);
    const missing = confirmed && group ? missingForConfirmation(group, draft) : [];
    if (problem || missing.length) {
      setError(problem ?? `확인일을 남기려면 다음 항목에 답해 주세요: ${missing.join(', ')}`);
      return;
    }
    if (endsPartner(base, draft)) setAsking(true);
    else send();
  }

  const emptySpouse =
    section === 'spouse' &&
    !asksPartner(draft) &&
    !hasFutureBirthDateFields(section, initialBase, draft);
  return (
    <form ref={form} aria-busy={busy || undefined} onSubmit={submit}>
      <FutureBirthDateFields
        section={section}
        stored={initialBase}
        profile={draft}
        onChange={setDraft}
      />
      <Fields profile={draft} retention={source.familyRetention} onChange={setDraft} />
      {section === 'household' && isUnbornEnabled() && (
        <>
          <h2>태아 수</h2>
          <UnbornChildField
            value={draft.unbornChildCount}
            stored={base.unbornChildCount != null}
            disabled={busy}
            retention={source.unbornRetention}
            onChange={(unbornChildCount) => setDraft({ ...draft, unbornChildCount })}
            onWithdraw={withdrawUnborn}
          />
        </>
      )}
      {section === 'household' && !isUnbornEnabled() && base.unbornChildCount != null && (
        <p className="note">
          지금은 태아 수를 받지 않습니다. 저장하면 전에 저장한 태아 수는 지워집니다.
        </p>
      )}
      {group && (
        <div className="confirm-answers" data-question="confirmation">
          <label>
            <input
              type="checkbox"
              checked={confirmed}
              onChange={({ target }) => setConfirmed(target.checked)}
            />
            위 내용을 오늘 기준으로 모두 확인했어요 (선택)
          </label>
          <p>
            {base.factConfirmationDates?.[confirmationGroups[group]]
              ? `마지막 확인일 ${base.factConfirmationDates[confirmationGroups[group]]}. 답을 바꾸고 확인하지 않으면 확인일이 지워져 일부 조건을 판단하지 못합니다.`
              : '확인일이 없으면 공고일 기준으로 비교할 수 없어 일부 조건이 "답변 없음"으로 남습니다. 모르는 항목이 있으면 확인하지 않고 저장해도 됩니다.'}
          </p>
        </div>
      )}
      {group === 'income' && !confirmed && (
        <p>특별공급 소득 기준을 비교하려면 확인을 고르고 기준연도를 적어 주세요.</p>
      )}
      {group === 'income' && confirmed && (
        <>
          <NumberInput
            name="incomeReferenceYear"
            label="소득 기준연도"
            hint="위 소득이 몇 년도 소득인지 적어 주세요."
            unit="년"
            min={2020}
            max={thisYear}
            value={dates?.incomeReferenceYear}
            onChange={(incomeReferenceYear) =>
              setDraft({ ...draft, factConfirmationDates: { ...dates, incomeReferenceYear } })
            }
          />
          <NumberInput
            name="assetReferenceYear"
            label="자산 기준연도"
            unit="년"
            min={2020}
            max={thisYear}
            value={dates?.assetReferenceYear}
            onChange={(assetReferenceYear) =>
              setDraft({ ...draft, factConfirmationDates: { ...dates, assetReferenceYear } })
            }
          />
        </>
      )}
      {error && (
        <ErrorFeedback message={error}>
          {conflict && (
            <>
              <p>최신 정보를 불러오면 지금 입력한 내용은 사라집니다.</p>
              <button type="button" onClick={onReload}>
                최신 정보 불러오기
              </button>
            </>
          )}
        </ErrorFeedback>
      )}
      {!emptySpouse && (
        <div className="form-actions">
          <button className="button" type="submit" disabled={busy}>
            저장
          </button>
        </div>
      )}
      {asking && (
        <ConfirmDialog
          title="배우자 정보를 지울까요?"
          confirmLabel="배우자 정보 지우고 저장"
          onConfirm={send}
          onCancel={() => setAsking(false)}
        >
          <p>
            저장한 배우자의 청약통장, 소득, 당첨 이력과 배우자가 혼자 가진 주택이 지워지고 되돌릴 수
            없습니다. {source.jointHomes}
          </p>
        </ConfirmDialog>
      )}
    </form>
  );
}

type Props = Omit<EditorProps, 'base' | 'onReload'>;

/** 항목 하나만 고쳐도 서버에는 답변 전체를 보냅니다. 그래서 열 때마다 최신 정보를 먼저 불러옵니다. */
export function SectionForm(props: Props) {
  const { data, dataUpdatedAt, error, isFetching, refetch } = useQuery(props.source.query());
  if (isFetching) {
    return (
      <>
        <p role="status">저장한 정보를 불러오고 있습니다.</p>
        <LoadingRows />
      </>
    );
  }
  if (!data) {
    return (
      <ErrorFeedback message={errorMessage(error, {}, '저장한 정보를 불러오지 못했습니다.')}>
        <button type="button" onClick={() => void refetch()}>
          다시 조회
        </button>
      </ErrorFeedback>
    );
  }
  // 다시 불러오면 받은 정보로 입력을 새로 시작합니다. 응답이 빠르면 조회 중 화면을 거치지 않을 수 있습니다.
  return <Editor key={dataUpdatedAt} {...props} base={data} onReload={() => void refetch()} />;
}
