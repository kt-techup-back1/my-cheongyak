import { createApi } from './api.js';
import { examples, facilityNames, housingTypes } from './data.js';

const main = document.querySelector('main');
const layout = document.documentElement.dataset.layout === 'prototype' ? await import('./layout.js') : null;
if (layout) {
  document.querySelector('.skip').addEventListener('click', (event) => {
    event.preventDefault();
    main.focus();
  });
}
const inspectionEnabled = document.documentElement.dataset.inspection === 'on';
const inspection = inspectionEnabled ? (await import('./inspection.js')).mount() : null;
const request = createApi(inspection?.observe);
const draftEnabled = document.documentElement.dataset.draft !== 'off';
const filterKeys = ['query', 'day'];
const search = { query: '', region: [], kind: [], housing: [], supply: [], minimumAreaM2: null, day: '', view: layout ? 'map' : 'list', group: 'all', order: 'sample' };
const filterOptions = {
  region: ['지역', ['서울', '경기', ...(layout ? new Set(examples.map(({ area }) => area)) : [])].map((label) => [label, label])],
  kind: ['모집 유형', ['본청약', '임대 모집', '잔여세대'].map((label) => [label, label])],
  housing: ['주택 유형', housingTypes.map((label, index) => [String(index), label])],
  supply: ['공급 방식', [...new Set(examples.flatMap(({ supply }) => supply))].map((label) => [label, label])]
};
const sampleSchedule = { year: 2026, month: 12 };
const scheduleEvents = [
  { key: 'start', label: '접수 시작', short: '접수' },
  { key: 'end', label: '접수 마감', short: '마감' },
  { key: 'result', label: '당첨 발표', short: '발표' },
  { key: 'contract', label: '계약', short: '계약' }
];
const sampleEvents = examples.flatMap((item) => scheduleEvents
  .filter(({ key }) => item[key] != null)
  .map((type) => ({ ...type, item, day: item[type.key] })));
let active;
let updateMap;
let clearHighlights;
let noticeList;
let noticeEligibility = { state: 'idle', byId: new Map() };
let justSavedDraft = false;
const won = new Intl.NumberFormat('ko-KR');
const eok = new Intl.NumberFormat('ko-KR', { minimumFractionDigits: 1, maximumFractionDigits: 8 });
const areaFormats = {
  pyeong: { label: '평', number: new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 2 }) },
  m2: { label: '㎡', number: new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 4 }) }
};
const squareMeterInPyeong = 0.3025;
let areaUnit = 'pyeong';
try {
  if (localStorage.getItem('mycheongyak-area-unit') === 'm2') areaUnit = 'm2';
} catch { /* 저장소 제한 환경 */ }
const regionName = { SEOUL: '서울', GYEONGGI: '경기' };
const scheduleName = { RECEIPT: '접수', WINNER: '당첨자 발표', PRIORITY_1_RECEIPT: '1순위 접수', PRIORITY_2_RECEIPT: '2순위 접수', SPECIAL_RECEIPT: '특별공급 접수', CONTRACT: '계약' };
const scheduleArea = { LOCAL: '해당지역', PROVINCE: '경기지역', OTHER_AREA: '기타지역' };
const supplyName = { GENERAL: '일반공급', INSTITUTION_RECOMMENDATION: '기관추천', MULTI_CHILD: '다자녀', NEWLYWED: '신혼부부', ELDERLY_PARENT_SUPPORT: '노부모부양', FIRST_TIME_BUYER: '생애최초', NEWBORN: '신생아' };
const sourceName = { ACTIVE: '활성', MISSING_UNCONFIRMED: '원천 상태 미확인', CANCELED_CONFIRMED: '취소 확인' };

