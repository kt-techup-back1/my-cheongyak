import { useEffect, useMemo, useRef, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { inspection, useInspectionContext } from '../../shared/inspection/port';
import { countText } from '../../shared/lib/format';
import { LoadingRows } from '../../shared/ui/Feedback';
import { SingleDropdown } from '../../shared/ui/SingleDropdown';
import { filterNotices, isClassified, serverRegion } from './filter-notices';
import { NoticeFilterPanel } from './NoticeFilterPanel';
import { NoticeMap } from './NoticeMap';
import { NoticeResults } from './NoticeResults';
import {
  useNoticeSearch,
  type NoticeFilters,
  type NoticeGroup,
  type NoticeOrder,
  type NoticeView,
} from './search';
import { useHighlight } from './useHighlight';
import { useNoticeEligibility } from './useNoticeEligibility';
import { useNoticeList } from './useNoticeList';

const groups: [NoticeGroup, string][] = [
  ['all', '전체'],
  ['candidate', '후보'],
  ['excluded', '제외'],
];
const views: [NoticeView, string][] = [
  ['list', '목록'],
  ['map', '지도'],
];

const sourceNotes = {
  loading: '공고 목록을 불러오고 있습니다.',
  unimplemented: '공고 목록은 아직 구현되지 않은 기능입니다.',
  error: '공고 목록을 불러오지 못했습니다.',
  restricted: '이 환경에서는 공고 목록을 열 수 없습니다.',
};
const backendNotes = {
  idle: '실제 공고 · 시·도를 하나만 고르면 전체 공고에서 찾고, 공고명과 공급 방식은 지금 보는 페이지에서 골라 보여줍니다.',
  none: '실제 공고 · 시·도를 하나만 고르면 전체 공고에서 찾고, 공고명과 공급 방식은 지금 보는 페이지에서 골라 보여줍니다.',
  loading: '내 청약 정보를 적용해 공고별 자격을 분석하고 있습니다...',
  ready:
    '내 청약 정보 적용 중 · 후보·제외 탭은 일반공급 기준입니다. 일반공급이 없는 공고는 첫 번째 공급 유형 기준입니다.',
  'cookie-blocked':
    '방금 저장했지만 현재 접속 주소(HTTP)에서는 보안 쿠키가 유지되지 않아 자격을 자동 적용하지 못했습니다.',
};

function NoticeLookup() {
  const navigate = useNavigate();
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const id = event.currentTarget.elements.namedItem('id') as HTMLInputElement;
    void navigate(`/notice/${id.value}`);
  };
  return (
    <form id="lookup" className="lookup" onSubmit={submit}>
      <label>
        공고 번호{' '}
        <input name="id" inputMode="numeric" pattern="[0-9]+" required placeholder="예: 1024" />
      </label>
      <button>상세 조회</button>
    </form>
  );
}

export function NoticeExplorer() {
  const { search, update, resetFilters } = useNoticeSearch();
  const { list, page, region: requestedRegion, load } = useNoticeList(serverRegion(search.region));
  const notices = list.source === 'backend' ? list.notices : undefined;
  const eligibility = useNoticeEligibility(notices);
  const viewSwitch = useRef<HTMLDivElement>(null);

  useInspectionContext(['detail', 'list', 'map'], {
    list: () => load(page, serverRegion(search.region)),
  });

  const settled = list.source !== 'loading';
  // 서버 목록에는 지도에 표시할 좌표가 없어, 한쪽만 보이는 좁은 화면에서는 목록을 먼저 보여줍니다.
  useEffect(() => {
    if (settled && viewSwitch.current && getComputedStyle(viewSwitch.current).display !== 'none') {
      update({ view: 'list' });
    }
  }, [settled, notices, update]);

  const visibleNotices = useMemo(
    () => (notices ? filterNotices(notices.items, search, eligibility.byId) : []),
    [notices, search, eligibility.byId],
  );
  const { highlighted, handlers } = useHighlight(visibleNotices);

  function applyFilters(change: Partial<NoticeFilters>) {
    update(change);
    reloadForRegion(change.region ?? search.region);
  }
  function reloadForRegion(labels: string[]) {
    const region = serverRegion(labels);
    const reloadable = list.source === 'backend' || list.source === 'loading';
    if (reloadable && region !== requestedRegion) load(0, region);
  }

  function renderResults() {
    switch (list.source) {
      case 'loading':
        return <LoadingRows />;
      case 'error':
        return (
          <div className="feedback" data-tone="error">
            <p>{list.message ?? '잠시 뒤 다시 시도해 주세요.'}</p>
            <button type="button" onClick={() => load(page, serverRegion(search.region))}>
              목록 다시 조회
            </button>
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
        return (
          <NoticeResults
            items={visibleNotices}
            highlighted={highlighted}
            eligibility={eligibility.byId}
            classifying={eligibility.state === 'loading' && isClassified(search.group)}
          />
        );
    }
  }

  const count =
    list.source === 'backend'
      ? `조회된 공고 ${countText(list.notices.totalElements)}건 · 이 페이지 ${visibleNotices.length}건 표시`
      : '';
  const pageCount = notices ? Math.ceil(notices.totalElements / notices.size) : 0;
  const isGroupHidden = (group: NoticeGroup) => isClassified(group) && !eligibility.byId;

  return (
    <section className="workspace" aria-labelledby="explore-title">
      <div className="workspace-heading">
        <div>
          <h2 id="explore-title">청약 공고</h2>
        </div>
        <NoticeLookup />
      </div>
      <p id="notice-source" className="notice-source" role="status">
        {list.source === 'backend' ? backendNotes[eligibility.state] : sourceNotes[list.source]}
      </p>
      <NoticeFilterPanel search={search} onChange={applyFilters} />
      <div className="variant-controls">
        <div className="variant-tabs" role="group" aria-label="공고 분류">
          {groups.map(([group, label]) => (
            <button
              key={group}
              type="button"
              data-group={group}
              hidden={isGroupHidden(group)}
              aria-pressed={group === search.group}
              onClick={() => update({ group })}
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
            reloadForRegion([]);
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
                  '지도 보기로 전환했습니다. 백엔드 공고 좌표 조회는 준비 중입니다.',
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
        <NoticeMap />
        <section className="variant-list" aria-label="공고 목록">
          <div className="variant-list-header">
            <p id="count" aria-live="polite">
              {count}
            </p>
            <SingleDropdown
              id="sort-order"
              title="정렬"
              value={search.order}
              options={[
                { value: 'server', label: '서버 기본 순서' },
                // 서버 목록에 접수 마감일이 없어 아직 고를 수 없습니다.
                { value: 'deadline', label: '접수 마감일순', disabled: true },
                { value: 'name', label: '이름순' },
              ]}
              onChange={(order) => update({ order: order as NoticeOrder })}
            />
          </div>
          <div id="results" aria-busy={list.source === 'loading'}>
            {renderResults()}
          </div>
          <nav
            id="notice-pages"
            className="notice-pages"
            aria-label="공고 결과 페이지"
            hidden={pageCount < 2}
          >
            <button
              type="button"
              disabled={page === 0}
              onClick={() => load(page - 1, serverRegion(search.region))}
            >
              이전
            </button>
            <span>
              {page + 1} / {pageCount}
            </span>
            <button
              type="button"
              disabled={page + 1 >= pageCount}
              onClick={() => load(page + 1, serverRegion(search.region))}
            >
              다음
            </button>
          </nav>
        </section>
      </div>
    </section>
  );
}
