import { useCallback, useEffect, useRef, useState } from 'react';
import { request } from '../../shared/api/client';
import { commonErrorMessage, statusOf } from '../../shared/api/errors';
import type { GuestAnswers, GuestDraft } from '../../shared/api/types';
import { inspection } from '../../shared/inspection/port';

export interface DraftMessage {
  text: string;
  tone?: 'success' | 'error';
  /** 입력한 날짜의 오류입니다. 저장·철회 요청의 실패 안내와 달리 고치고 넘어가면 지웁니다. */
  kind?: 'date';
}

interface Options {
  onRestored: (draft: GuestDraft) => void;
  onRemoved: () => void;
  onStored: () => void;
}

type Action = 'draft' | 'save' | 'replace' | 'remove';

function failureMessage(action: Action, error: unknown): string {
  const common = commonErrorMessage(error);
  if (common) return common;
  switch (statusOf(error)) {
    case 400:
      return '입력값을 확인해 주세요.';
    case 403:
      return '서버가 현재 출처의 요청을 허용하지 않습니다.';
    case 404:
      return action === 'replace'
        ? '저장 기간이 지났거나 답변이 삭제됐습니다. 임시 저장을 다시 눌러 주세요.'
        : '현재 브라우저에 복원할 답변이 없습니다.';
    case 409:
      return '이미 저장된 답변이 있습니다. 복원 버튼을 사용해 주세요.';
    default:
      return '요청을 완료하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
  }
}

function assertDraft(draft: GuestDraft | undefined): asserts draft is GuestDraft {
  if (!draft?.answers || typeof draft.expiresAt !== 'string') throw new Error('응답 형식 오류');
}

/** 비회원 답변의 조회·저장·삭제를 한 번에 하나씩만 보냅니다. */
export function useDraftRequests(options: Options) {
  const [message, setMessage] = useState<DraftMessage>({ text: '' });
  const [busy, setBusy] = useState(false);
  const running = useRef<AbortController>(null);
  /** 저장된 답변입니다. 있다고 확인하면 다음 저장은 수정(PUT)으로 보냅니다. */
  const stored = useRef<GuestAnswers>(undefined);
  const [unbornStored, setUnbornStored] = useState(false);
  const latest = useRef(options);
  useEffect(() => {
    latest.current = options;
  });
  useEffect(
    () => () => {
      running.current?.abort();
      running.current = null;
    },
    [],
  );

  const remember = useCallback((answers: GuestAnswers | undefined) => {
    stored.current = answers;
    setUnbornStored(answers?.unbornChildCount != null);
  }, []);

  const run = useCallback(
    async (action: Action, { body, quiet }: { body?: GuestAnswers; quiet?: boolean } = {}) => {
      if (running.current) return;
      const controller = new AbortController();
      const { signal } = controller;
      running.current = controller;
      setBusy(true);
      setMessage({ text: quiet ? '' : '서버에 요청하고 있습니다.' });
      try {
        if (action === 'remove') {
          await request('remove', { signal });
          if (signal.aborted) return;
          remember(undefined);
          latest.current.onRemoved();
          setMessage({ text: '저장한 답변을 삭제했습니다.', tone: 'success' });
          inspection.result('remove', '저장한 답변과 브라우저 쿠키를 삭제했습니다.');
          return;
        }
        const draft =
          action === 'draft'
            ? await request('draft', { signal })
            : await request(action, { body, signal });
        if (signal.aborted) return;
        assertDraft(draft);
        remember(draft.answers);
        const restored = action === 'draft';
        if (restored) latest.current.onRestored(draft);
        const summary = restored
          ? '저장한 답변을 복원했습니다. 고친 뒤 임시 저장하면 바뀝니다.'
          : '저장했습니다.';
        const expiresAt = new Date(draft.expiresAt).toLocaleString('ko-KR');
        setMessage({ text: `${summary} 만료 시각 ${expiresAt}`, tone: 'success' });
        if (restored) {
          inspection.result('draft', '저장된 답변을 입력 폼에 채우고 만료 시각을 표시했습니다.');
        } else {
          latest.current.onStored();
        }
      } catch (error) {
        if (signal.aborted) return;
        const missing = statusOf(error) === 404;
        if (quiet && missing) {
          setMessage({ text: '' });
          return;
        }
        if (action === 'replace' && missing) remember(undefined);
        const text = failureMessage(action, error);
        setMessage({ text, tone: 'error' });
        inspection.result(action, text);
      } finally {
        if (running.current === controller) {
          running.current = null;
          setBusy(false);
        }
      }
    },
    [remember],
  );

  /** 저장된 답변에서 태아 수만 바로 지웁니다. 고치던 다른 답은 보내지 않습니다. */
  const withdrawUnborn = useCallback(async () => {
    if (running.current || !stored.current) return undefined;
    const controller = new AbortController();
    const { signal } = controller;
    running.current = controller;
    setBusy(true);
    setMessage({ text: '' });
    const body = { ...stored.current };
    delete body.unbornChildCount;
    try {
      const draft = await request('replace', { body, signal });
      if (signal.aborted) return undefined;
      assertDraft(draft);
      remember(draft.answers);
      return '동의를 철회하고 저장된 태아 수를 지웠습니다.';
    } catch (error) {
      if (signal.aborted) return undefined;
      if (statusOf(error) === 404) {
        remember(undefined);
        return '저장된 답변이 이미 지워졌습니다.';
      }
      setMessage({ text: failureMessage('replace', error), tone: 'error' });
      return undefined;
    } finally {
      if (running.current === controller) {
        running.current = null;
        setBusy(false);
      }
    }
  }, [remember]);

  const restore = useCallback((quiet = false) => run('draft', { quiet }), [run]);
  const store = useCallback(
    (body: GuestAnswers) => run(stored.current ? 'replace' : 'save', { body }),
    [run],
  );
  const remove = useCallback(() => run('remove'), [run]);
  const storedAnswers = useCallback(() => stored.current ?? {}, []);
  return {
    message,
    setMessage,
    busy,
    unbornStored,
    storedAnswers,
    restore,
    store,
    remove,
    withdrawUnborn,
  };
}