function escape(value) {
  return String(value ?? '미확인').replace(/[&<>"']/g, (char) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'})[char]);
}

function sourceLink(url, label) {
  try {
    const link = new URL(url);
    if (['http:', 'https:'].includes(link.protocol)) return `<a href="${escape(link.href)}" target="_blank" rel="noopener noreferrer">${label}</a>`;
  } catch { /* 원문 주소가 없는 공고입니다. */ }
  return '';
}

function heading(title, description) {
  return `<div class="page-heading"><h1>${escape(title)}</h1><p>${escape(description)}</p></div>`;
}

function note(message) {
  return `<p class="note">${escape(message)}</p>`;
}

function loadingRows() {
  return '<div class="skeleton-list" aria-hidden="true">' + '<div class="skeleton-row"></div>'.repeat(3) + '</div>';
}

function displayArea(squareMeters) {
  return areaUnit === 'pyeong' ? squareMeters * squareMeterInPyeong : squareMeters;
}

function areaText(squareMeters) {
  const { label, number } = areaFormats[areaUnit];
  return `${number.format(displayArea(squareMeters))}${label}`;
}

function areaMarkup(squareMeters, fallback = '미확인') {
  return Number.isFinite(squareMeters) && squareMeters > 0
    ? `<span data-area-m2="${squareMeters}">${areaText(squareMeters)}</span>`
    : fallback;
}

function priceText(wonAmount) {
  return Number.isFinite(wonAmount) ? `${eok.format(wonAmount / 100_000_000)}억` : '미확인';
}

function areaUnitSwitch() {
  return `<div class="area-unit-switch" role="group" aria-label="면적 단위">
    ${Object.entries(areaFormats).map(([unit, { label }]) => `<button type="button" data-area-unit="${unit}" aria-pressed="${unit === areaUnit}">${label}</button>`).join('')}
  </div>`;
}

function refreshAreaFilter() {
  const input = main.querySelector('#size');
  if (!input) return;
  const value = search.minimumAreaM2;
  input.value = value === null ? '' : String(Number(displayArea(value).toFixed(6)));
  input.setAttribute('aria-label', `최소 전용면적 (${areaFormats[areaUnit].label})`);
}

main.addEventListener('click', (event) => {
  if (!(event.target instanceof Element)) return;
  const trigger = event.target.closest('[data-area-unit]');
  const unit = trigger?.dataset.areaUnit;
  if (!Object.hasOwn(areaFormats, unit) || unit === areaUnit) return;
  areaUnit = unit;
  try { localStorage.setItem('mycheongyak-area-unit', unit); } catch { /* 저장소 제한 환경 */ }
  for (const button of main.querySelectorAll('[data-area-unit]')) {
    button.setAttribute('aria-pressed', String(button.dataset.areaUnit === unit));
  }
  for (const item of main.querySelectorAll('[data-area-m2]')) item.textContent = areaText(Number(item.dataset.areaM2));
  refreshAreaFilter();
});

function resetSearchFilters() {
  for (const key of filterKeys) search[key] = '';
  for (const key of Object.keys(filterOptions)) search[key] = [];
  search.group = 'all';
  search.minimumAreaM2 = null;
}

function home(signal) {
  const dateParts = new Intl.DateTimeFormat('ko-KR', {
    timeZone: 'Asia/Seoul', year: 'numeric', month: 'numeric', day: 'numeric'
  }).formatToParts(new Date());
  const part = (type) => Number(dateParts.find((entry) => entry.type === type).value);
  const today = new Date(Date.UTC(part('year'), part('month') - 1, part('day')));
  const monday = new Date(today);
  monday.setUTCDate(today.getUTCDate() - (today.getUTCDay() + 6) % 7);
  const sunday = new Date(monday);
  sunday.setUTCDate(monday.getUTCDate() + 6);
  const inWeek = sampleEvents.filter(({ key }) => key === 'start' || key === 'end')
    .map((event) => ({ ...event, date: new Date(Date.UTC(sampleSchedule.year, sampleSchedule.month - 1, event.day)) }))
    .filter(({ date }) => date >= monday && date <= sunday)
    .sort((a, b) => a.date - b.date);
  const nearest = [...inWeek.filter(({ date }) => date >= today), ...inWeek.filter(({ date }) => date < today).reverse()];
  const shown = new Set();
  const events = nearest.filter(({ item }) => {
    if (shown.has(item.id)) return false;
    shown.add(item.id);
    return true;
  }).slice(0, 3).sort((a, b) => a.date - b.date);
  const dateLabel = new Intl.DateTimeFormat('ko-KR', { timeZone: 'UTC', month: 'long', day: 'numeric' });
  main.innerHTML = layout.homeMarkup({
    query: escape(search.query),
    range: `${dateLabel.format(monday)} – ${dateLabel.format(sunday)}`,
    events
  });

  main.querySelector('#home-search').onsubmit = (event) => {
    event.preventDefault();
    const query = event.currentTarget.elements.query.value.trim();
    if (!query) {
      event.currentTarget.elements.query.focus();
      return;
    }
    resetSearchFilters();
    search.query = query;
    location.hash = 'explore';
  };

  inspection?.context(['calendar', 'draft']);
  const action = main.querySelector('#home-preparation-link');
  const description = main.querySelector('#home-preparation-description');
  if (!draftEnabled) {
    action.href = '#guide';
    action.textContent = '청약 신청 안내';
    description.textContent = '처음이라면 공식 접수처와 준비할 정보를 확인해 보세요.';
    return;
  }
  request('draft', { signal }).then((draft) => {
    if (signal.aborted) return;
    if (!draft.answers || !Number.isFinite(Date.parse(draft.expiresAt)) || Date.parse(draft.expiresAt) <= Date.now()) return;
    action.href = '#profile/restore';
    action.textContent = '저장한 답변 이어보기';
    description.textContent = '이 브라우저에 저장한 청약 정보를 이어서 확인할 수 있어요.';
    inspection?.result('draft', '저장한 답변을 확인해 홈에 이어보기 버튼을 표시했습니다.');
  }).catch((error) => {
    if (signal.aborted) return;
    inspection?.result('draft', error.status === 404
      ? '저장한 답변이 없어 청약 정보 입력 버튼을 표시했습니다.'
      : '저장 여부를 확인하지 못해 청약 정보 입력 버튼을 표시했습니다.');
  });
}

function explore() {
  noticeList = { source: layout ? 'loading' : 'example', page: 0 };
  function filter(key) {
    const [title, options] = filterOptions[key];
    if (layout && 'showPopover' in HTMLElement.prototype) return layout.filterDropdown(key, title, options, escape);
    return `<label${key === 'region' ? '' : ' class="filter-extra"'}>${title}<select id="${key}">
      <option value="">전체</option>${options.map(([value, label]) => `<option value="${escape(value)}">${escape(label)}</option>`).join('')}
    </select></label>`;
  }
  const intro = layout ? layout.introduction() : `<div class="hero">
    <div><h1>청약 공고 탐색</h1><p>지역과 모집 유형을 골라 청약 일정과 공급 정보를 살펴보세요.</p></div>
    <a class="button" href="#profile">내 청약 정보 입력 <span aria-hidden="true">→</span></a>
  </div>`;
  const lookup = layout?.lookup ?? `<form id="lookup" class="lookup"><label>공고 번호 <input name="id" inputmode="numeric" pattern="[0-9]+" required placeholder="예: 1024"></label><button>상세 조회</button></form>`;
  main.innerHTML = intro + `<section class="workspace" aria-labelledby="explore-title">
    <div class="workspace-heading"><div>${layout ? '' : '<span class="label">예시 데이터</span>'}<h2 id="explore-title">${layout ? '청약 공고' : '공고 둘러보기'}</h2></div>${lookup}</div>
    ${layout ? '<p id="notice-source" class="notice-source" role="status"></p>' : note('아래 목록과 지도는 가상 공고입니다. 공고 번호를 입력하면 서버에 저장된 공고를 조회합니다.')}
    <div class="filters" id="notice-filters">
      <label>공고 검색<input type="search" id="query" placeholder="단지명 또는 시·군·구"></label>
      ${filter('region')}
      ${layout ? '<button type="button" class="filter-toggle" aria-controls="kind housing supply size-filter day" aria-expanded="false">필터 더 보기</button>' : ''}
      ${['kind', 'housing', 'supply'].map(filter).join('')}
      <div class="filter-extra size-filter" id="size-filter">
        <div class="size-filter-heading"><label for="size">최소 전용면적</label>${areaUnitSwitch()}</div>
        <input type="number" min="0" step="any" id="size" placeholder="전체">
      </div>
      <label class="filter-extra">예시 접수일<input type="number" min="1" max="31" id="day" placeholder="전체"></label>
      ${layout ? '' : '<button id="reset" type="button">초기화</button>'}
    </div>
    ${layout ? layout.resultsControls() : '<div class="results-heading"><p id="count" aria-live="polite"></p><div class="view-switch"><button id="list" type="button">목록</button><button id="map" type="button">지도</button></div></div>'}
    ${layout ? `<div class="variant-results">
      <div id="variant-map"></div>
      <section class="variant-list" aria-label="공고 목록">
        <div class="variant-list-header"><p id="count" aria-live="polite"></p><label>정렬 <select id="notice-order"><option value="sample">예시 순서</option><option value="deadline">접수 마감일순</option><option value="name">이름순</option></select></label></div>
        <div id="results"></div>
        <nav id="notice-pages" class="notice-pages" aria-label="공고 결과 페이지" hidden>
          <button type="button" data-page-offset="-1">이전</button><span></span><button type="button" data-page-offset="1">다음</button>
        </nav>
      </section>
    </div>` : '<div id="results"></div>'}
  </section>`;
  for (const key of filterKeys) {
    const input = document.getElementById(key);
    input.value = search[key];
    input.addEventListener(input.tagName === 'INPUT' ? 'input' : 'change', () => {
      search[key] = input.value;
      renderResults();
    });
  }
  refreshAreaFilter();
  const areaInput = main.querySelector('#size');
  areaInput.oninput = () => {
    const value = areaInput.valueAsNumber;
    search.minimumAreaM2 = Number.isFinite(value) && value >= 0
      ? (areaUnit === 'pyeong' ? value / squareMeterInPyeong : value) : null;
    renderResults();
  };
  const listSignal = active.signal;
  const applyFilters = () => {
    if (layout && noticeList?.source === 'backend' && backendRegionParam() !== noticeList.region) {
      loadNoticeList(0, listSignal);
      return;
    }
    renderResults();
  };
  for (const input of main.querySelectorAll('#notice-filters select')) {
    input.value = search[input.id][0] ?? '';
    input.onchange = () => {
      search[input.id] = input.value ? [input.value] : [];
      applyFilters();
    };
  }
  const filterContainer = main.querySelector('#notice-filters');
  const refreshDropdowns = layout?.mountFilterDropdowns(filterContainer, search, applyFilters, active.signal);
  if (layout) {
    for (const button of main.querySelectorAll('#notice-pages button')) {
      button.onclick = () => loadNoticeList(noticeList.page + Number(button.dataset.pageOffset), listSignal);
    }
    const results = main.querySelector('.variant-results');
    results.dataset.view = search.view;
    updateMap = layout.mapPanel(results.querySelector('#variant-map'), active.signal);
    clearHighlights = layout.highlightMapResults(results);
    const filterToggle = main.querySelector('.filter-toggle');
    filterToggle.onclick = () => {
      const open = filterToggle.getAttribute('aria-expanded') === 'false';
      filterToggle.setAttribute('aria-expanded', String(open));
      filterToggle.textContent = open ? '필터 접기' : '필터 더 보기';
      filterContainer.classList.toggle('filters-open', open);
    };
    for (const button of main.querySelectorAll('[data-group]')) {
      button.onclick = () => {
        search.group = button.dataset.group;
        renderResults();
      };
    }
    const order = document.querySelector('#notice-order');
    order.value = search.order;
    order.onchange = () => { search.order = order.value; renderResults(); };
    layout.mountSingleDropdown(order, '정렬', 'sort-order', active.signal);
  }
  document.querySelector('#reset').onclick = () => {
    resetSearchFilters();
    for (const key of filterKeys) {
      document.getElementById(key).value = '';
    }
    refreshAreaFilter();
    for (const input of filterContainer.querySelectorAll('select')) input.value = '';
    refreshDropdowns?.();
    applyFilters();
  };
  for (const key of ['list', 'map']) document.getElementById(key).onclick = () => {
    search.view = key;
    renderResults();
    inspection?.select(key);
    if (key === 'map') inspection?.result(key, '지도 보기로 전환했습니다. 백엔드 공고 좌표 조회는 준비 중입니다.', { local: true });
  };
  document.querySelector('#lookup').onsubmit = (event) => {
    event.preventDefault();
    location.hash = 'notice/' + new FormData(event.currentTarget).get('id');
  };
  inspection?.context(['detail', 'list', 'map'], layout ? { list: () => loadNoticeList(noticeList.page, listSignal) } : {});
  if (layout) loadNoticeList(0, listSignal);
  else renderResults();
}

function backendRegionParam() {
  const regions = new Set(search.region
    .map((label) => (label.startsWith('서울') ? 'SEOUL' : label.startsWith('경기') ? 'GYEONGGI' : null))
    .filter(Boolean));
  return regions.size === 1 ? [...regions][0] : undefined;
}

async function loadNoticeList(page, signal) {
  if (signal.aborted || page < 0) return;
  const region = backendRegionParam();
  noticeList = { source: 'loading', page, region };
  renderResults();
  try {
    const query = region ? { region, page, size: 20 } : { page, size: 20 };
    const data = await request('list', { query, signal });
    if (signal.aborted) return;
    if (!Array.isArray(data.items) || data.page !== page || !Number.isInteger(data.size) || data.size < 1
      || !Number.isSafeInteger(data.totalElements) || data.totalElements < 0
      || !data.items.every((item) => item && typeof item.id === 'string' && /^[1-9]\d{0,18}$/.test(item.id)
        && typeof item.title === 'string' && Object.hasOwn(regionName, item.region) && Array.isArray(item.supplyTypes))) {
      throw new Error('공고 목록 응답 형식이 다릅니다.');
    }
    noticeList = { source: 'backend', region, ...data };
    noticeEligibility = { state: 'idle', byId: new Map() };
    inspection?.result('list', '백엔드 목록 응답을 공고 탐색에 표시했습니다.');
    if (draftEnabled) applyEligibilityToNoticeList(signal);
  } catch (error) {
    if (signal.aborted) return;
    const unimplemented = error.status === 501 && error.code === 'NOT_IMPLEMENTED';
    noticeList = { source: unimplemented ? 'example' : error.status === 403 ? 'restricted' : 'error', page, region };
    inspection?.result('list', unimplemented
      ? '백엔드 목록 API가 아직 미구현이라 예시 목록을 표시했습니다.'
      : '공고 목록을 불러오지 못해 오류 상태를 표시했습니다.');
  }
  if (noticeList.source !== 'example' && getComputedStyle(main.querySelector('.view-switch')).display !== 'none') {
    search.view = 'list';
  }
  renderResults();
}

async function applyEligibilityToNoticeList(signal) {
  const fromSave = justSavedDraft;
  justSavedDraft = false;
  if (!draftEnabled || noticeList?.source !== 'backend' || signal.aborted) return;
  try {
    await request('draft', { signal });
  } catch (error) {
    if (signal.aborted) return;
    noticeEligibility = { state: fromSave && error.status === 404 ? 'cookie-blocked' : 'none', byId: new Map() };
    if (['candidate', 'excluded'].includes(search.group)) search.group = 'all';
    renderResults();
    return;
  }
  if (signal.aborted) return;
  const byId = new Map();
  noticeEligibility = { state: 'loading', byId };
  renderResults();

  const items = [...noticeList.items];
  let cursor = 0;
  async function worker() {
    while (cursor < items.length && !signal.aborted) {
      const item = items[cursor++];
      try {
        const detail = await request('detail', { id: item.id, signal });
        if (signal.aborted) return;
        const supply = detail.supplies?.find((s) => s.type === 'GENERAL') ?? detail.supplies?.[0];
        if (!supply) {
          byId.set(item.id, { bucket: 'review', label: '공급 정보 없음' });
          renderResults();
          continue;
        }
        const result = await request('eligibility', { id: item.id, supplyId: supply.id, signal });
        if (signal.aborted) return;
        const checks = result.checks ?? [];
        const met = checks.filter((c) => c.status === 'MET').length;
        const notMet = checks.filter((c) => c.status === 'NOT_MET').length;
        const bucket = notMet > 0 ? 'excluded' : met > 0 ? 'candidate' : 'review';
        const label = notMet > 0
          ? `미충족 ${notMet}건`
          : met > 0
            ? `충족 ${met}건 · 확인 필요`
            : (result.reason === 'NOTICE_CANCELED' ? '공고 취소' : '추가 확인 필요');
        const priority = result.priorityGroup && result.priorityGroup !== 'UNKNOWN'
          ? priorityName[result.priorityGroup] : null;
        byId.set(item.id, { bucket, label, priority, supplyId: supply.id, supplyType: supply.type });
      } catch (error) {
        if (signal.aborted) return;
        if (error.status === 404 && error.code === 'GUEST_DRAFT_NOT_FOUND') {
          noticeEligibility = { state: 'none', byId: new Map() };
          renderResults();
          return;
        }
        byId.set(item.id, { bucket: 'review', label: '분석 실패' });
      }
      renderResults();
    }
  }
  await Promise.all(Array.from({ length: Math.min(4, items.length) }, worker));
  if (signal.aborted) return;
  if (noticeEligibility.byId === byId) {
    noticeEligibility = { state: 'ready', byId };
    renderResults();
  }
}

function updateNoticeListStatus() {
  const { source, page, size, totalElements } = noticeList;
  const sourceNote = main.querySelector('#notice-source');
  const eligibilityActive = source === 'backend' && ['loading', 'ready'].includes(noticeEligibility.state);
  const label = {
    loading: '공고 목록을 불러오고 있습니다.',
    backend: eligibilityActive
      ? (noticeEligibility.state === 'loading'
        ? '내 청약 정보를 적용해 공고별 자격을 분석하고 있습니다...'
        : '내 청약 정보 적용 중 · 후보·제외 탭에서 조건별 분류를 확인할 수 있어요.')
      : noticeEligibility.state === 'cookie-blocked'
        ? '방금 저장했지만 현재 접속 주소(HTTP)에서는 보안 쿠키가 유지되지 않아 자격을 자동 적용하지 못했습니다.'
        : '실제 공고 · 시·도는 서버에서 조회하고, 현재 페이지에서 공고명과 공급 방식으로 필터링합니다.',
    example: '예시 공고 · 공고 목록 API는 준비 중입니다.',
    error: '공고 목록을 불러오지 못했습니다.',
    restricted: '이 환경에서는 공고 목록을 열 수 없습니다.'
  }[source];
  if (sourceNote.textContent !== label) sourceNote.textContent = label;
  const pagination = main.querySelector('#notice-pages');
  const pageCount = Math.ceil(totalElements / size);
  pagination.hidden = source !== 'backend' || pageCount < 2;
  if (!pagination.hidden) {
    pagination.querySelector('span').textContent = `${page + 1} / ${pageCount}`;
    pagination.querySelector('[data-page-offset="-1"]').disabled = page === 0;
    pagination.querySelector('[data-page-offset="1"]').disabled = page + 1 >= pageCount;
  }
  main.querySelector('.variant-results').dataset.view = search.view;
  main.querySelector('#results').setAttribute('aria-busy', String(source === 'loading'));
  main.querySelector('#query').placeholder = source === 'backend' ? '공고명 또는 시·도' : '공고명 또는 지역';
  for (const key of ['list', 'map']) document.getElementById(key).setAttribute('aria-pressed', String(key === search.view));
}

function renderBackendResults() {
  const { items, totalElements } = noticeList;
  const query = search.query.trim();
  const eligibilityActive = ['loading', 'ready'].includes(noticeEligibility.state);
  const filtered = items.filter((item) => {
    const region = regionName[item.region];
    if (!`${item.title} ${region}`.includes(query)) return false;
    if (search.region.length && !search.region.includes(region)) return false;
    if (search.supply.length && !item.supplyTypes.some((type) => search.supply.includes(supplyName[type] ?? type))) return false;
    if (eligibilityActive && ['candidate', 'excluded'].includes(search.group)) {
      const info = noticeEligibility.byId.get(item.id);
      if (!info || info.bucket !== search.group) return false;
    }
    return true;
  });
  if (search.order === 'name') filtered.sort((a, b) => a.title.localeCompare(b.title, 'ko'));
  main.querySelector('#count').textContent = `서버 공고 ${won.format(totalElements)}건 · 이 페이지 ${filtered.length}건 표시`;
  const banner = eligibilityActive
    ? `<div class="eligibility-banner"><span>내 청약 정보 기준 자격 분석이 적용되어 있습니다.</span><a href="#profile">내 정보 수정</a></div>`
    : '';
  main.querySelector('#results').innerHTML = banner + (filtered.length
    ? `<ul class="notice-list">${filtered.map((item) => {
      const info = eligibilityActive ? noticeEligibility.byId.get(item.id) : null;
      const badge = eligibilityActive
        ? (info
          ? `<span class="notice-eligibility-row">
              <span class="notice-eligibility-badge" data-bucket="${info.bucket}">${escape(info.label)}</span>
              ${info.priority ? `<span class="notice-priority-badge">${escape(info.priority)}</span>` : ''}
            </span>`
          : '<span class="notice-eligibility-row"><span class="notice-eligibility-badge" data-bucket="pending">자격 분석 중…</span></span>')
        : '';
      const href = info?.supplyId ? `#analysis/${item.id}/${info.supplyId}` : `#notice/${item.id}`;
      return `<li><a class="notice-row" href="${href}" data-notice="${item.id}">
      <span class="notice-content"><small>${regionName[item.region]}</small><strong>${escape(item.title)}</strong>
      <small>${escape(item.supplyTypes.map((type) => supplyName[type] ?? type).join(' · '))}</small>
      ${badge}
      <span class="notice-dates">${item.noticeDate ? `모집공고일 ${escape(item.noticeDate)}` : '모집공고일 미확인'}</span></span>
      <span class="notice-arrow" aria-hidden="true">↗</span>
    </a></li>`;
    }).join('')}</ul>`
    : noticeEligibility.state === 'loading' && ['candidate', 'excluded'].includes(search.group)
      ? '<p class="variant-empty">내 청약 정보를 기준으로 후보 공고를 확인하고 있습니다...</p>'
      : '<p class="variant-empty">이 페이지에는 검색 조건에 맞는 공고가 없습니다.</p>');
}

function renderResults() {
  if (layout) {
    updateNoticeListStatus();
    const { source } = noticeList;
    const backend = source === 'backend';
    const eligibilityActive = backend && ['loading', 'ready'].includes(noticeEligibility.state);
    for (const node of main.querySelectorAll('#kind, #housing, #size-filter, label:has(#day), [data-group="closed"]')) {
      node.hidden = backend;
    }
    for (const node of main.querySelectorAll('[data-group="candidate"], [data-group="excluded"]')) {
      node.hidden = backend && !eligibilityActive;
    }
    for (const button of main.querySelectorAll('[data-group]')) {
      button.setAttribute('aria-pressed', String(button.dataset.group === search.group));
    }
    for (const option of main.querySelectorAll('#region [data-filter-option]')) {
      option.closest('label').hidden = backend && option.value.includes(' ') && !search.region.includes(option.value);
    }
    const order = main.querySelector('#notice-order');
    order.options[0].textContent = backend ? '서버 기본 순서' : '예시 순서';
    order.querySelector('[value="deadline"]').disabled = backend;
    if (backend && order.value === 'deadline') order.value = search.order = 'sample';
    order.dispatchEvent(new Event('dropdown-sync'));
    if (source !== 'example') {
      updateMap([], '참고 지도 · 공고 좌표 연동 준비 중');
      clearHighlights();
      if (backend) {
        renderBackendResults();
      } else {
        main.querySelector('#count').textContent = '';
        main.querySelector('#results').innerHTML = source === 'error'
          ? '<div class="feedback" data-tone="error"><p>잠시 뒤 다시 시도해 주세요.</p><button type="button" id="retry-notice-list">목록 다시 조회</button></div>'
          : source === 'restricted'
            ? '<div class="feedback"><p>공고 번호를 알고 있다면 위의 상세 조회를 이용해 주세요.</p></div>'
            : loadingRows();
        const retry = main.querySelector('#retry-notice-list');
        const signal = active.signal;
        if (retry) retry.onclick = () => loadNoticeList(noticeList.page, signal);
      }
      return;
    }
  }
  let items = examples.filter((item) => `${item.name} ${item.area}`.includes(search.query.trim())
    && (!search.region.length || search.region.some((region) => item.area.startsWith(region)))
    && (!search.kind.length || search.kind.includes(item.kind))
    && (!search.housing.length || search.housing.includes(String(item.type)))
    && (!search.supply.length || search.supply.some((supply) => item.supply.includes(supply)))
    && (!search.minimumAreaM2 || (item.size != null && item.size + 1e-9 >= search.minimumAreaM2))
    && (!search.day || item.start <= Number(search.day) && item.end >= Number(search.day)));
  if (layout) {
    const unavailable = ['candidate', 'excluded'].includes(search.group);
    if (unavailable) items = [];
    // 원본 프로토타입의 예시 기준일은 12월 3일입니다.
    if (search.group === 'closed') items = items.filter((item) => item.end < 3);
    if (search.order === 'deadline') items.sort((a, b) => a.end - b.end);
    if (search.order === 'name') items.sort((a, b) => a.name.localeCompare(b.name, 'ko'));
    for (const button of main.querySelectorAll('[data-group]')) {
      button.setAttribute('aria-pressed', String(button.dataset.group === search.group));
    }
    main.querySelector('.variant-results').dataset.view = search.view;
    updateMap(items);
    main.querySelector('#results').innerHTML = unavailable
      ? `<div class="variant-empty"><h3>후보·제외 분류 준비 중</h3><p>공고를 한꺼번에 분류하지는 않습니다. 공고 상세에서 공고별로 자격을 분석할 수 있습니다.</p>${draftEnabled ? '<a href="#analysis">자격 분석하러 가기</a>' : ''}</div>`
      : items.length ? `<ul class="notice-list">${items.map((item) => `<li><a class="notice-row" href="#example/${item.id}" data-notice="${item.id}">
        <span class="notice-index" aria-hidden="true">${item.id}</span>
        <span class="notice-content"><small>${housingTypes[item.type]} · ${item.kind}</small><strong>${item.name}</strong>
        <small>${item.area} · 전용 ${areaMarkup(item.size)}</small>
        <span class="notice-dates">접수 ${item.start}~${item.end}일</span></span>
        <span class="notice-arrow" aria-hidden="true">↗</span>
      </a></li>`).join('')}</ul>` : '<p class="variant-empty">조건과 일치하는 예시 공고가 없습니다.</p>';
    clearHighlights();
  }
  document.querySelector('#count').textContent = `예시 공고 ${items.length}건`;
  for (const key of ['list', 'map']) document.getElementById(key).setAttribute('aria-pressed', String(key === search.view));
  if (layout) return;
  const rows = items.map((item) => `<li><a class="notice-row" href="#example/${item.id}">
    <span><small>${item.area} · ${item.kind} · 전용 ${areaMarkup(item.size)}</small><strong>${item.name}</strong></span>
    <span class="row-meta"><span>예시 접수 ${item.start}~${item.end}일</span><span aria-hidden="true">↗</span></span>
  </a></li>`).join('');
  const map = `<figure class="map-example"><figcaption>예시 위치도 · 실제 지리와 무관</figcaption>
    <div class="map-grid">${items.map((item) => `<a href="#example/${item.id}" aria-label="${item.name}" title="${item.name}" class="map-pin pin-${item.id}">${item.id}</a>`).join('')}</div></figure>`;
  document.querySelector('#results').innerHTML = items.length
    ? `<div class="${search.view === 'map' ? 'map-layout' : ''}">${search.view === 'map' ? map : ''}<ul class="notice-list">${rows}</ul></div>`
    : note('조건과 일치하는 예시 공고가 없습니다.');
}

function calendar() {
  const { year, month } = sampleSchedule;
  const weekdays = ['일', '월', '화', '수', '목', '금', '토'];
  const eventTypes = scheduleEvents;
  const events = sampleEvents;
  const firstWeekday = new Date(Date.UTC(year, month - 1, 1)).getUTCDay();
  const totalDays = new Date(Date.UTC(year, month, 0)).getUTCDate();
  const days = Array.from({ length: totalDays }, (_, index) => index + 1);
  const blank = '<span class="calendar-padding" aria-hidden="true"></span>';
  const trailingDays = (7 - (firstWeekday + totalDays) % 7) % 7;
  let selectedDay = Math.min(...events.map((event) => event.day));
  let focusedDay = selectedDay;
  let filter = '';

  main.innerHTML = `<div class="calendar-heading">
    <h1>청약 일정</h1><p>접수부터 계약까지, 날짜별 청약 일정을 확인하세요.</p>
    <span class="calendar-source">예시 일정</span>
  </div>
  <div class="calendar-layout">
    <section class="calendar-board" aria-labelledby="calendar-month">
      <header class="calendar-toolbar">
        <h2 id="calendar-month">${year}년 <strong>${month}월</strong></h2>
        <div class="calendar-filters" role="group" aria-label="일정 유형">
          <button type="button" data-filter="">전체</button>
          ${eventTypes.map((type) => `<button type="button" data-filter="${type.key}"><span class="calendar-dot" data-event="${type.key}" aria-hidden="true"></span>${type.label}</button>`).join('')}
        </div>
      </header>
      <div class="calendar-weekdays" aria-hidden="true">${weekdays.map((weekday) => `<span>${weekday}</span>`).join('')}</div>
      <div class="calendar-grid" id="calendar-grid" role="group" aria-label="${year}년 ${month}월 날짜 선택">
        ${blank.repeat(firstWeekday)}
        ${days.map((day) => `<button type="button" class="calendar-day" data-day="${day}"><span class="calendar-date">${day}</span><span class="calendar-markers" aria-hidden="true"></span></button>`).join('')}
        ${blank.repeat(trailingDays)}
      </div>
      <p class="calendar-disclaimer">가상 공고의 일정입니다. 실제 청약 일정은 공식 공고문에서 확인하세요.</p>
    </section>
    <section class="calendar-agenda" aria-labelledby="schedule-heading">
      <header class="agenda-header">
        <p id="schedule-weekday"></p>
        <h2 id="schedule-heading"></h2>
      </header>
      <div id="schedule-results" aria-live="polite" aria-atomic="true"></div>
    </section>
  </div>`;

  const grid = main.querySelector('#calendar-grid');
  const dayButtons = [...grid.querySelectorAll('[data-day]')];
  const filters = [...main.querySelectorAll('[data-filter]')];
  const scheduleHeading = main.querySelector('#schedule-heading');
  const scheduleWeekday = main.querySelector('#schedule-weekday');
  const results = main.querySelector('#schedule-results');

  function render() {
    const visible = filter ? events.filter(({ key }) => key === filter) : events;
    for (const button of filters) button.setAttribute('aria-pressed', String(button.dataset.filter === filter));
    for (const button of dayButtons) {
      const day = Number(button.dataset.day);
      const dateEvents = visible.filter((event) => event.day === day);
      button.tabIndex = day === focusedDay ? 0 : -1;
      button.setAttribute('aria-pressed', String(day === selectedDay));
      button.setAttribute('aria-label', `${day}일, ${weekdays[(firstWeekday + day - 1) % 7]}요일, 예시 일정 ${dateEvents.length}건`);
      const typesOnDate = eventTypes.filter((type) => dateEvents.some(({ key }) => type.key === key));
      button.querySelector('.calendar-markers').innerHTML = typesOnDate.map((type) =>
        `<span class="calendar-marker" data-event="${type.key}"><span class="calendar-dot"></span><span>${type.short}</span></span>`
      ).join('');
    }
    const agenda = visible.filter(({ day }) => day === selectedDay);
    scheduleHeading.textContent = `${selectedDay}일 일정`;
    scheduleWeekday.textContent = `${month}월 · ${weekdays[(firstWeekday + selectedDay - 1) % 7]}요일`;
    results.innerHTML = agenda.length ? `<p class="agenda-count">${agenda.length}건</p><ol class="schedule-list">
      ${agenda.map(({ item, label, key }) => `<li>
        <a class="agenda-link" href="#example/${item.id}">
          <span><span class="agenda-type" data-event="${key}"><span class="calendar-dot" aria-hidden="true"></span>${label}</span>
          <strong>${item.name}</strong><small>${item.area} · ${item.kind}</small></span>
          <span class="agenda-arrow" aria-hidden="true">›</span>
        </a>
      </li>`).join('')}
    </ol>` : '<p class="agenda-empty">선택한 날짜에 예시 일정이 없습니다.</p>';
  }

  for (const button of filters) button.onclick = () => { filter = button.dataset.filter; render(); };
  for (const button of dayButtons) button.onclick = () => {
    selectedDay = Number(button.dataset.day);
    focusedDay = selectedDay;
    render();
  };
  grid.addEventListener('keydown', (event) => {
    if (!event.target.matches('[data-day]')) return;
    const weekPosition = (firstWeekday + focusedDay - 1) % 7;
    const offsets = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7, Home: -weekPosition, End: 6 - weekPosition };
    if (!Object.hasOwn(offsets, event.key)) return;
    event.preventDefault();
    dayButtons[focusedDay - 1].tabIndex = -1;
    focusedDay = Math.max(1, Math.min(totalDays, focusedDay + offsets[event.key]));
    dayButtons[focusedDay - 1].tabIndex = 0;
    dayButtons[focusedDay - 1].focus();
  });
  render();
  inspection?.context(['calendar']);
}

function neighborhoodQualification(noticeId) {
  const [message, link] = !draftEnabled ? ['이 환경에서는 자격 분석을 제공하지 않습니다. 공식 공고문에서 신청 조건을 확인하세요.', '']
    : noticeId ? ['저장한 답변과 이 공고의 조건을 비교합니다.', `<a class="button" href="#analysis/${escape(noticeId)}">자격 분석 화면 열기</a>`]
      : ['가상 공고는 분석 대상이 아닙니다. 실제 공고 번호로 분석할 수 있습니다.', '<a class="button" href="#analysis">자격 분석하러 가기</a>'];
  return `<section class="neighborhood-qualification"><h3>내 청약 자격 분석</h3><p>${message}</p>${link}</section>`;
}

function example(id) {
  const item = examples.find((entry) => String(entry.id) === id);
  if (!item) { missing(); return; }
  const rental = item.kind === '임대 모집';
  const price = priceText(item.price == null ? null : item.price * 10_000);
  const rent = priceText(item.rent == null ? null : item.rent * 10_000);
  const finance = `<section><header class="area-panel-heading"><h2>${layout && rental ? '임대 자금 확인' : '필요 자금'}</h2>${areaUnitSwitch()}</header>
    <dl class="notice-finance">${layout ? `<dt>전용면적</dt><dd>${areaMarkup(item.size)}</dd>` : ''}<dt>${rental ? '보증금' : '가격'}</dt><dd>${price}</dd>
    ${rental ? `<dt>월 임대료</dt><dd>${rent}</dd>` : ''}</dl></section>`;
  const guide = '<section><h2>공식 신청 안내</h2><p>가상 공고에는 공식 원문이 제공되지 않습니다.</p><a href="#guide">청약 신청 절차 보기</a></section>';
  const meta = `${item.area} · ${item.kind}${layout ? ' · ' + item.supply.join(' / ') : ''}`;
  main.innerHTML = `<a class="back" href="#explore">← 공고 탐색</a>` + heading(item.name, meta);
  if (layout) {
    const dates = [['접수 시작', item.start], ['접수 마감', item.end], ['당첨 발표', item.result], ['계약', item.contract]]
      .filter(([, day]) => day != null)
      .map(([label, day]) => ({ label, start: `2026-12-${String(day).padStart(2, '0')}` }));

    main.insertAdjacentHTML('beforeend', `<p class="notice-price-summary">${rental ? `보증금 ${price} / 월 ${rent}` : `가격 ${price}`} <span>예시</span></p>` +
      layout.detailPanels({
        facilities: layout.sampleNeighborhood(item, facilityNames, neighborhoodQualification()),
        schedule: layout.noticeSchedule(dates),
        finance,
        guide
      }));
    layout.mountNeighborhood(main.querySelector('.neighborhood-panel'));
    layout.mountNoticeSchedule(main.querySelector('[data-notice-schedule]'), active.signal);
  } else {
    const schedule = `<section><h2>모집 정보</h2><dl><dt>공급 유형</dt><dd>${item.supply.join(', ')}</dd><dt>전용면적</dt><dd>${areaMarkup(item.size)}</dd>
      <dt>접수 기간</dt><dd>${item.start}~${item.end}일</dd></dl></section>`;
    const facilities = `<section><h2>생활환경</h2><p>시설별 예시 도보 시간</p><dl>${facilityNames.map((name, index) => `<dt>${name}</dt><dd>${item.walk[index] == null ? '미확인' : item.walk[index] + '분'}</dd>`).join('')}</dl></section>`;
    const qualification = `<section><h2>자격 확인</h2><p>가상 공고는 분석 대상이 아닙니다. 공급 유형별 신청 조건은 공식 공고문에서 확인하세요.</p>${draftEnabled ? '<a href="#analysis">자격 분석하러 가기 →</a>' : ''}</section>`;
    main.insertAdjacentHTML('beforeend', note('가상 공고입니다. 접수, 자격, 가격 및 시설 정보는 예시입니다.')
      + `<div class="detail-grid">${schedule}${finance}${facilities}${qualification}</div>`);
  }
  inspection?.context(['eligibility', 'finance', 'map']);
}

function modelsMarkup(models, supplies) {
  return models.length ? `<ul class="model-list">${models.map((model) => `<li>
    <strong>${escape(model.name)}</strong><p>전용 ${areaMarkup(model.exclusiveAreaM2)} · 최고가 ${priceText(model.topPriceWon)}</p>
    <p>${(model.supplyQuantities ?? []).map((quantity) => `${escape(supplies.get(quantity.supplyId))} ${quantity.householdCount == null ? '미확인' : won.format(quantity.householdCount) + '세대'}`).join(' · ')}</p>
  </li>`).join('')}</ul>` : '<p>확인된 주택형이 없습니다.</p>';
}

function detailScheduleEntries(schedules, supplies) {
  const grouped = new Map();
  for (const { id, type, supplyId, startsOn, endsOn, area } of schedules) {
    const priority = type === 'PRIORITY_1_RECEIPT' || type === 'PRIORITY_2_RECEIPT';
    const key = area == null ? id : JSON.stringify(priority ? [type, supplyId] : [type, supplyId, startsOn, endsOn]);
    if (!grouped.has(key)) grouped.set(key, { type, supplyId, periods: new Map() });
    const periods = grouped.get(key).periods;
    const dateKey = JSON.stringify([startsOn, endsOn]);
    if (!periods.has(dateKey)) periods.set(dateKey, { start: startsOn, end: endsOn, areas: new Set() });
    if (area != null) periods.get(dateKey).areas.add(scheduleArea[area] ?? area);
  }
  return [...grouped.values()].map(({ type, supplyId, periods }) => ({
    label: escape(scheduleName[type] ?? type),
    supply: supplyId == null ? '' : escape(supplies.get(supplyId) ?? '공급 유형 미확인'),
    periods: [...periods.values()].map(({ start, end, areas }) => ({ start, end, area: escape([...areas].join('·')) }))
  }));
}

async function detail(id, signal) {
  const load = () => {
    if (signal.aborted) return;
    active.abort();
    active = new AbortController();
    return detail(id, active.signal);
  };
  inspection?.context(layout ? ['detail', 'map', 'eligibility', 'finance'] : ['detail', 'eligibility', 'finance'], { detail: load });
  main.innerHTML = '<a class="back" href="#explore">← 공고 탐색</a><h1>공고 상세</h1><p role="status">공고를 불러오고 있습니다.</p>' + loadingRows();
  try {
    const data = await request('detail', { id, signal });
    if (signal.aborted) return;
    if (data.id !== id.replace(/^0+(?=\d)/, '') || typeof data.title !== 'string' || !Array.isArray(data.complexes) || !Array.isArray(data.schedules) || !Array.isArray(data.supplies)) throw new Error('공고 응답 형식이 다릅니다.');
    const supplies = new Map(data.supplies.map((entry) => [entry.id, supplyName[entry.type] ?? entry.type]));
    const scheduleEntries = detailScheduleEntries(data.schedules, supplies);
    const analyze = draftEnabled ? `<a class="button" href="#analysis/${escape(data.id)}">내 자격 분석하기</a> ` : '';
    const links = `<p class="links">${analyze}${sourceLink(data.officialUrl, '공식 공고문 ↗')} ${sourceLink(data.cancellationNoticeUrl, '취소 공고문 ↗')}</p>`;
    const schedule = `<section id="notice-schedule"><h2>모집 일정</h2>
      ${scheduleEntries.length ? `<ul class="model-list">${scheduleEntries.map(({ label, periods, supply }) => `<li>
        <strong>${label}</strong>${supply ? `<p>${supply}</p>` : ''}
        ${periods.map(({ start, end, area }) => `<p>${area ? `${area} · ` : ''}${escape(start)}${end && end !== start ? ` ~ ${escape(end)}` : ''}</p>`).join('')}
      </li>`).join('')}</ul>` : '<p>확인된 일정이 없습니다.</p>'}</section>`;
    const finance = `<section id="notice-complexes"><header class="area-panel-heading"><h2>주택형과 공급 수량</h2>${areaUnitSwitch()}</header>${data.complexes.map((complex) => `<h3>${escape(complex.name)}</h3>${modelsMarkup(complex.housingModels ?? [], supplies)}`).join('')}
      ${data.unassignedHousingModels?.length ? `<h3>단지 연결 미확인</h3>${modelsMarkup(data.unassignedHousingModels, supplies)}` : ''}
      ${!data.complexes.length && !data.unassignedHousingModels?.length ? '<p>확인된 주택형이 없습니다.</p>' : ''}</section>`;
    const qualification = `<section><h2>자격과 필요 자금</h2><p>필요 자금 계산은 연동 준비 중입니다.</p>${draftEnabled ? '<a href="#profile">내 청약 정보 입력 →</a>' : ''}</section>`;
    const missingFields = data.missingFields?.length ? `<section><h2>원천 데이터 누락</h2><ul>${data.missingFields.map((item) => `<li>${escape(item.field)} · ${escape(item.cause)}</li>`).join('')}</ul></section>` : '';
    const address = typeof data.noticeAddress === 'string' ? data.noticeAddress.trim() : '';
    const addressLink = layout && address
      ? sourceLink(layout.naverSearchUrl(address), '네이버지도에서 주소 검색 ↗') : '';
    const facilities = `<section class="neighborhood-panel" aria-labelledby="neighborhood-title">
      <header class="neighborhood-header"><div><h2 id="neighborhood-title">주변 생활환경</h2></div></header>
      <div class="neighborhood-grid">
        <figure class="neighborhood-map notice-location">
          <div class="naver-map" role="region" aria-label="네이버지도 공고 위치" hidden></div>
          <figcaption><p role="status"></p><p><strong>공고 주소</strong> ${escape(address || '미확인')}</p>${addressLink}</figcaption>
        </figure>
        <div class="neighborhood-sidebar">
          <div class="neighborhood-availability"><h3>주변 시설</h3><p>시설 위치와 도보 시간은 준비 중입니다.</p></div>
          ${neighborhoodQualification(data.id)}
        </div>
      </div></section>`;
    const detailSchedule = layout ? '<div id="notice-schedule">' + layout.noticeSchedule(scheduleEntries) + '</div>' : '';
    const prices = layout ? [...data.complexes.flatMap((complex) => complex.housingModels ?? []), ...(data.unassignedHousingModels ?? [])]
      .map((model) => model.topPriceWon).filter(Number.isFinite) : [];
    const priceRange = prices.length ? `<p class="notice-price-summary">주택형별 최고가 ${priceText(Math.min(...prices))}${Math.min(...prices) !== Math.max(...prices) ? `~${priceText(Math.max(...prices))}` : ''}</p>` : '';
    main.innerHTML = `<a class="back" href="#explore">← 공고 탐색</a>`
      + heading(data.title, `${regionName[data.region] ?? '지역 미확인'} · ${data.noticeAddress ?? '주소 미확인'}`)
      + priceRange
      + `<p class="note">백엔드 조회 · ${escape(sourceName[data.sourceStatus] ?? '상태 미확인')} · 모집공고일 ${escape(data.noticeDate)}</p>`
      + links
      + (layout ? layout.detailPanels({ facilities, schedule: detailSchedule, finance, guide: `<section><h2>공식 신청 안내</h2><a href="#guide">청약 신청 절차 보기</a></section>${missingFields}` })
        : `<div class="detail-grid">${schedule}${finance}${qualification}${missingFields}</div>`);
    main.querySelector('.page-heading h1').id = 'notice-title';
    main.querySelector('.page-heading p').id = 'notice-address';
    if (layout) {
      layout.mountNoticeLocation(main.querySelector('.notice-location'), address, signal);
      layout.mountNoticeSchedule(main.querySelector('[data-notice-schedule]'), signal);
      layout.animatePage(main);
    }
    inspection?.result('detail', '공고명, 주소, 일정과 주택형을 상세 화면에 표시했습니다.');
  } catch (error) {
    if (signal.aborted) return;
    const message = error.status === 404 ? '해당 번호의 공고를 찾을 수 없습니다.' : '공고를 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
    main.innerHTML = '<a class="back" href="#explore">← 공고 탐색</a><h1>공고 상세</h1>'
      + `<div class="feedback" data-tone="error"><p role="alert">${escape(message)}</p>
        <button id="retry" type="button">다시 조회</button></div>`;
    document.querySelector('#retry').onclick = load;
    inspection?.result('detail', message);
  }
}

function profile(signal, restore = false, { returnTo = '#home', noticeId } = {}) {
  if (!draftEnabled) {
    main.innerHTML = heading('내 청약 정보', '이 환경에서는 비회원 답변을 저장하거나 복원할 수 없습니다.')
      + '<a class="button" href="#guide">청약 신청 안내</a>';
    inspection?.context(['draft']);
    return;
  }
  main.innerHTML = heading('내 청약 정보', '비회원 임시 답변을 저장하거나 현재 브라우저에서 복원할 수 있습니다.')
    + `<section class="form-panel">
      ${layout ? '' : note('입력은 선택입니다. 이 브라우저에 저장한 답변은 7일 뒤 만료됩니다. 개발·시연 중에는 테스트 정보만 사용해 주세요.')}
      <form id="draft-form">
        <label>생년월일 <input type="date" name="birthDate"></label>
        <label>현재 거주 지역 <select name="sidoCode"><option value="">나중에 입력할게요</option><option value="11">서울특별시</option><option value="41">경기도</option><option value="null">정확히 모르겠어요.</option></select></label>
        <label>현재 시도 계속 거주 시작일 <input type="date" name="sidoSince"></label>
        <label>해외 장기체류 여부 <select name="overseasStayExceeded"><option value="NO">아니요, 해당 사항이 없어요.</option><option value="YES">네, 해당 사항이 있어요.</option><option value="null">정확히 모르겠어요.</option><option value="" selected>나중에 입력할게요</option></select></label>
        <label>청약통장 종류 <select name="accountType"><option value="">나중에 입력할게요</option><option value="HOUSING_SUBSCRIPTION_SAVINGS">주택청약종합저축</option><option value="SUBSCRIPTION_DEPOSIT">청약예금</option><option value="SUBSCRIPTION_INSTALLMENT">청약부금</option><option value="NONE">청약통장이 없어요</option><option value="null">정확히 모르겠어요.</option></select></label>
        <label>청약통장 가입일 (가입기간 산정 시작일) <input type="date" name="qualifyingJoinedOn"></label>
        <label>인정 금액 <span class="amount-input-row"><input type="number" name="recognizedAmountWon" min="0" max="900719925474" step="1" placeholder="예: 300"><span class="amount-unit">만원</span></span></label>
        <div class="form-actions"><button class="button" type="submit">임시 저장</button><button type="button" id="restore">저장 답변 복원</button><button type="button" id="delete-draft">저장 답변 삭제</button></div>
      </form>
      <p id="draft-status" role="status"></p>
    </section>`;
  const form = document.querySelector('#draft-form');
  const profileSteps = layout?.mountProfileSteps(form, returnTo);
  const message = document.querySelector('#draft-status');
  const restoreButton = document.querySelector('#restore');
  const deleteButton = document.querySelector('#delete-draft');
  let busy = false;
  let saved = false;
  // 거주 시작일은 선택한 시도의 값이라, 시도를 바꾸면 다시 입력받습니다.
  form.addEventListener('change', (event) => {
    if (!['sidoCode', 'choice-sidoCode'].includes(event.target.name)) return;
    form.elements.sidoSince.value = '';
    profileSteps?.sync();
  });
  async function submit(key, body, { quiet = false } = {}) {
    if (busy || signal.aborted) return;
    busy = true;
    // 불러오는 동안의 입력이 복원 값에 덮이지 않도록 입력칸도 함께 잠급니다.
    const controls = new Set([...form.elements, restoreButton, deleteButton]);
    for (const control of controls) control.disabled = true;
    delete message.dataset.tone;
    form.setAttribute('aria-busy', 'true');
    message.textContent = quiet ? '' : '서버에 요청하고 있습니다.';
    try {
      const draft = await request(key, { body, signal });
      if (signal.aborted) return;
      if (key === 'remove') {
        form.reset();
        profileSteps?.sync();
        saved = false;
        message.dataset.tone = 'success';
        message.textContent = '저장한 답변을 삭제했습니다.';
        inspection?.result('remove', '저장한 답변과 브라우저 쿠키를 삭제했습니다.');
        return;
      }
      if (!draft?.answers || typeof draft.expiresAt !== 'string') throw new Error('응답 형식 오류');
      if (key === 'draft') {
        form.elements.birthDate.value = draft.answers.birthDate ?? '';
        const current = draft.answers.residence?.current;
        const account = draft.answers.subscriptionAccount;
        form.elements.sidoCode.value = current?.sidoCode === null ? 'null' : current?.sidoCode ?? '';
        form.elements.sidoSince.value = draft.answers.residence?.continuousSince
          ?.find(({ level, regionCode }) => level === 'SIDO' && regionCode === current?.sidoCode)?.since ?? '';
        const overseas = draft.answers.residence?.overseasStayExceeded;
        form.elements.overseasStayExceeded.value = overseas === null ? 'null' : overseas ?? '';
        form.elements.accountType.value = account?.type === null ? 'null' : account?.type ?? '';
        form.elements.qualifyingJoinedOn.value = account?.qualifyingJoinedOn ?? '';
        form.elements.recognizedAmountWon.value = account?.recognizedAmountWon == null ? '' : String(Math.round(account.recognizedAmountWon / 10000));
        profileSteps?.sync();
      }
      saved = true;
      const stored = key !== 'draft';
      message.dataset.tone = 'success';
      message.textContent = `${stored ? '저장했습니다.' : '저장한 답변을 복원했습니다. 고친 뒤 임시 저장하면 바뀝니다.'} 만료 시각 ${new Date(draft.expiresAt).toLocaleString('ko-KR')}`;
      if (stored) {
        // 자격 분석에서 답변을 입력하러 왔다면 보던 분석으로 돌아가 최신 답변으로 다시 분석합니다.
        if (returnTo.startsWith('#analysis/')) {
          location.hash = returnTo;
          return;
        }
        justSavedDraft = true;
        search.group = 'candidate';
        location.hash = '#explore';
        return;
      }
      inspection?.result(key, stored ? '저장 완료와 만료 시각을 표시했습니다.' : '저장된 답변을 입력 폼에 채우고 만료 시각을 표시했습니다.');
    } catch (error) {
      if (signal.aborted) return;
      if (quiet && error.status === 404) {
        message.textContent = '';
        return;
      }
      if (key === 'replace' && error.status === 404) saved = false;
      message.dataset.tone = 'error';
      message.textContent = {
        400: '입력값을 확인해 주세요.',
        403: '서버가 현재 출처의 요청을 허용하지 않습니다.',
        404: key === 'replace' ? '저장 기간이 지났거나 답변이 삭제됐습니다. 임시 저장을 다시 눌러 주세요.' : '현재 브라우저에 복원할 답변이 없습니다.',
        409: '이미 저장된 답변이 있습니다. 복원 버튼을 사용해 주세요.'
      }[error.status] ?? '요청을 완료하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
      inspection?.result(key, message.textContent);
    } finally {
      busy = false;
      form.removeAttribute('aria-busy');
      for (const control of controls) control.disabled = false;
    }
  }
  form.onsubmit = (event) => {
    event.preventDefault();
    if (profileSteps?.advance()) return;
    const answers = {};
    const values = new FormData(form);
    const birthDate = values.get('birthDate');
    const sidoCode = values.get('sidoCode');
    const accountType = values.get('accountType');
    const qualifyingJoinedOn = values.get('qualifyingJoinedOn');
    const recognizedAmountWon = values.get('recognizedAmountWon');
    if (birthDate) answers.birthDate = birthDate;
    const overseas = values.get('overseasStayExceeded');
    const since = values.get('sidoSince');
    const residence = {};
    if (sidoCode) residence.current = { sidoCode: sidoCode === 'null' ? null : sidoCode };
    if (overseas) residence.overseasStayExceeded = overseas === 'null' ? null : overseas;
    if (since && ['11', '41'].includes(sidoCode)) residence.continuousSince = [{ level: 'SIDO', regionCode: sidoCode, since }];
    if (Object.keys(residence).length) answers.residence = residence;
    const account = {};
    if (accountType) account.type = accountType === 'null' ? null : accountType;
    if (!layout || layout.asksSubscriptionDetails(accountType)) {
      if (qualifyingJoinedOn) account.qualifyingJoinedOn = qualifyingJoinedOn;
      if (recognizedAmountWon !== '') account.recognizedAmountWon = Math.round(Number(recognizedAmountWon) * 10000);
    }
    if (Object.keys(account).length) answers.subscriptionAccount = account;
    if (!Object.keys(answers).length) {
      message.textContent = '항목을 하나 이상 입력해 주세요.';
      inspection?.select('save');
      inspection?.result('save', message.textContent, { local: true });
      return;
    }
    if (inspection?.isOpen()) {
      message.textContent = '저장 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.';
      inspection.select('save');
      inspection.result('save', '서비스 모드에서 임시 저장 버튼을 누르면 요청이 전송됩니다.', { local: true });
      return;
    }
    submit(saved ? 'replace' : 'save', answers);
  };
  restoreButton.onclick = () => submit('draft');
  deleteButton.onclick = () => {
    if (inspection?.isOpen()) {
      message.textContent = '삭제 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.';
      inspection.select('remove');
      inspection.result('remove', '서비스 모드에서 저장 답변 삭제 버튼을 누르면 요청이 전송됩니다.', { local: true });
      return;
    }
    submit('remove');
  };
  inspection?.context(['draft', 'save', 'replace', 'remove'], { draft: () => submit('draft') });
  submit('draft', undefined, { quiet: !restore });
}

const analysisReason = {
  NOTICE_CANCELED: '취소가 확인된 공고라 조건을 분석하지 않았습니다.',
  MISSING_NOTICE_EVIDENCE: '공고 근거가 부족해 일부 또는 전체 조건을 판단하지 않았습니다.',
  UNSUPPORTED_SUPPLY: '이 공급 유형은 아직 조건별 분석을 지원하지 않습니다.',
  RULE_NOT_VERIFIED: '이 공고에 적용할 검증된 규칙이 없습니다.',
  MORE_INPUT_REQUIRED: '답변이나 주택형 선택이 더 필요합니다.',
  PARTIAL_RULES: '검증된 조건만 확인했습니다. 나머지 조건은 공식 공고문에서 확인하세요.'
};
const conditionStatus = { MET: '충족', NOT_MET: '미충족', NOT_ANSWERED: '답변 없음', UNKNOWN: '판단 불가' };
const conditionScope = { APPLICATION: '신청 자격', REGIONAL_PRIORITY: '지역 우선순위', SUBSCRIPTION_ACCOUNT: '청약통장' };
const priorityName = { LOCAL: '해당지역', PROVINCE: '경기지역', METROPOLITAN_OTHER: '수도권 기타지역', UNKNOWN: '확인 불가' };

function eligibilityMarkup(data, withModel) {
  const groups = Object.entries(conditionScope).map(([scope, title]) => {
    const checks = data.checks.filter((check) => check.scope === scope);
    return checks.length ? `<h3>${title}</h3><ul class="condition-list">${checks.map((check) => `<li data-condition="${escape(check.conditionCode)}">
      <div class="condition-title"><strong>${escape(check.label)}</strong><span class="condition-status" data-status="${escape(check.status)}">${escape(conditionStatus[check.status] ?? check.status)}</span></div>
      <p>${escape(check.reason)}</p>${sourceLink(check.evidenceUrl, '근거 공고문 ↗')}</li>`).join('')}</ul>` : '';
  }).join('');
  const accountSkipped = !withModel && data.checks.some((check) => check.scope === 'SUBSCRIPTION_ACCOUNT');
  return `<h2>분석 결과</h2>
    <p class="analysis-summary"><strong>${data.status === 'NEEDS_REVIEW' ? '추가 확인 필요' : escape(data.status)}</strong>
    <span>${escape(analysisReason[data.reason] ?? '공식 공고문에서 조건을 확인하세요.')}</span></p>
    <dl><dt>판단 기준일</dt><dd>${escape(data.referenceDate)}</dd><dt>지역 우선 그룹</dt><dd>${escape(priorityName[data.priorityGroup] ?? data.priorityGroup)}</dd></dl>
    ${accountSkipped ? note('주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.') : ''}
    ${groups}
    <p class="analysis-disclaimer">참고용 결과입니다. 최종 신청 자격은 공식 모집공고에서 확인하세요. ${sourceLink(data.officialUrl, '공식 공고문 ↗')}</p>`;
}

async function analysis(id, selected, signal) {
  const title = heading('청약 자격 분석', '저장한 답변과 공고의 조건을 하나씩 비교합니다.');
  inspection?.context(['eligibility']);
  main.classList.add('analysis-page');
  if (!draftEnabled) {
    main.innerHTML = title + '<p class="note">이 환경에서는 자격 분석을 사용할 수 없습니다.</p><a href="#explore">공고 둘러보기</a>';
    return;
  }
  if (!/^\d+$/.test(id ?? '')) {
    main.innerHTML = title + `<section class="form-panel"><form id="analysis-lookup">
      <label>공고 번호 <input name="id" inputmode="numeric" pattern="[0-9]+" required placeholder="예: 1024"></label>
      <div class="form-actions"><button class="button" type="submit">공고 불러오기</button><a href="#explore">공고 탐색에서 찾기</a></div></form></section>`;
    main.querySelector('#analysis-lookup').onsubmit = (event) => {
      event.preventDefault();
      location.hash = 'analysis/' + new FormData(event.currentTarget).get('id');
    };
    return;
  }
  const back = `<a class="back" href="#notice/${encodeURIComponent(id)}">← 공고 상세</a>`;
  main.innerHTML = back + title + '<p role="status">공고를 불러오고 있습니다.</p>' + loadingRows();
  let notice;
  try {
    notice = await request('detail', { id, signal });
    if (signal.aborted) return;
    if (!Array.isArray(notice.supplies) || !Array.isArray(notice.complexes)) throw new Error('공고 응답 형식이 다릅니다.');
  } catch (error) {
    if (signal.aborted) return;
    main.innerHTML = back + title + `<div class="feedback" data-tone="error"><p role="alert">${error.status === 404 ? '해당 번호의 공고를 찾을 수 없습니다.' : '공고를 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.'}</p>
      <button id="retry" type="button">다시 조회</button></div><a href="#analysis">다른 공고 번호 입력</a>`;
    main.querySelector('#retry').onclick = () => analysis(id, selected, signal);
    return;
  }
  if (!notice.supplies.length) {
    main.innerHTML = back + title + '<p class="note">확인된 공급 유형이 없어 분석할 수 없습니다.</p>';
    return;
  }

  const supply = notice.supplies.find((entry) => entry.id === selected.supplyId)
    ?? notice.supplies.find((entry) => entry.type === 'GENERAL') ?? notice.supplies[0];
  main.innerHTML = back + title + `<p class="analysis-notice">${escape(notice.title)}</p>
    <section class="form-panel"><form id="eligibility-form">
      <label>공급 유형 <select name="supply">${notice.supplies.map((entry) => `<option value="${escape(entry.id)}">${escape(supplyName[entry.type] ?? entry.type)}</option>`).join('')}</select></label>
      <label>주택형 <select name="model"></select></label>
      <p class="analysis-hint">청약통장 조건은 주택형을 선택해야 확인합니다.</p>
      <div class="form-actions"><button class="button" type="submit">자격 분석하기</button><a href="#profile">답변 수정</a></div>
    </form></section>
    <section id="eligibility-result" class="analysis-result" aria-label="분석 결과" aria-live="polite"></section>`;
  const form = main.querySelector('#eligibility-form');
  const { supply: supplySelect, model: modelSelect } = form.elements;
  const button = form.querySelector('button');
  const result = main.querySelector('#eligibility-result');
  const models = [...notice.complexes.flatMap((complex) => complex.housingModels ?? []), ...(notice.unassignedHousingModels ?? [])];
  let pending;

  function fillModels(preferred) {
    const available = models.filter((model) => (model.supplyQuantities ?? []).some((quantity) => quantity.supplyId === supplySelect.value));
    modelSelect.innerHTML = '<option value="">선택 안 함</option>' + available.map((model) => `<option value="${escape(model.id)}">${escape(model.name)}</option>`).join('');
    modelSelect.value = preferred === '' || available.some((model) => model.id === preferred) ? preferred : available[0]?.id ?? '';
  }

  // 선택을 주소에 남겨, 답변을 고치고 돌아오거나 새로고침해도 같은 조합을 봅니다.
  function remember() {
    history.replaceState(null, '', `#analysis/${id}/${supplySelect.value}${modelSelect.value ? '/' + modelSelect.value : ''}`);
  }

  function reset() {
    pending?.abort();
    button.disabled = false;
    result.removeAttribute('aria-busy');
    result.replaceChildren();
  }

  async function run() {
    reset();
    remember();
    pending = new AbortController();
    const current = AbortSignal.any([signal, pending.signal]);
    const housingModelId = modelSelect.value;
    button.disabled = true;
    result.setAttribute('aria-busy', 'true');
    result.innerHTML = '<p>분석하고 있습니다.</p>' + loadingRows();
    try {
      const data = await request('eligibility', {
        id, supplyId: supplySelect.value, query: housingModelId ? { housingModelId } : undefined, signal: current
      });
      if (current.aborted) return;
      if (!Array.isArray(data.checks)) throw new Error('분석 응답 형식이 다릅니다.');
      result.innerHTML = eligibilityMarkup(data, Boolean(housingModelId));
      inspection?.result('eligibility', '조건별 판정과 근거를 표시했습니다.');
    } catch (error) {
      if (current.aborted) return;
      const noDraft = error.status === 404 && error.code === 'GUEST_DRAFT_NOT_FOUND';
      const message = noDraft ? '저장한 답변이 없거나 만료됐습니다.'
        : error.status === 404 ? '선택한 공급 유형·주택형을 찾을 수 없습니다.'
          : error.status === 403 ? '서버가 현재 출처의 분석 요청을 허용하지 않습니다.'
            : '분석하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
      result.innerHTML = `<div class="feedback" data-tone="error"><p role="alert">${message}</p>${noDraft ? '<a href="#profile">청약 정보 입력하기</a>' : ''}</div>`;
      inspection?.result('eligibility', message);
    }
    button.disabled = false;
    result.removeAttribute('aria-busy');
  }

  supplySelect.value = supply.id;
  // 주소에 공급만 있으면 "선택 안 함"을 고른 상태입니다.
  fillModels(selected.supplyId === supply.id ? selected.modelId ?? '' : undefined);
  supplySelect.onchange = () => { reset(); fillModels(modelSelect.value); remember(); };
  modelSelect.onchange = () => { reset(); remember(); };
  form.onsubmit = (event) => {
    event.preventDefault();
    run();
  };
  if (selected.supplyId === supply.id) run();
}

