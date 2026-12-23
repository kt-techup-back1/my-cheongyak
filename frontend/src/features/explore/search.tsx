import { createContext, use, useCallback, useMemo, useRef, useState, type ReactNode } from 'react';

export type NoticeGroup = 'all' | 'candidate' | 'excluded' | 'closed';
export type NoticeOrder = 'sample' | 'deadline' | 'name';
export type NoticeView = 'list' | 'map';

export interface NoticeFilters {
  query: string;
  region: string[];
  kind: string[];
  housing: string[];
  supply: string[];
  minimumAreaM2: number | null;
  day: string;
  group: NoticeGroup;
}

export interface NoticeSearch extends NoticeFilters {
  view: NoticeView;
  order: NoticeOrder;
}

const noFilters: NoticeFilters = {
  query: '',
  region: [],
  kind: [],
  housing: [],
  supply: [],
  minimumAreaM2: null,
  day: '',
  group: 'all',
};

interface NoticeSearchStore {
  search: NoticeSearch;
  update: (change: Partial<NoticeSearch>) => void;
  /** 필터만 비웁니다. 보기 방식과 정렬은 유지합니다. */
  resetFilters: (change?: Partial<NoticeFilters>) => void;
  /** 방금 답변을 저장했다고 표시합니다. 다음 목록 조회가 한 번만 읽습니다. */
  markDraftSaved: () => void;
  takeDraftSaved: () => boolean;
}

const NoticeSearchContext = createContext<NoticeSearchStore | null>(null);

/** 다른 화면에 다녀와도 검색 조건을 유지합니다. 새로고침하면 처음 상태로 돌아갑니다. */
export function NoticeSearchProvider({ children }: { children: ReactNode }) {
  const [search, setSearch] = useState<NoticeSearch>({
    ...noFilters,
    view: 'map',
    order: 'sample',
  });
  const draftSaved = useRef(false);

  const update = useCallback(
    (change: Partial<NoticeSearch>) => setSearch((current) => ({ ...current, ...change })),
    [],
  );
  const resetFilters = useCallback(
    (change?: Partial<NoticeFilters>) => update({ ...noFilters, ...change }),
    [update],
  );
  const markDraftSaved = useCallback(() => {
    draftSaved.current = true;
  }, []);
  const takeDraftSaved = useCallback(() => {
    const saved = draftSaved.current;
    draftSaved.current = false;
    return saved;
  }, []);

  const store = useMemo(
    () => ({ search, update, resetFilters, markDraftSaved, takeDraftSaved }),
    [search, update, resetFilters, markDraftSaved, takeDraftSaved],
  );
  return <NoticeSearchContext value={store}>{children}</NoticeSearchContext>;
}

export function useNoticeSearch(): NoticeSearchStore {
  const store = use(NoticeSearchContext);
  if (!store) throw new Error('NoticeSearchProvider 안에서 사용하세요.');
  return store;
}
