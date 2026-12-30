import { useEffect, useMemo, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { statusOf } from '../../shared/api/errors';
import type { Region } from '../../shared/api/queries';
import { regionName } from '../../shared/domain/labels';
import { inspection, useInspectionContext } from '../../shared/inspection/port';
import { countText } from '../../shared/lib/format';
import { LoadingRows } from '../../shared/ui/Feedback';
import { SingleDropdown } from '../../shared/ui/SingleDropdown';
import { filterNotices, keywordRegion, listRegion } from './filter-notices';
import { MatchResults } from './MatchResults';
import { NoticeFilterPanel } from './NoticeFilterPanel';
import { NoticeMap } from './NoticeMap';
import { NoticeResults } from './NoticeResults';
import { regionSummaryAllowed } from './region-summary';
import { RetryButton } from './RetryButton';
import {
  useNoticeSearch,
  type NoticeFilters,
  type NoticeGroup,
  type NoticeOrder,
  type NoticeView,
} from './search';
import { useExploreSource, type PublicReason } from './useExploreSource';
import { useHighlight } from './useHighlight';
import { useNoticeList } from './useNoticeList';
import { useRecommendations } from './useRecommendations';

/** 서비스 기획서 6-2절의 분류입니다. 전체를 뺀 탭은 맞춤 추천에서만 보입니다. */
const groups: [NoticeGroup, string][] = [
  ['all', '전체'],
  ['candidate', '후보'],
  ['excluded', '제외'],
  ['closed', '마감'],
];
const views: [NoticeView, string][] = [
  ['list', '목록'],
  ['map', '지도'],
];

const publicNotes = {
  loading: '공고 목록을 불러오고 있습니다.',
  unimplemented: '공고 목록은 아직 구현되지 않은 기능입니다.',
  error: '공고 목록을 불러오지 못했습니다.',
  restricted: '이 환경에서는 공고 목록을 열 수 없습니다.',
  backend:
    '실제 공고 · 시·도를 하나만 고르면 전체 공고에서 찾고, 공고명과 공급 방식은 지금 보는 페이지에서 골라 보여줍니다.',
};
const personalNotes = {
  loading: '내 청약 정보로 전체 공고를 분석하고 있습니다.',
  unimplemented: '맞춤 추천은 아직 구현되지 않은 기능입니다.',
  error: '맞춤 공고를 불러오지 못했습니다.',
  restricted: '이 환경에서는 맞춤 추천을 사용할 수 없습니다.',
  backend:
    '내 청약 정보 적용 중 · 전체 공고에서 찾습니다. 확인이 더 필요한 공고는 후보에 두고, 모든 신청 방법이 미충족인 공고만 제외에 둡니다.',
};
const reasonNotes: Partial<Record<PublicReason, string>> = {
  'cookie-blocked':
    '방금 저장했지만 현재 접속 주소(HTTP)에서는 보안 쿠키가 유지되지 않아 자격을 자동 적용하지 못했습니다.',
  expired: '저장한 답변이 없거나 만료되어 전체 공고를 보여줍니다.',
  'signed-out': '로그인이 끝나 전체 공고를 보여줍니다. 다시 로그인하면 맞춤 결과를 볼 수 있습니다.',
  unchecked: '저장한 답변을 확인하지 못해 전체 공고를 보여줍니다. 잠시 뒤 새로고침해 주세요.',
  restricted: '이 환경에서는 맞춤 추천을 사용할 수 없어 전체 공고를 보여줍니다.',
  unimplemented: '맞춤 추천은 아직 구현되지 않은 기능이라 전체 공고를 보여줍니다.',
};

function NoticeLookup() {
  const navigate = useNavigate();
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const id = event.currentTarget.elements.namedItem('id') as HTMLInputElement;
    void navigate(`/notice/${id.value.trim()}`);
  };
  return (
    <form id="lookup" className="lookup" onSubmit={submit}>
      <label>
        공고 번호{' '}
        <input
          name="id"
          inputMode="numeric"
          pattern="\s*[0-9]+\s*"
          required
          placeholder="예: 1024"
        />
      </label>
      <button>상세 조회</button>
    </form>
  );
}

