import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { commonErrorMessage, isNotImplemented, statusOf } from '../../shared/api/errors';
import { noticeListQuery, type Region } from '../../shared/api/queries';
import type { AnnouncementPage } from '../../shared/api/types';
import { inspection } from '../../shared/inspection/port';

export type NoticeList =
  | { source: 'loading' | 'unimplemented' | 'restricted' }
  | { source: 'error'; message?: string }
  | { source: 'backend'; notices: AnnouncementPage };

/** 서버 목록의 상태입니다. 미구현(501)이나 장애를 예시 공고로 대신하지 않습니다. */
export function useNoticeList(region: Region | undefined) {
  const [target, setTarget] = useState({ region, page: 0, attempt: 0 });
  const { data, error } = useQuery(noticeListQuery(target));

  const list: NoticeList = data
    ? { source: 'backend', notices: data }
    : !error
      ? { source: 'loading' }
      : isNotImplemented(error)
        ? { source: 'unimplemented' }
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
        : source === 'unimplemented'
          ? '백엔드 목록 API가 아직 미구현이라 미구현 안내를 표시했습니다.'
          : '공고 목록을 불러오지 못해 오류 상태를 표시했습니다.',
    );
  }, [source, target]);

  return {
    list,
    page: target.page,
    /** 마지막으로 요청한 시·도입니다. 응답을 기다리는 중에도 바뀐 값을 알려 줍니다. */
    region: target.region,
    load: (page: number, nextRegion: Region | undefined) =>
      setTarget(({ attempt }) => ({ region: nextRegion, page, attempt: attempt + 1 })),
  };
}