function missing() {
  main.innerHTML = heading('페이지를 찾을 수 없습니다', '공고 탐색에서 다시 시작해 주세요.') + '<a href="#explore">공고 탐색으로 이동</a>';
}

// 답변을 저장한 뒤 이어서 분석할, 마지막으로 본 실제 공고입니다.
let viewedNoticeId;

function route(event) {
  main.classList.remove('analysis-page');
  if (layout) main.classList.remove('variant-profile');
  active?.abort();
  updateMap = undefined;
  clearHighlights = undefined;
  active = new AbortController();
  const [page, id, supplyId, modelId] = (location.hash.slice(1) || (layout ? 'home' : 'explore')).split('/');
  if (['notice', 'analysis'].includes(page) && /^\d+$/.test(id)) viewedNoticeId = id;
  else if (page === 'example') viewedNoticeId = undefined;
  inspection?.context([]);
  for (const link of document.querySelectorAll('nav a')) {
    if (link.hash === '#' + (layout && ['notice', 'example'].includes(page) ? 'explore' : page)) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  }
  if (layout && page === 'home') home(active.signal);
  else if (page === 'explore') explore();
  else if (page === 'calendar') calendar();
  else if (page === 'profile') {
    // 새로고침하면 이전 주소를 알 수 없으므로, 들어온 경로를 방문 기록에 남겨 둡니다.
    let from = history.state?.from;
    if (!from) {
      const previous = event ? new URL(event.oldURL).hash : '';
      from = { returnTo: previous && !previous.startsWith('#profile') ? previous : '#home', noticeId: viewedNoticeId };
      history.replaceState({ from }, '');
    }
    viewedNoticeId ??= from.noticeId;
    profile(active.signal, id === 'restore', from);
  }
  else if (page === 'notice' && /^\d+$/.test(id)) detail(id, active.signal);
  else if (page === 'example') example(id);
  else if (page === 'guide') {
    main.innerHTML = heading('청약 신청 안내', '공식 모집공고를 기준으로 신청 절차와 필요 서류를 확인하세요.')
      + '<ol class="guide"><li>모집공고에서 신청 자격, 공급 유형과 일정을 확인합니다.</li><li>공고에 안내된 공식 접수처에서 해당 기간에 신청합니다.</li><li>당첨자 발표와 서류 제출, 계약 일정을 확인합니다.</li></ol>';
  } else if (page === 'account' || (layout && page === 'signup')) {
    main.innerHTML = heading(layout ? (page === 'signup' ? '회원가입' : '로그인') : '회원 서비스', '회원 인증 연동 준비 중입니다.') + '<a href="#profile">비회원 청약 정보 입력</a>';
    inspection?.context(['account']);
  } else if (layout && page === 'saved') {
    main.innerHTML = heading('즐겨찾기', '관심 공고와 신청 현황을 모아보는 공간입니다.')
      + '<section class="form-panel"><h2>즐겨찾기 준비 중</h2><p>회원 인증과 저장 기능이 연결되면 사용할 수 있습니다.</p><a href="#explore">공고 둘러보기</a></section>';
    inspection?.context(['interests', 'account']);
  } else if (page === 'analysis') analysis(id, { supplyId, modelId }, active.signal);
  else if (page === 'dashboard') {
    main.innerHTML = heading('내 청약 준비', '청약 정보와 관심 공고, 알림을 한 곳에서 확인하는 화면입니다.')
      + `<div class="detail-grid"><section><h2>내 답변</h2><p>이 브라우저에서 이전에 저장한 답변을 복원할 수 있습니다.</p><a href="#profile">내 청약 정보</a></section>
      <section><h2>관심 공고</h2><p>관심 공고 저장 기능을 준비 중입니다.</p><a href="#explore">공고 탐색</a></section>
      <section><h2>맞춤형 알림</h2><p>회원 인증과 알림 기능을 준비 중입니다.</p><a href="#account">회원 서비스</a></section></div>`;
    inspection?.context(['dashboard', 'interests', 'notifications']);
  } else missing();
  if (event) {
    main.focus({ preventScroll: true });
    window.scrollTo(0, 0);
    layout?.animatePage(main);
  }
}

window.addEventListener('hashchange', route);
route();
