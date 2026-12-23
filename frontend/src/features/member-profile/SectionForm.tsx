import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { request } from '../../shared/api/client';
import { ApiError, errorMessage } from '../../shared/api/errors';
import { profileQuery } from '../../shared/api/queries';
import type { Profile } from '../../shared/api/types';
import { useAction } from '../../shared/lib/use-action';
import { ConfirmDialog } from '../../shared/ui/ConfirmDialog';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { NumberInput } from './inputs';
import {
  confirmationGroups,
  endsPartner,
  missingForConfirmation,
  profileProblem,
  todayInSeoul,
  toRequest,
  type ConfirmationGroup,
} from './model';
import { sectionFields } from './section-fields';
import type { ProfileSection } from './sections';

const groupOf: Partial<Record<ProfileSection, ConfirmationGroup>> = {
  basic: 'subscription',
  household: 'household',
  housing: 'housing',
  income: 'income',
};

const saveError = (error: unknown) =>
  errorMessage(error, {
    400: '입력값을 확인해 주세요. 날짜와 혼인 상태가 서로 맞는지, 가족 정보를 저장할 수 없는 환경은 아닌지 확인이 필요합니다.',
    409: '다른 곳에서 먼저 바뀌었습니다. 입력한 내용은 저장하지 않았습니다.',
  });

/**
 * 서버는 확인일이 이전과 같으면 새로 확인한 것으로 보지 않고 비웁니다. 같은 날 고쳐서 다시 확인했다면
 * 바뀐 답변이 저장된 뒤 확인일만 한 번 더 보냅니다.
 */
async function save(base: Profile, draft: Profile, group: ConfirmationGroup | undefined) {
  const saved = await request('replaceProfile', { body: toRequest(base, draft) });
  const wanted = draft.factConfirmationDates;
  if (!group || !wanted) return;
  const name = confirmationGroups[group];
  if (saved.factConfirmationDates?.[name] === wanted[name]) return;
  await request('replaceProfile', {
    body: toRequest(saved, { ...saved, factConfirmationDates: wanted }),
  });
}

interface EditorProps {
  base: Profile;
  section: ProfileSection;
  question: string | null;
  onSaved: () => void;
  onReload: () => void;
}

function Editor({ base, section, question, onSaved, onReload }: EditorProps) {
  const [draft, setDraft] = useState(base);
  const [confirmed, setConfirmed] = useState(false);
  const [asking, setAsking] = useState(false);
  const [conflict, setConflict] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const { busy, error, setError, run } = useAction((reason) => {
    setConflict(reason instanceof ApiError && reason.code === 'STATE_CONFLICT');
    return saveError(reason);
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
      await save(base, next, confirmed ? group : undefined);
      onSaved();
    });
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    const problem = profileProblem(draft);
    const missing = confirmed && group ? missingForConfirmation(group, draft) : [];
    if (problem || missing.length) {
      setError(problem ?? `확인일을 남기려면 다음 항목에 답해 주세요: ${missing.join(', ')}`);
      return;
    }
    if (endsPartner(base, draft)) setAsking(true);
    else send();
  }

  return (
    <form ref={form} aria-busy={busy || undefined} onSubmit={submit}>
      <Fields profile={draft} onChange={setDraft} />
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
      <div className="form-actions">
        <button className="button" type="submit" disabled={busy}>
          저장
        </button>
      </div>
      {asking && (
        <ConfirmDialog
          title="배우자 정보를 지울까요?"
          confirmLabel="배우자 정보 지우고 저장"
          onConfirm={send}
          onCancel={() => setAsking(false)}
        >
          <p>
            저장한 배우자의 청약통장, 소득, 당첨 이력과 배우자가 혼자 가진 주택이 지워지고 되돌릴 수
            없습니다. 함께 가진 주택은 소유 관계를 다시 확인할 때까지 보관합니다.
          </p>
        </ConfirmDialog>
      )}
    </form>
  );
}

type Props = Omit<EditorProps, 'base' | 'onReload'>;

/** 항목 하나만 고쳐도 서버에는 프로필 전체를 보냅니다. 그래서 열 때마다 최신 정보를 먼저 불러옵니다. */
export function SectionForm(props: Props) {
  const { data, dataUpdatedAt, error, isFetching, refetch } = useQuery(profileQuery());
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
