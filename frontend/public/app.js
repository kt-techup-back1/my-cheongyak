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
const theme = document.querySelector('#theme');
const inspectionEnabled = document.documentElement.dataset.inspection === 'on';
const inspection = inspectionEnabled ? (await import('./inspection.js')).mount() : null;
const request = createApi(inspection?.observe);
const filterKeys = ['query', 'region', 'kind', 'housing', 'supply', 'size', 'day'];
const search = { query: '', region: '', kind: '', housing: '', supply: '', size: '', day: '', view: 'list', group: 'all', order: 'sample' };
let active;
const won = new Intl.NumberFormat('ko-KR');
const regionName = { SEOUL: '서울', GYEONGGI: '경기' };
const scheduleName = { RECEIPT: '접수', WINNER: '당첨자 발표', PRIORITY_1_RECEIPT: '1순위 접수', PRIORITY_2_RECEIPT: '2순위 접수', SPECIAL_RECEIPT: '특별공급 접수', CONTRACT: '계약' };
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

function updateTheme(value) {
  document.documentElement.dataset.theme = value;
  try { localStorage.setItem('mycheongyak-theme', value); } catch { /* 저장소 제한 환경 */ }
}

try {
  const saved = localStorage.getItem('mycheongyak-theme');
  if (['light', 'dark'].includes(saved)) theme.value = saved;
} catch { /* 저장소 제한 환경 */ }
updateTheme(theme.value);
theme.addEventListener('change', () => updateTheme(theme.value));

function explore(home = false) {
  const intro = layout ? layout.introduction(home) : `<div class="hero">
    <div><h1>청약 공고 탐색</h1><p>지역과 모집 유형을 골라 청약 일정과 공급 정보를 살펴보세요.</p></div>
    <a class="button" href="#profile">내 청약 정보 입력 <span aria-hidden="true">→</span></a>
  </div>`;
  const lookup = layout?.lookup ?? `<form id="lookup" class="lookup"><label>공고 번호 <input name="id" inputmode="numeric" pattern="[0-9]+" required placeholder="예: 1024"></label><button>상세 조회</button></form>`;
  main.innerHTML = intro + `<section class="workspace" aria-labelledby="explore-title">
    <div class="workspace-heading"><div><span class="label">예시 데이터</span><h2 id="explore-title">${layout ? '청약 공고' : '공고 둘러보기'}</h2></div>${lookup}</div>
    ${layout ? '' : note('아래 목록과 지도는 가상 공고입니다. 공고 번호를 입력하면 서버에 저장된 공고를 조회합니다.')}
    <div class="filters">
      <label>공고 검색<input type="search" id="query" placeholder="단지명 또는 시·군·구"></label>
      <label>지역<select id="region"><option value="">전체 지역</option><option>서울</option><option>경기</option></select></label>
      <label>모집 유형<select id="kind"><option value="">전체 유형</option><option>본청약</option><option>임대 모집</option><option>잔여세대</option></select></label>
      <label>주택 유형<select id="housing"><option value="">전체</option>${housingTypes.map((type,index) => `<option value="${index}">${type}</option>`).join('')}</select></label>
      <label>공급 방식<select id="supply"><option value="">전체</option>${[...new Set(examples.flatMap(({supply}) => supply))].map((type) => `<option>${type}</option>`).join('')}</select></label>
      <label>최소 전용면적 (m²)<input type="number" min="0" id="size" placeholder="전체"></label>
      <label>예시 접수일<input type="number" min="1" max="31" id="day" placeholder="전체"></label>
      ${layout ? '' : '<button id="reset" type="button">초기화</button>'}
    </div>
    ${layout ? layout.resultsControls() : '<div class="results-heading"><p id="count" aria-live="polite"></p><div class="view-switch"><button id="list" type="button">목록</button><button id="map" type="button">지도</button></div></div>'}
    ${layout ? `<div class="variant-results" data-view="${search.view}">
      <div id="variant-map"></div>
      <section class="variant-list" aria-label="공고 목록">
        <div class="variant-list-header"><p id="count" aria-live="polite"></p><label>정렬 <select id="notice-order"><option value="sample">예시 순서</option><option value="deadline">접수 마감일순</option><option value="name">이름순</option></select></label></div>
        <div id="results"></div>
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
  if (layout) {
    for (const button of main.querySelectorAll('[data-group]')) {
      button.onclick = () => {
        search.group = button.dataset.group;
        renderResults();
      };
    }
    const order = document.querySelector('#notice-order');
    order.value = search.order;
    order.onchange = () => { search.order = order.value; renderResults(); };
  }
  document.querySelector('#reset').onclick = () => {
    for (const key of filterKeys) {
      search[key] = '';
      document.getElementById(key).value = '';
    }
    search.group = 'all';
    renderResults();
  };
  for (const key of ['list', 'map']) document.getElementById(key).onclick = () => {
    search.view = key;
    renderResults();
  };
  document.querySelector('#lookup').onsubmit = (event) => {
    event.preventDefault();
    location.hash = 'notice/' + new FormData(event.currentTarget).get('id');
  };
  inspection?.context(['list', 'map', 'detail'], { detail: () => { location.hash = 'notice/1024'; } });
  renderResults();
}

