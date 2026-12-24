import { request } from '../../shared/api/client';
import { isMissingDraft } from '../../shared/api/errors';
import type {
  AnnouncementSummary,
  ConditionCheck,
  EligibilityResult,
} from '../../shared/api/types';
import { priorityName } from '../../shared/domain/labels';

export interface NoticeEligibility {
  bucket: 'candidate' | 'excluded' | 'review';
  label: string;
  priority?: string;
  supplyId?: string;
}

const CONCURRENCY = 4;
const notRequired: ConditionCheck['scope'][] = ['REGIONAL_PRIORITY', 'RANK', 'SCORE'];

/**
 * 서버가 판정한 조건 수만 세어 묶습니다. 화면에서 자격을 새로 판단하지 않습니다.
 * 지역 우선순위·순위·가점은 미충족이어도 신청할 수 있으므로 세지 않습니다(청약 규칙 문서).
 */
export function summarizeEligibility(
  result: EligibilityResult,
): Pick<NoticeEligibility, 'bucket' | 'label' | 'priority'> {
  const checks = result.checks.filter(({ scope }) => !notRequired.includes(scope));
  const count = (status: string) => checks.filter((check) => check.status === status).length;
  const met = count('MET');
  const notMet = count('NOT_MET');
  const priority =
    result.priorityGroup && result.priorityGroup !== 'UNKNOWN'
      ? priorityName(result.priorityGroup)
      : undefined;
  if (result.status === 'MET') return { bucket: 'candidate', label: '신청 자격 충족', priority };
  if (notMet > 0) return { bucket: 'excluded', label: `미충족 ${notMet}건`, priority };
  if (met > 0) return { bucket: 'candidate', label: `충족 ${met}건 · 확인 필요`, priority };
  return {
    bucket: 'review',
    label: result.reason === 'NOTICE_CANCELED' ? '공고 취소' : '추가 확인 필요',
    priority,
  };
}

async function analyze(id: string, signal: AbortSignal): Promise<NoticeEligibility> {
  try {
    const { supplies } = await request('detail', { params: { announcementId: id }, signal });
    const supply = supplies.find(({ type }) => type === 'GENERAL') ?? supplies[0];
    if (!supply) return { bucket: 'review', label: '공급 정보 없음' };
    const result = await request('eligibility', {
      params: { announcementId: id, supplyId: supply.id },
      signal,
    });
    return { ...summarizeEligibility(result), supplyId: supply.id };
  } catch (error) {
    if (signal.aborted || isMissingDraft(error)) throw error;
    return { bucket: 'review', label: '분석 실패' };
  }
}

/** 한 페이지의 공고를 네 건씩 분석하고, 끝나는 대로 알립니다. 답변이 사라지면 멈추고 오류를 던집니다. */
export async function classifyNotices(
  items: AnnouncementSummary[],
  signal: AbortSignal,
  onResult: (id: string, eligibility: NoticeEligibility) => void,
): Promise<void> {
  const stop = new AbortController();
  const current = AbortSignal.any([signal, stop.signal]);
  const queue = [...items];
  const worker = async () => {
    for (let item = queue.shift(); item; item = queue.shift()) {
      const eligibility = await analyze(item.id, current);
      current.throwIfAborted();
      onResult(item.id, eligibility);
    }
  };
  try {
    await Promise.all(Array.from({ length: Math.min(CONCURRENCY, items.length) }, worker));
  } finally {
    stop.abort();
  }
}
