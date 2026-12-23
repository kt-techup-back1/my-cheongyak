import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { commonErrorMessage, isNotImplemented, statusOf } from '../../shared/api/errors';
import { noticeListQuery, type Region } from '../../shared/api/queries';
import type { AnnouncementPage } from '../../shared/api/types';
import { inspection } from '../../shared/inspection/port';

export type NoticeList =
  | { source: 'loading' | 'example' | 'restricted' }
  | { source: 'error'; message?: string }
  | { source: 'backend'; notices: AnnouncementPage; region?: Region };

/** 서버 목록의 상태입니다. 예시 공고는 서버가 미구현(501)이라고 답했을 때만 보여줍니다. */
export function useNoticeList(region: Region | undefined) {
  const [target, setTarget] = useState({ region, page: 0, attempt: 0 });
  const { data, error } = useQuery(noticeListQuery(target));

  const list: NoticeList = data
    ? { source: 'backend', notices: data, region: target.region }
    : !error
      ? { source: 'loading' }
      : isNotImplemented(error)
        ? { source: 'example' }
        : statusOf(error) === 403
          ? { source: 'restricted' }
          : { source: 'error', message: commonErrorMessage(error) };

  const { source } = list;
  useEffect(() => {
    if (source === 'loading') return;
    inspection.result(
      'list',
      source === 'backend'
        ? '백엔드 목록 응답을 공고 탐색에 표시했습니다.'
        : source === 'example'
          ? '백엔드 목록 API가 아직 미구현이라 예시 목록을 표시했습니다.'
          : '공고 목록을 불러오지 못해 오류 상태를 표시했습니다.',
    );
  }, [source, target]);

  return {
    list,
    page: target.page,
    load: (page: number, nextRegion: Region | undefined) =>
      setTarget(({ attempt }) => ({ region: nextRegion, page, attempt: attempt + 1 })),
  };
}