function renderResults() {
  let items = examples.filter((item) => `${item.name} ${item.area}`.includes(search.query.trim())
    && item.area.startsWith(search.region)
    && (!search.kind || item.kind === search.kind)
    && (search.housing === '' || item.type === Number(search.housing))
    && (!search.supply || item.supply.includes(search.supply))
    && (!search.size || item.size >= Number(search.size))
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
    main.querySelector('#variant-map').innerHTML = layout.mapFigure(items);
    main.querySelector('#results').innerHTML = unavailable
      ? `<div class="variant-empty"><h3>자격 분석 준비 중</h3><p>자격 분석에 연결되면 후보와 제외 공고를 확인할 수 있습니다.</p><a href="#profile">내 청약 정보 입력</a></div>`
      : items.length ? `<ul class="notice-list">${items.map((item) => `<li><a class="notice-row" href="#example/${item.id}">
        <span class="notice-content"><small>${housingTypes[item.type]} · ${item.kind}</small><strong>${item.name}</strong><small>${item.area} · ${item.size ? item.size + ' m²' : '면적 미확인'}</small></span>
        <span class="row-meta">접수 ${item.start}~${item.end}일 <span aria-hidden="true">↗</span></span>
      </a></li>`).join('')}</ul>` : '<p class="variant-empty">조건과 일치하는 예시 공고가 없습니다.</p>';
  }
  document.querySelector('#count').textContent = `예시 공고 ${items.length}건`;
  for (const key of ['list', 'map']) document.getElementById(key).setAttribute('aria-pressed', String(key === search.view));
  if (layout) return;
  const rows = items.map((item) => `<li><a class="notice-row" href="#example/${item.id}">
    <span><small>${item.area} · ${item.kind}</small><strong>${item.name}</strong></span>
    <span class="row-meta"><span>예시 접수 ${item.start}~${item.end}일</span><span aria-hidden="true">↗</span></span>
  </a></li>`).join('');
  const map = `<figure class="map-example"><figcaption>예시 위치도 · 실제 지리와 무관</figcaption>
    <div class="map-grid">${items.map((item) => `<a href="#example/${item.id}" aria-label="${item.name}" title="${item.name}" class="map-pin pin-${item.id}">${item.id}</a>`).join('')}</div></figure>`;
  document.querySelector('#results').innerHTML = items.length
    ? `<div class="${search.view === 'map' ? 'map-layout' : ''}">${search.view === 'map' ? map : ''}<ul class="notice-list">${rows}</ul></div>`
    : note('조건과 일치하는 예시 공고가 없습니다.');
}

