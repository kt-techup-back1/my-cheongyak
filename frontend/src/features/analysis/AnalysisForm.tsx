import { useQuery } from '@tanstack/react-query';
import { useEffect, useMemo, useState, type FormEvent } from 'react';
import { request } from '../../shared/api/client';
import { commonErrorMessage, isMissingDraft, statusOf } from '../../shared/api/errors';
import type { AnnouncementDetail, Profile } from '../../shared/api/types';
import { supplyName } from '../../shared/domain/labels';
import { inspection } from '../../shared/inspection/port';
import { UNKNOWN } from '../../shared/lib/format';
import { ErrorFeedback, LoadingRows } from '../../shared/ui/Feedback';
import { ProfileLink } from '../../shared/ui/Links';
import { EligibilityReport } from './EligibilityReport';

export interface AnalysisSelection {
  supplyId: string;
  /** 빈 문자열은 "선택 안 함"입니다. */
  modelId: string;
  applicant: Applicant;
}
export type Applicant = 'SELF' | 'SPOUSE';

function eligibilityError(error: unknown): string {
  const common = commonErrorMessage(error);
  if (common) return common;
  if (isMissingDraft(error)) return '저장한 답변이 없거나 만료됐습니다.';
  switch (statusOf(error)) {
    case 404:
      return '선택한 공급 유형·주택형을 찾을 수 없습니다.';
    case 401:
      return '로그인이 끝났습니다. 다시 로그인한 뒤 분석해 주세요.';
    case 403:
      return '서버가 현재 출처의 분석 요청을 허용하지 않습니다.';
    default:
      return '분석하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
  }
}

function modelsFor(notice: AnnouncementDetail, supplyId: string) {
  return [
    ...notice.complexes.flatMap(({ housingModels }) => housingModels ?? []),
    ...(notice.unassignedHousingModels ?? []),
  ].filter(({ supplyQuantities }) =>
    supplyQuantities?.some((quantity) => quantity.supplyId === supplyId),
  );
}

/** 원하는 주택형이 이 공급에 없으면 첫 주택형을 고릅니다. */
function pickModel(notice: AnnouncementDetail, supplyId: string, preferred?: string): string {
  const models = modelsFor(notice, supplyId);
  if (preferred === '' || models.some(({ id }) => id === preferred)) return preferred ?? '';
  return models[0]?.id ?? '';
}

function initialSelection(
  notice: AnnouncementDetail,
  supplyId: string | undefined,
  modelId: string | undefined,
  applicant: Applicant,
): AnalysisSelection & { requested: boolean } {
  const { supplies } = notice;
  const requested = supplies.some(({ id }) => id === supplyId);
  const supply = requested
    ? supplyId
    : (supplies.find(({ type }) => type === 'GENERAL') ?? supplies[0])?.id;
  const chosen = supply ?? '';
  // 주소에 공급만 있으면 "선택 안 함"을 고른 상태입니다.
  return {
    supplyId: chosen,
    modelId: pickModel(notice, chosen, requested ? (modelId ?? '') : undefined),
    applicant,
    requested,
  };
}

interface Props {
  notice: AnnouncementDetail;
  supplyId: string | undefined;
  modelId: string | undefined;
  applicant: Applicant;
  /** 저장한 답변입니다. 조회하지 못했으면 비어 있습니다. */
  profile: Profile;
  /** 지금 답할 수 있는 항목입니다. */
  sections: readonly string[];
  /** 로그인하지 않고 저장한 답변입니다. */
  guest: boolean;
  /** 저장한 답변에서 배우자 명의도 비교하기로 했습니다. */
  comparesPartner: boolean;
  /** 선택을 주소에 남겨, 답변을 고치고 돌아오거나 새로고침해도 같은 조합을 봅니다. */
  onSelect: (selection: AnalysisSelection) => void;
}

