import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { noticeListQuery, type Region } from '../../shared/api/queries';
import { inspection } from '../../shared/inspection/port';
import { listState } from './list-state';

/** 로그인도 답변도 없는 방문자가 보는 공개 목록입니다. */
export function useNoticeList(region: Region | undefined, enabled: boolean) {
  const [target, setTarget] = useState({ region, page: 0, attempt: 0 });
  // 맞춤 결과를 보는 동안 바꾼 지역을 공개 목록으로 돌아왔을 때 이어 씁니다.
  if (!enabled && target.region !== region) setTarget({ region, page: 0, attempt: 0 });
  const { data, error } = useQuery({ ...noticeListQuery(target), enabled });
  const list = listState(data, error);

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