function calendar() {
  const scheduleFilters = [['start', '접수 시작'], ['end', '접수 마감'], ['result', '당첨 발표'], ['contract', '계약']];
  const events = examples.flatMap((item) => scheduleFilters
    .filter(([key]) => item[key] != null)
    .map(([key, label]) => ({ item, key, label, day: item[key] })));
  main.innerHTML = heading('청약 일정', '날짜를 선택해 그날의 접수·발표·계약 일정을 확인하세요.') +
    note('가상 공고의 예시 일정입니다. 실제 날짜나 접수 가능 여부를 나타내지 않습니다.') +
    `<div class="detail-grid"><section><h2>예시 달력</h2><label>일정 유형 <select id="schedule-filter"><option value="">전체</option>${scheduleFilters.map(([key, label]) => `<option value="${key}">${label}</option>`).join('')}</select></label>
    <div class="calendar-grid" id="calendar-grid" aria-label="날짜 선택">
      ${Array.from({length: 31}, (_, index) => `<button type="button" data-day="${index + 1}"><span>${index + 1}</span><small></small></button>`).join('')}
    </div></section><section><h2 id="schedule-heading">선택 날짜</h2><ol class="schedule-list" id="schedule-results" aria-live="polite"></ol></section></div>`;
  const dayButtons = [...main.querySelectorAll('[data-day]')];
  const filter = main.querySelector('#schedule-filter');
  let day = Math.min(...events.map((event) => event.day));
  function render() {
    const visible = events.filter((event) => !filter.value || event.key === filter.value);
    for (const button of dayButtons) {
      const date = Number(button.dataset.day);
      const count = visible.filter((event) => event.day === date).length;
      button.setAttribute('aria-pressed', String(date === day));
      button.setAttribute('aria-label', `${date}일, 예시 일정 ${count}건`);
      button.querySelector('small').textContent = count ? `${count}건` : '';
    }
    main.querySelector('#schedule-heading').textContent = `${day}일 일정`;
    main.querySelector('#schedule-results').innerHTML = visible.filter((event) => event.day === day)
      .map(({ item, label }) => `<li><div><small>${label}</small><br><a href="#example/${item.id}">${item.name}</a></div></li>`).join('')
      || '<li>선택한 날짜에 예시 일정이 없습니다.</li>';
  }
  filter.onchange = render;
  for (const button of dayButtons) button.onclick = () => { day = Number(button.dataset.day); render(); };
  render();
  inspection?.context(['calendar']);
}

function example(id) {
  const item = examples.find((entry) => String(entry.id) === id);
  if (!item) { missing(); return; }
  const schedule = `<section><h2>모집 정보</h2><dl><dt>공급 유형</dt><dd>${item.supply.join(', ')}</dd><dt>전용면적</dt><dd>${item.size ? item.size + ' m²' : '미확인'}</dd>
      <dt>접수 기간</dt><dd>${item.start}~${item.end}일</dd>${layout ? `<dt>당첨 발표</dt><dd>${item.result}일</dd>` : ''}</dl></section>`;
  const finance = `<section><h2>필요 자금</h2><dl><dt>${item.rent ? '보증금' : '가격'}</dt><dd>${item.price == null ? '미확인' : won.format(item.price) + '만 원'}</dd>
      ${item.rent ? `<dt>월 임대료</dt><dd>${item.rent}만 원</dd>` : ''}</dl></section>`;
  const facilities = `<section><h2>생활환경</h2>${layout ? layout.mapFigure([item]) : ''}<p>시설별 예시 도보 시간</p><dl>${facilityNames.map((name, index) => `<dt>${name}</dt><dd>${item.walk[index] == null ? '미확인' : item.walk[index] + '분'}</dd>`).join('')}</dl></section>`;
  const qualification = `<section><h2>자격 확인</h2><p>자격 분석 API는 준비 중입니다. 공고의 공급 유형별 신청 조건을 공식 공고문에서 확인하세요.</p><a href="#analysis">자격 분석 화면 예시 →</a></section>`;
  const guide = '<section><h2>공식 신청 안내</h2><p>가상 공고에는 공식 원문이 제공되지 않습니다.</p><a href="#guide">청약 신청 절차 보기</a></section>';
  main.innerHTML = `<a class="back" href="#explore">← 공고 탐색</a>` + heading(item.name, `${item.area} · ${item.kind}`)
    + note('가상 공고입니다. 접수, 자격, 가격 및 시설 정보는 예시입니다.')
    + (layout ? layout.detailPanels({ facilities, qualification, schedule, finance, guide })
      : `<div class="detail-grid">${schedule}${finance}${facilities}${qualification}</div>`);
  inspection?.context(['eligibility', 'finance', 'map']);
}

