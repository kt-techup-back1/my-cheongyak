import { useQuery } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { fetchRecommendations } from '../../shared/api/queries';
import type { SessionStatus } from '../../shared/auth/AuthProvider';
import { inspection } from '../../shared/inspection/port';
import { listState } from './list-state';
import { recommendationFilter } from './recommendation-filter';
import type { NoticeSearch } from './search';
import { leavePersonal } from './useExploreSource';

const PAGE_SIZE = 20;
/** 요청 한도(1분 20회)를 글자마다 쓰지 않도록, 입력을 멈춘 뒤에 찾습니다. */
const TYPING_PAUSE_MS = 600;

/** 맞춤 추천으로 전체 공고를 거른 한 쪽입니다. 개인 결과이므로 화면을 떠나면 버립니다(providers.tsx). */
export function useRecommendations(search: NoticeSearch, status: SessionStatus, enabled: boolean) {
  const [keyword, setKeyword] = useState(search.query);
  // 공개 목록을 보는 동안 바뀐 검색어는 기다리지 않고 이어 씁니다.
  if (!enabled && keyword !== search.query) setKeyword(search.query);
  const typing = enabled && keyword.trim() !== search.query.trim();
  useEffect(() => {
    if (!typing) return;
    const timer = setTimeout(() => setKeyword(search.query), TYPING_PAUSE_MS);
    return () => clearTimeout(timer);
  }, [typing, search.query]);

  const filter = recommendationFilter(search, keyword);
  // 조건이 바뀌면 이전 쪽 번호를 버리고 첫 쪽부터 봅니다.
  const condition = JSON.stringify(filter);
  const [paging, setPaging] = useState({ condition, page: 0 });
  const page = paging.condition === condition ? paging.page : 0;

  const { data, error, isFetching, refetch } = useQuery({
    queryKey: ['recommendations', status, filter, page],
    enabled,
    queryFn: async ({ signal, client }) => {
      try {
        return await fetchRecommendations({ ...filter, page, size: PAGE_SIZE }, signal);
      } catch (failure) {
        if (!signal.aborted) leavePersonal(client, status, failure);
        throw failure;
      }
    },
  });
  const list = listState(data, isFetching ? null : error);

  const { source } = list;
  useEffect(() => {
    if (!enabled || source === 'loading') return;
    inspection.result(
      'recommendations',
      source === 'backend'
        ? '맞춤 추천 응답을 공고 탐색에 표시했습니다.'
        : '맞춤 추천을 불러오지 못해 이유를 표시했습니다.',
    );
  }, [enabled, source, condition, page]);

  return {
    list,
    page,
    keyword,
    typing,
    /** 입력을 멈추기를 기다리지 않고 바로 찾습니다. */
    searchNow: setKeyword,
    goTo: (next: number) => setPaging({ condition, page: next }),
    reload: () => void refetch(),
  };
}