export function NoticeExplorer() {
  const { search, update, resetFilters } = useNoticeSearch();
  const { status, source } = useExploreSource();
  const personal = source === 'personal';
  const checking = source === 'checking';
  // 비회원은 답변이 있는지 확인하는 동안 공개 목록도 함께 요청해 기다리는 시간을 줄입니다.
  const open = useNoticeList(
    listRegion(search),
    !personal && (!checking || status === 'signedOut'),
  );
  const matches = useRecommendations(search, status, personal);
  const viewSwitch = useRef<HTMLDivElement>(null);

  /** 지역이 마지막 요청과 달라졌으면 쓰던 쪽 번호가 맞지 않으므로 첫 쪽부터 찾습니다. */
  function reloadOpen() {
    const region = listRegion(search);
    open.load(region === open.region ? open.page : 0, region);
  }
  const reload = personal ? matches.reload : reloadOpen;
  useInspectionContext(
    ['detail', personal ? 'recommendations' : 'list', 'map'],
    personal ? { recommendations: reload } : { list: reload },
  );

  const list = personal ? matches.list : open.list;
  const listSource = checking ? 'loading' : list.source;
  const notices = !checking && list.source === 'backend' ? list.notices : undefined;
  const settled = listSource !== 'loading';
  // 지도의 지역 말풍선을 눌러 바꾼 목록은 지도에서 계속 봅니다.
  const keepMap = useRef(false);
  // 핀 위치는 목록을 본 뒤에 하나씩 찾으므로, 한쪽만 보이는 좁은 화면에서는 목록을 먼저 보여줍니다.
  useEffect(() => {
    if (settled && keepMap.current) {
      keepMap.current = false;
      return;
    }
    if (settled && viewSwitch.current && getComputedStyle(viewSwitch.current).display !== 'none') {
      update({ view: 'list' });
    }
  }, [settled, notices, update]);

  const openPage = open.list.source === 'backend' ? open.list.notices : undefined;
  const openNotices = useMemo(
    () => (openPage ? filterNotices(openPage.items, search) : []),
    [openPage, search],
  );
  const visibleNotices = personal ? notices?.items : openNotices;
  const { highlighted, handlers } = useHighlight(visibleNotices);
  const [pinned, setPinned] = useState<string>();

  /** 검색어만 바꾸면 입력을 멈춘 뒤에, 나머지 조건을 바꾸면 쓰던 검색어와 함께 바로 찾습니다. */
  function applyFilters(change: Partial<NoticeFilters>) {
    update(change);
    if (Object.keys(change).some((key) => key !== 'query')) {
      matches.searchNow(change.query ?? search.query);
    }
    if (!personal) reloadForRegion({ ...search, ...change });
  }
  function isOpenReloadable() {
    const { list } = open;
    // 요청 제한(429)이면 스스로 다시 보내지 않고 "목록 다시 조회"를 기다립니다.
    return (
      list.source === 'backend' ||
      list.source === 'loading' ||
      (list.source === 'error' && statusOf(list.error) !== 429)
    );
  }
  function reloadForRegion(next: Pick<NoticeFilters, 'region' | 'query'>) {
    const region = listRegion(next);
    if (isOpenReloadable() && region !== open.region) open.load(0, region);
  }
  function selectRegion(region: Region) {
    keepMap.current = region !== open.region;
    applyFilters({ region: [regionName[region]] });
  }
  const page = personal ? matches.page : open.page;
  const listKey = personal
    ? JSON.stringify([page, search.query, search.region, search.supply, search.group])
    : `${open.region}:${page}`;
  const goTo = (next: number) =>
    personal ? matches.goTo(next) : open.load(next, listRegion(search));

  function renderResults() {
    if (checking) return <LoadingRows />;
    switch (list.source) {
      case 'loading':
        return <LoadingRows />;
      case 'error':
        return (
          <div className="feedback" data-tone="error">
            <p>{list.message}</p>
            <RetryButton error={list.error} onRetry={reload} />
          </div>
        );
      case 'unimplemented':
      case 'restricted':
        return (
          <div className="feedback">
            <p>공고 번호를 알고 있다면 위의 상세 조회를 이용해 주세요.</p>
          </div>
        );
      case 'backend':
        return personal && matches.list.source === 'backend' ? (
          <MatchResults page={matches.list.notices} highlighted={highlighted ?? pinned} />
        ) : (
          <NoticeResults
            items={openNotices}
            total={list.notices.totalElements}
            pageCount={pageCount}
            highlighted={highlighted ?? pinned}
          />
        );
    }
  }

  function sourceNote() {
    if (checking) return publicNotes.loading;
    const note = personal
      ? personalNotes[listSource]
      : (listSource === 'backend' && reasonNotes[source]) || publicNotes[listSource];
    const keyword = personal ? matches.keyword : search.query;
    return listSource === 'backend' && keywordRegion(search, keyword)
      ? `${note} '${keyword.trim()}' 지역에서 찾았습니다.`
      : note;
  }

  const typing = personal && matches.typing;
  const count = typing
    ? '입력을 마치면 찾습니다.'
    : notices
      ? `조회된 공고 ${countText(notices.totalElements)}건 · 이 페이지 ${visibleNotices?.length ?? 0}건 표시`
      : '';
  const pageCount = notices ? Math.ceil(notices.totalElements / notices.size) : 0;
  const group = personal ? search.group : 'all';

  return (
    <section className="workspace" aria-labelledby="explore-title">
      <div className="workspace-heading">
        <div>
          <h2 id="explore-title">청약 공고</h2>
        </div>
        <NoticeLookup />
      </div>
      <p id="notice-source" className="notice-source" role="status">
        {sourceNote()}
      </p>
      <NoticeFilterPanel
        search={search}
        onChange={applyFilters}
        personal={personal}
        onSearch={matches.searchNow}
      />
      <div className="variant-controls">
        <div className="variant-tabs" role="group" aria-label="공고 분류">
          {groups.map(([value, label]) => (
            <button
              key={value}
              type="button"
              data-group={value}
              hidden={!personal && value !== 'all'}
              aria-pressed={value === group}
              onClick={() => applyFilters({ group: value })}
            >
              {label}
            </button>
          ))}
        </div>
        <button
          type="button"
          id="reset"
          onClick={() => {
            resetFilters();
            matches.searchNow('');
            if (!personal && isOpenReloadable() && (open.region !== undefined || open.page !== 0)) {
              open.load(0, undefined);
            }
          }}
        >
          조건 초기화
        </button>
      </div>
      <div ref={viewSwitch} className="view-switch" role="group" aria-label="검색 결과 보기">
        {views.map(([view, label]) => (
          <button
            key={view}
            type="button"
            aria-pressed={view === search.view}
            onClick={() => {
              update({ view });
              inspection.select(view);
              if (view === 'map') {
                inspection.result(
                  'map',
                  '지도 보기로 전환했습니다. 핀 위치는 공고 주소를 카카오맵에서 찾은 결과입니다.',
                  { local: true },
                );
              }
            }}
          >
            {label}
          </button>
        ))}
      </div>
      <div className="variant-results" data-view={search.view} {...handlers}>
        <NoticeMap
          notices={notices && visibleNotices}
          onSelect={setPinned}
          listKey={listKey}
          regionSummary={regionSummaryAllowed(source, search)}
          onRegionSelect={selectRegion}
          regionListKey={(region) => `${region}:0`}
        />
        <section className="variant-list" aria-label="공고 목록">
          <div className="variant-list-header">
            <p id="count" aria-live="polite">
              {count}
            </p>
            <SingleDropdown
              id="sort-order"
              title="정렬"
              value={personal ? 'server' : search.order}
              options={[
                { value: 'server', label: personal ? '맞춤 추천 순서' : '서버 기본 순서' },
                // 서버 목록에 접수 마감일이 없어 아직 고를 수 없습니다.
                { value: 'deadline', label: '접수 마감일순', disabled: true },
                // 추천은 전체 공고를 서버가 정렬하며, 계약에 다른 순서가 없습니다.
                { value: 'name', label: '이름순', disabled: personal },
              ]}
              onChange={(order) => update({ order: order as NoticeOrder })}
            />
          </div>
          <div id="results" aria-busy={listSource === 'loading' || typing}>
            {renderResults()}
          </div>
          <nav
            id="notice-pages"
            className="notice-pages"
            aria-label="공고 결과 페이지"
            hidden={pageCount < 2}
          >
            <button type="button" disabled={page === 0} onClick={() => goTo(page - 1)}>
              이전
            </button>
            <span>
              {page + 1} / {pageCount}
            </span>
            <button type="button" disabled={page + 1 >= pageCount} onClick={() => goTo(page + 1)}>
              다음
            </button>
          </nav>
        </section>
      </div>
    </section>
  );
}