function modelsMarkup(models, supplies) {
  return models.length ? `<ul class="model-list">${models.map((model) => `<li>
    <strong>${escape(model.name)}</strong><p>전용 ${escape(model.exclusiveAreaM2)} m² · 최고가 ${model.topPriceWon == null ? '미확인' : won.format(model.topPriceWon) + '원'}</p>
    <p>${(model.supplyQuantities ?? []).map((quantity) => `${escape(supplies.get(quantity.supplyId))} ${quantity.householdCount == null ? '미확인' : won.format(quantity.householdCount) + '세대'}`).join(' · ')}</p>
  </li>`).join('')}</ul>` : '<p>확인된 주택형이 없습니다.</p>';
}

async function detail(id, signal) {
  const load = () => detail(id, signal);
  inspection?.context(layout ? ['detail', 'map', 'eligibility', 'finance'] : ['detail', 'eligibility', 'finance'], { detail: load });
  main.innerHTML = '<a class="back" href="#explore">← 공고 탐색</a><h1>공고 상세</h1><p role="status">공고를 불러오고 있습니다.</p>';
  try {
    const data = await request('detail', { id, signal });
    if (signal.aborted) return;
    if (data.id !== id.replace(/^0+(?=\d)/, '') || typeof data.title !== 'string' || !Array.isArray(data.complexes) || !Array.isArray(data.schedules) || !Array.isArray(data.supplies)) throw new Error('공고 응답 형식이 다릅니다.');
    const supplies = new Map(data.supplies.map((entry) => [entry.id, supplyName[entry.type] ?? entry.type]));
    const links = `<p class="links">${sourceLink(data.officialUrl, '공식 공고문 ↗')} ${sourceLink(data.cancellationNoticeUrl, '취소 공고문 ↗')}</p>`;
    const schedule = `<section><h2>모집 일정</h2>
      ${data.schedules.length ? `<ul class="model-list">${data.schedules.map((schedule) => `<li><strong>${escape(scheduleName[schedule.type] ?? schedule.type)}</strong><p>${escape(schedule.startsOn)} ~ ${escape(schedule.endsOn)}${schedule.supplyId == null ? '' : ` · ${escape(supplies.get(schedule.supplyId))}`}</p></li>`).join('')}</ul>` : '<p>확인된 일정이 없습니다.</p>'}</section>`;
    const finance = `<section><h2>주택형과 공급 수량</h2>${data.complexes.map((complex) => `<h3>${escape(complex.name)}</h3>${modelsMarkup(complex.housingModels ?? [], supplies)}`).join('')}
      ${data.unassignedHousingModels?.length ? `<h3>단지 연결 미확인</h3>${modelsMarkup(data.unassignedHousingModels, supplies)}` : ''}
      ${!data.complexes.length && !data.unassignedHousingModels?.length ? '<p>확인된 주택형이 없습니다.</p>' : ''}</section>`;
    const qualification = `<section><h2>자격과 필요 자금</h2><p>자격 판정과 필요 자금 계산은 연동 준비 중입니다.</p><a href="#profile">내 청약 정보 입력 →</a></section>`;
    const missingFields = data.missingFields?.length ? `<section><h2>원천 데이터 누락</h2><ul>${data.missingFields.map((item) => `<li>${escape(item.field)} · ${escape(item.cause)}</li>`).join('')}</ul></section>` : '';
    const facilities = `<section><h2>위치와 생활환경</h2>
      <dl><dt>공고 주소</dt><dd>${escape(data.noticeAddress)}</dd></dl>
      <p>시설과 도보 경로는 지도 API 연동 후 제공됩니다.</p></section>`;
    main.innerHTML = `<a class="back" href="#explore">← 공고 탐색</a>`
      + heading(data.title, `${regionName[data.region] ?? '지역 미확인'} · ${data.noticeAddress ?? '주소 미확인'}`)
      + `<p class="note">백엔드 조회 · ${escape(sourceName[data.sourceStatus] ?? '상태 미확인')} · 모집공고일 ${escape(data.noticeDate)}</p>`
      + links
      + (layout ? layout.detailPanels({ facilities, qualification, schedule, finance, guide: `<section><h2>공식 신청 안내</h2><a href="#guide">청약 신청 절차 보기</a></section>${missingFields}` })
        : `<div class="detail-grid">${schedule}${finance}${qualification}${missingFields}</div>`);
    layout?.animatePage(main);
  } catch (error) {
    if (signal.aborted) return;
    main.innerHTML = '<a class="back" href="#explore">← 공고 탐색</a><h1>공고 상세</h1>'
      + note(error.status === 404 ? '해당 번호의 공고를 찾을 수 없습니다.' : '공고를 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.')
      + '<button id="retry">다시 조회</button>';
    document.querySelector('#retry').onclick = load;
  }
}