export function AnalysisForm({
  notice,
  supplyId,
  modelId,
  applicant,
  profile,
  sections,
  guest,
  comparesPartner,
  onSelect,
}: Props) {
  const [{ requested, ...initial }] = useState(() =>
    initialSelection(notice, supplyId, modelId, applicant),
  );
  const [selection, setSelection] = useState<AnalysisSelection>(initial);
  // 0이면 아직 분석을 요청하지 않은 상태입니다. 주소에 공급이 있으면 바로 분석합니다.
  const [attempt, setAttempt] = useState(requested ? 1 : 0);
  const models = useMemo(() => modelsFor(notice, selection.supplyId), [notice, selection.supplyId]);

  const { data, error, isFetching } = useQuery({
    queryKey: ['eligibility', notice.id, selection, attempt],
    enabled: attempt > 0,
    queryFn: async ({ signal }) => {
      const result = await request('eligibility', {
        params: { announcementId: notice.id, supplyId: selection.supplyId },
        // 생략하면 본인 명의입니다.
        query: {
          housingModelId: selection.modelId || undefined,
          applicant: selection.applicant === 'SPOUSE' ? 'SPOUSE' : undefined,
        },
        signal,
      });
      if (!Array.isArray(result?.checks)) throw new Error('분석 응답 형식이 다릅니다.');
      return result;
    },
  });
  const message = error ? eligibilityError(error) : undefined;

  useEffect(() => {
    if (data) inspection.result('eligibility', '조건별 판정과 근거를 표시했습니다.');
    else if (message) inspection.result('eligibility', message);
  }, [data, message]);
  useEffect(() => {
    if (requested) onSelect(initial);
    // 처음 들어온 주소의 주택형이 이 공고에 없을 때 실제 선택으로 고칩니다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  function select(next: AnalysisSelection) {
    setSelection(next);
    setAttempt(0);
    onSelect(next);
  }
  function submit(event: FormEvent) {
    event.preventDefault();
    setAttempt((count) => count + 1);
    onSelect(selection);
  }

  return (
    <>
      <p className="analysis-notice">{notice.title}</p>
      <section className="form-panel">
        <form id="eligibility-form" onSubmit={submit}>
          <label>
            공급 유형{' '}
            <select
              name="supply"
              value={selection.supplyId}
              onChange={({ target }) =>
                select({
                  ...selection,
                  supplyId: target.value,
                  modelId: pickModel(notice, target.value, selection.modelId),
                })
              }
            >
              {notice.supplies.map(({ id, type }) => (
                <option key={id} value={id}>
                  {supplyName(type)}
                </option>
              ))}
            </select>
          </label>
          <label>
            주택형{' '}
            <select
              name="model"
              value={selection.modelId}
              onChange={({ target }) => select({ ...selection, modelId: target.value })}
            >
              <option value="">선택 안 함</option>
              {models.map(({ id, name }) => (
                <option key={id} value={id}>
                  {name ?? UNKNOWN}
                </option>
              ))}
            </select>
          </label>
          {comparesPartner && (
            <label>
              신청 명의{' '}
              <select
                name="applicant"
                value={selection.applicant}
                onChange={({ target }) =>
                  select({ ...selection, applicant: target.value as Applicant })
                }
              >
                <option value="SELF">본인</option>
                <option value="SPOUSE">배우자</option>
              </select>
            </label>
          )}
          <p className="analysis-hint">청약통장 조건은 주택형을 선택해야 확인합니다.</p>
          <div className="form-actions">
            <button className="button" type="submit" disabled={isFetching}>
              자격 분석하기
            </button>
            <ProfileLink>답변 수정</ProfileLink>
          </div>
        </form>
      </section>
      <section
        id="eligibility-result"
        className="analysis-result"
        aria-label="분석 결과"
        aria-live="polite"
        aria-busy={isFetching || undefined}
      >
        {isFetching && (
          <>
            <p>분석하고 있습니다.</p>
            <LoadingRows />
          </>
        )}
        {data && (
          <EligibilityReport
            result={data}
            modelSelected={selection.modelId !== ''}
            profile={profile}
            sections={sections}
            guest={guest}
          />
        )}
        {message && (
          <ErrorFeedback message={message}>
            {isMissingDraft(error) && <ProfileLink>청약 정보 입력하기</ProfileLink>}
          </ErrorFeedback>
        )}
      </section>
    </>
  );
}
