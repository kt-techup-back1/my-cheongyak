import { useEffect, useState } from 'react';
import { request } from '../../shared/api/client';
import { isMissingDraft, statusOf } from '../../shared/api/errors';
import type { AnnouncementPage } from '../../shared/api/types';
import { isDraftEnabled } from '../../shared/config/runtime';
import { classifyNotices, type NoticeEligibility } from './classify-notices';
import { useAuth } from '../../shared/auth/AuthProvider';
import { useNoticeSearch } from './search';

interface Classification {
  source: AnnouncementPage;
  /** cookie-blocked: 방금 저장했는데도 쿠키가 남지 않은 접속 환경입니다. */
  state: 'none' | 'cookie-blocked' | 'loading' | 'ready';
  byId: ReadonlyMap<string, NoticeEligibility>;
}

/** 저장한 답변이 있으면 지금 보이는 목록을 공고별로 분석합니다. 목록이 바뀌면 처음부터 다시 합니다. */
export function useNoticeEligibility(notices: AnnouncementPage | undefined) {
  const { search, update, takeDraftSaved } = useNoticeSearch();
  const { status } = useAuth();
  const [classification, setClassification] = useState<Classification | null>(null);

  useEffect(() => {
    if (!notices || !isDraftEnabled() || status === 'restoring') return;
    const controller = new AbortController();
    const { signal } = controller;
    const publish = (state: Classification['state'], byId: Classification['byId'] = new Map()) => {
      if (!signal.aborted) setClassification({ source: notices, state, byId });
    };

    /** 회원은 계정에 저장한 정보로, 비회원은 임시 답변으로 분석합니다. */
    async function hasAnswers() {
      if (status !== 'signedIn') {
        await request('draft', { signal });
        return true;
      }
      return (await request('profile', { signal })).revision != null;
    }

    async function classify(source: AnnouncementPage) {
      try {
        if (!(await hasAnswers())) {
          publish('none');
          return;
        }
      } catch (error) {
        if (signal.aborted) return;
        publish(takeDraftSaved() && statusOf(error) === 404 ? 'cookie-blocked' : 'none');
        return;
      }
      takeDraftSaved();
      let byId: Classification['byId'] = new Map();
      publish('loading', byId);
      try {
        await classifyNotices(source.items, signal, (id, eligibility) => {
          byId = new Map(byId).set(id, eligibility);
          publish('loading', byId);
        });
        publish('ready', byId);
      } catch (error) {
        if (signal.aborted) return;
        if (!isMissingDraft(error)) throw error;
        publish('none');
      }
    }
    void classify(notices);
    return () => controller.abort();
  }, [notices, takeDraftSaved, status]);

  const current = classification && classification.source === notices ? classification : null;
  const active = current?.state === 'loading' || current?.state === 'ready';

  // 분류할 답변이 없으면 후보·제외 탭이 사라지므로 전체로 돌아갑니다.
  const unavailable = current !== null && !active;
  const classifiedGroup = search.group === 'candidate' || search.group === 'excluded';
  useEffect(() => {
    if (unavailable && classifiedGroup) update({ group: 'all' });
  }, [unavailable, classifiedGroup, update]);

  return { state: current?.state ?? ('idle' as const), byId: active ? current.byId : null };
}