function profile(signal) {
  main.innerHTML = heading('내 청약 정보', '비회원 임시 답변을 저장하거나 현재 브라우저에서 복원할 수 있습니다.')
    + `<section class="form-panel">
      ${note('입력은 선택입니다. 저장한 답변은 7일 뒤 만료되며, 현재 서버에서는 저장 후 수정과 삭제가 준비 중입니다. 개발·시연 중에는 테스트 정보만 사용해 주세요.')}
      <form id="draft-form">
        <label>생년월일 <input type="date" name="birthDate"></label>
        <label>현재 거주 시도 <select name="sidoCode"><option value="">미입력</option><option value="null">잘 모르겠어요</option><option value="11">서울특별시</option><option value="41">경기도</option></select></label>
        <label>청약통장 종류 <select name="accountType"><option value="">미입력</option><option value="null">잘 모르겠어요</option><option value="HOUSING_SUBSCRIPTION_SAVINGS">주택청약종합저축</option><option value="SUBSCRIPTION_DEPOSIT">청약예금</option><option value="SUBSCRIPTION_INSTALLMENT">청약부금</option><option value="NONE">없음</option></select></label>
        <label>가입기간 산정 시작일 <input type="date" name="qualifyingJoinedOn"></label>
        <label>인정 금액 (원) <input type="number" name="recognizedAmountWon" min="0" max="9007199254740991" step="1"></label>
        <div class="form-actions"><button class="button" type="submit">임시 저장</button><button type="button" id="restore">저장 답변 복원</button></div>
      </form>
      <p id="draft-status" role="status"></p>
    </section>`;
  const form = document.querySelector('#draft-form');
  const profileSteps = layout?.mountProfileSteps(form);
  const message = document.querySelector('#draft-status');
  let busy = false;
  async function submit(key, body) {
    if (busy || signal.aborted) return;
    busy = true;
    for (const button of form.querySelectorAll('button')) button.disabled = true;
    message.textContent = '서버에 요청하고 있습니다.';
    try {
      const draft = await request(key, { body, signal });
      if (signal.aborted) return;
      if (!draft.answers || typeof draft.expiresAt !== 'string') throw new Error('응답 형식 오류');
      if (key === 'draft') {
        form.elements.birthDate.value = draft.answers.birthDate ?? '';
        const current = draft.answers.residence?.current;
        const account = draft.answers.subscriptionAccount;
        form.elements.sidoCode.value = current?.sidoCode === null ? 'null' : current?.sidoCode ?? '';
        form.elements.accountType.value = account?.type === null ? 'null' : account?.type ?? '';
        form.elements.qualifyingJoinedOn.value = account?.qualifyingJoinedOn ?? '';
        form.elements.recognizedAmountWon.value = account?.recognizedAmountWon ?? '';
      }
      message.textContent = `${key === 'save' ? '저장했습니다.' : '복원했습니다.'} 만료 시각 ${new Date(draft.expiresAt).toLocaleString('ko-KR')}`;
    } catch (error) {
      if (signal.aborted) return;
      message.textContent = {
        400: '입력값을 확인해 주세요.',
        403: '서버가 현재 출처의 저장 요청을 허용하지 않습니다.',
        404: '현재 브라우저에 복원할 답변이 없습니다.',
        409: '이미 저장된 답변이 있습니다. 복원 버튼을 사용해 주세요.'
      }[error.status] ?? '요청을 완료하지 못했습니다. 잠시 뒤 다시 시도해 주세요.';
    } finally {
      busy = false;
      for (const button of form.querySelectorAll('button')) button.disabled = false;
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
    if (sidoCode) answers.residence = { current: { sidoCode: sidoCode === 'null' ? null : sidoCode } };
    const account = {};
    if (accountType) account.type = accountType === 'null' ? null : accountType;
    if (qualifyingJoinedOn) account.qualifyingJoinedOn = qualifyingJoinedOn;
    if (recognizedAmountWon !== '') account.recognizedAmountWon = Number(recognizedAmountWon);
    if (Object.keys(account).length) answers.subscriptionAccount = account;
    if (!Object.keys(answers).length) { message.textContent = '항목을 하나 이상 입력해 주세요.'; return; }
    if (inspection?.isOpen()) {
      message.textContent = '저장 기능은 서비스 모드에 있습니다. API 검증 패널에서는 조회를 다시 실행할 수 있습니다.';
      return;
    }
    submit('save', answers);
  };
  document.querySelector('#restore').onclick = () => submit('draft');
  inspection?.context(['draft', 'save', 'eligibility'], { draft: () => submit('draft') });
}

function missing() {
  main.innerHTML = heading('페이지를 찾을 수 없습니다', '공고 탐색에서 다시 시작해 주세요.') + '<a href="#explore">공고 탐색으로 이동</a>';
}

function route(event) {
  if (layout) main.classList.remove('variant-profile');
  active?.abort();
  active = new AbortController();
  const [page, id] = (location.hash.slice(1) || (layout ? 'home' : 'explore')).split('/');
  inspection?.context([]);
  for (const link of document.querySelectorAll('nav a')) {
    if (link.hash === '#' + (layout && ['notice', 'example'].includes(page) ? 'explore' : page)) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  }
  if (page === 'explore' || (layout && page === 'home')) explore(page === 'home');
  else if (page === 'calendar') calendar();
  else if (page === 'profile') profile(active.signal);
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
  } else if (page === 'analysis') {
    main.innerHTML = heading('청약 자격 분석', '공급 방식마다 확인해야 할 조건을 살펴보세요.')
      + note('결과 화면 예시입니다. 입력하신 답변을 사용하거나 실제 자격을 판정하지 않습니다.')
      + `<section class="form-panel"><h2>일반공급 예시</h2><dl>
      <dt>종합 결과</dt><dd>추가 확인 필요</dd>
      <dt>연령 요건</dt><dd>모집공고일 기준 확인</dd>
      <dt>거주지역 조건</dt><dd>공고문에 명시된 거주기간 및 해당지역 기준 확인</dd>
      <dt>청약통장 요건</dt><dd>가입기간 산정일과 인정 금액 확인</dd></dl>
      <a href="#profile">비회원 청약 정보 입력</a></section>`;
    inspection?.context(['eligibility']);
  } else if (page === 'dashboard') {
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
