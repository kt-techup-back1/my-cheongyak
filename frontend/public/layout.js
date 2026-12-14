export const sections = [['all', '전체'], ['candidate', '후보'], ['excluded', '제외'], ['closed', '마감']];

export const lookup = `<form id="lookup" class="lookup"><label>공고 번호
  <input name="id" inputmode="numeric" pattern="[0-9]+" required placeholder="예: 1024"></label><button>상세 조회</button></form>`;

export function filterDropdown(key, title, options, escape) {
  return `<div id="${key}" class="filter-picker${key === 'region' ? '' : ' filter-extra'}" data-filter-picker>
    <span id="filter-label-${key}">${title}</span>
    <button type="button" class="filter-trigger" popovertarget="filter-options-${key}" aria-expanded="false"
      aria-labelledby="filter-label-${key} filter-value-${key}">
      <span id="filter-value-${key}" data-filter-value>전체</span>
      <svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true"><path d="m4 6 4 4 4-4" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>
    </button>
    <section class="filter-popover" id="filter-options-${key}" popover aria-label="${title} 필터">
      <header><strong>${title}</strong><small>복수 선택 가능</small></header>
      <div class="filter-options" role="group" aria-label="${title} 선택">
        <label class="filter-option"><input type="checkbox" data-filter-all autofocus><span>전체</span></label>
        ${options.map(([value, label]) => `<label class="filter-option"><input type="checkbox" value="${escape(value)}" data-filter-option><span>${escape(label)}</span></label>`).join('')}
      </div>
      <footer><button type="button" data-filter-reset>초기화</button><button type="button" class="button" data-filter-apply>적용</button></footer>
    </section>
  </div>`;
}

function placeDropdown(trigger, panel, minimumWidth, open = false) {
  const gutter = 12;
  const gap = 6;
  if (open) {
    const below = innerHeight - trigger.getBoundingClientRect().bottom;
    const minimum = Math.min(340, Math.floor(innerHeight / 2));
    if (below < minimum) window.scrollBy({ top: minimum - below, behavior: 'instant' });
  }
  const bounds = trigger.getBoundingClientRect();
  const service = trigger.closest('.service-content').getBoundingClientRect();
  const width = Math.min(Math.max(minimumWidth, bounds.width), service.width - gutter * 2);
  const left = Math.min(Math.max(service.left + gutter, bounds.left), service.right - width - gutter);
  const top = bounds.bottom + gap;
  panel.style.width = `${width}px`;
  panel.style.left = `${left}px`;
  panel.style.top = `${top}px`;
  panel.style.maxHeight = `${Math.max(0, innerHeight - top - gutter)}px`;
}

function mountDropdown(trigger, panel, { minimumWidth, signal, prepare }) {
  panel.addEventListener('beforetoggle', ({ newState }) => {
    const opening = newState === 'open';
    trigger.setAttribute('aria-expanded', String(opening));
    if (!opening) return;
    prepare();
    placeDropdown(trigger, panel, minimumWidth, true);
  });
  const reposition = () => {
    if (panel.matches(':popover-open')) placeDropdown(trigger, panel, minimumWidth);
  };
  window.addEventListener('resize', reposition, { signal });
  window.addEventListener('scroll', reposition, { signal, passive: true });
  return () => {
    panel.hidePopover();
    trigger.focus({ preventScroll: true });
  };
}

export function mountSingleDropdown(select, title, key, signal) {
  if (!select || !('showPopover' in HTMLElement.prototype)) return;
  const nativeLabel = select.closest('label');
  const field = document.createElement('div');
  field.className = 'single-dropdown';
  field.innerHTML = `<span id="${key}-label">${title}</span>
    <button type="button" class="filter-trigger" popovertarget="${key}-options" aria-expanded="false"
      aria-labelledby="${key}-label ${key}-value"><span id="${key}-value"></span><i aria-hidden="true"></i></button>
    <section popover class="filter-popover single-dropdown-popover" id="${key}-options" aria-label="${title} 선택">
      <div class="filter-options"></div>
    </section>`;
  nativeLabel.hidden = true;
  nativeLabel.after(field);
  const trigger = field.querySelector('button');
  const panel = field.querySelector('[popover]');
  const options = panel.querySelector('.filter-options');
  const value = trigger.querySelector('span');
  const sync = () => { value.textContent = select.selectedOptions[0]?.textContent ?? ''; };
  select.addEventListener('change', sync);
  select.addEventListener('dropdown-sync', sync);
  sync();

  function prepare() {
    options.replaceChildren(...[...select.options].map((option) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'single-dropdown-option';
      button.textContent = option.textContent;
      button.disabled = option.disabled;
      button.setAttribute('aria-pressed', String(option.selected));
      button.autofocus = option.selected && !option.disabled;
      button.onclick = () => {
        select.value = option.value;
        select.dispatchEvent(new Event('change'));
        close();
      };
      return button;
    }));
  }
  const close = mountDropdown(trigger, panel, { minimumWidth: 200, signal, prepare });
}

export function mountFilterDropdowns(container, search, onApply, signal) {
  const controls = [];
  for (const field of container.querySelectorAll('[data-filter-picker]')) {
    const { id: key } = field;
    const trigger = field.querySelector('.filter-trigger');
    const summary = field.querySelector('[data-filter-value]');
    const panel = field.querySelector('.filter-popover');
    const all = panel.querySelector('[data-filter-all]');
    const options = [...panel.querySelectorAll('[data-filter-option]')];

    function syncOptions(values) {
      for (const option of options) option.checked = values.includes(option.value);
      all.checked = values.length === 0;
    }
    function renderSummary() {
      const labels = options.filter((option) => search[key].includes(option.value)).map((option) => option.nextElementSibling.textContent);
      summary.textContent = labels.length > 1 ? `${labels[0]} 외 ${labels.length - 1}개` : labels[0] ?? '전체';
      trigger.toggleAttribute('data-filter-active', labels.length > 0);
    }
    const close = mountDropdown(trigger, panel, {
      minimumWidth: 320, signal, prepare: () => syncOptions(search[key])
    });
    all.onchange = () => syncOptions([]);
    for (const option of options) {
      option.onchange = () => { all.checked = !options.some(({ checked }) => checked); };
    }
    panel.querySelector('[data-filter-reset]').onclick = () => syncOptions([]);
    panel.querySelector('[data-filter-apply]').onclick = () => {
      search[key] = options.filter(({ checked }) => checked).map(({ value }) => value);
      renderSummary();
      close();
      onApply();
    };
    controls.push(renderSummary);
    renderSummary();
  }
  return () => {
    container.querySelector('.filter-popover:popover-open')?.hidePopover();
    for (const render of controls) render();
  };
}

export function homeMarkup({ query, range, events }) {
  return `<div class="home-dashboard">
    <section class="home-search-panel" aria-labelledby="home-title">
      <h1 id="home-title">내 집을 향한 첫 청약</h1>
      <p>관심 지역의 모집공고와 접수 정보를 찾아보세요.</p>
      <form id="home-search" role="search">
        <label for="home-region-query">지역 검색</label>
        <div class="home-search-fields">
          <input type="search" id="home-region-query" name="query" value="${query}" placeholder="예: 서울, 창동" required>
          <button class="button" type="submit">공고 검색</button>
        </div>
      </form>
    </section>
    <div class="home-overview">
      <section class="home-week" aria-labelledby="home-week-title">
        <header>
          <div><h2 id="home-week-title">이번 주 청약 일정</h2>
          <p>${range} <span class="home-example-label">예시 일정</span></p></div>
          <a href="#calendar">전체 일정 보기 <span aria-hidden="true">↗</span></a>
        </header>
        ${events.length ? `<ul class="home-schedule">
          ${events.map(({ item, key, label, date }) => `<li><a href="#example/${item.id}">
            <time datetime="${date.toISOString().slice(0,10)}">${date.getUTCMonth() + 1}월 <strong>${date.getUTCDate()}일</strong></time>
            <span><strong>${item.name}</strong><small>${item.area}</small></span>
            <span class="home-schedule-type" data-event="${key}">${label}</span>
          </a></li>`).join('')}
        </ul>` : '<p class="home-no-events">이번 주에 표시할 예시 일정이 없습니다.</p>'}
      </section>
      <section class="home-preparation" aria-labelledby="home-preparation-title">
        <h2 id="home-preparation-title">내 청약 준비</h2>
        <p id="home-preparation-description">거주지와 청약통장 정보를 미리 입력해 둘 수 있어요.</p>
        <a class="button" id="home-preparation-link" href="#profile">청약 정보 입력하기</a>
      </section>
    </div>
  </div>`;
}

export function introduction() {
  return `<div class="hero variant-intro">
    <div><h1>청약 공고 탐색</h1>
    <p>관심 지역과 공급 유형으로 공고를 좁혀 보세요.</p></div>
    <a class="button" href="#profile">내 조건 입력 <span aria-hidden="true">↗</span></a>
  </div>`;
}

export function highlightMapResults(results) {
  let hovered;
  let focused;

  function update() {
    const activeId = focused ?? hovered;
    for (const item of results.querySelectorAll('[data-notice]')) {
      item.classList.toggle('notice-highlight', item.dataset.notice === activeId);
    }
  }

  for (const [enter, leave, set] of [
    ['pointerover', 'pointerout', (id) => { hovered = id; }],
    ['focusin', 'focusout', (id) => { focused = id; }]
  ]) {
    results.addEventListener(enter, (event) => {
      if (!(event.target instanceof Element)) return;
      const target = event.target.closest('[data-notice]');
      if (!target) return;
      set(target.dataset.notice);
      update();
    });
    results.addEventListener(leave, (event) => {
      if (!(event.target instanceof Element)) return;
      const target = event.target.closest('[data-notice]');
      if (!target || (event.relatedTarget instanceof Node && target.contains(event.relatedTarget))) return;
      set(undefined);
      update();
    });
  }
  return () => { hovered = undefined; focused = undefined; update(); };
}

export function resultsControls() {
  return `<div class="variant-controls">
    <div class="variant-tabs" role="group" aria-label="공고 분류">${sections.map(([key, label]) => `<button type="button" data-group="${key}">${label}</button>`).join('')}</div>
    <button type="button" id="reset">조건 초기화</button>
  </div>
  <div class="view-switch" role="group" aria-label="검색 결과 보기"><button id="list" type="button">목록</button><button id="map" type="button">지도</button></div>`;
}

export function naverSearchUrl(query) {
  return `https://map.naver.com/p/search/${encodeURIComponent(query)}`;
}

export async function mountNoticeLocation(figure, address, signal) {
  const status = figure.querySelector('[role="status"]');
  const viewport = figure.querySelector('.naver-map');
  const key = document.documentElement.dataset.naverMapClientId;
  if (!address || !key) {
    status.textContent = address ? '네이버지도 연결이 준비 중입니다.' : '공고에 확인된 주소가 없습니다.';
    return;
  }
  function showError(error) {
    if (signal.aborted) return;
    viewport.hidden = true;
    status.textContent = error.message || '네이버지도를 불러오지 못했습니다.';
  }
  status.textContent = '네이버지도에서 공고 위치를 찾고 있습니다.';
  try {
    const [{ resolveNoticeLocation }, { mountNaverMap }] = await Promise.all([
      import('./notice-location.js'), import('./naver-map.js')
    ]);
    const location = await resolveNoticeLocation({ address, clientId: key, signal });
    if (signal.aborted) return;
    if (!location) throw new Error('공고 주소와 일치하는 위치를 찾지 못했습니다.');
    viewport.hidden = false;
    await mountNaverMap(viewport, key, signal, showError, { location });
    if (!signal.aborted && !viewport.hidden) status.textContent = '네이버지도 · 공고 주소 기준 위치';
  } catch (error) {
    showError(error);
  }
}

export function mapPanel(container, signal) {
  const key = document.documentElement.dataset.naverMapClientId;
  container.innerHTML = `<div class="map-provider">
    <p role="status">${key ? '네이버지도 불러오는 중' : '예시 위치도'}</p>
    <a href="${naverSearchUrl('서울특별시')}" target="_blank" rel="noopener noreferrer">네이버지도에서 열기 ↗</a>
  </div>
  <div class="naver-map" aria-label="네이버지도 서울·경기" role="region"${key ? '' : ' hidden'}></div>
  <div class="map-fallback"${key ? ' hidden' : ''}></div>`;
  const status = container.querySelector('[role="status"]');
  const viewport = container.querySelector('.naver-map');
  const fallback = container.querySelector('.map-fallback');
  let items = [];
  let fallbackLabel;
  function showFallback(error) {
    if (signal.aborted) return;
    status.textContent = `${error.message} 예시 위치도를 표시합니다.`;
    viewport.hidden = true;
    fallback.innerHTML = mapFigure(items, fallbackLabel);
    fallback.hidden = false;
  }
  if (key) {
    import('./naver-map.js').then(({ mountNaverMap }) => {
      if (signal.aborted) return;
      return mountNaverMap(viewport, key, signal, showFallback);
    }).then(() => {
      if (!signal.aborted && fallback.hidden) {
        status.textContent = '네이버지도 · 실제 공고 위치 연동 준비 중';
      }
    }).catch(showFallback);
  }
  return (visibleItems, label) => {
    items = visibleItems;
    fallbackLabel = label;
    if (!key) status.textContent = label ? '참고 지도' : '예시 위치도';
    if (!fallback.hidden) fallback.innerHTML = mapFigure(items, fallbackLabel);
  };
}

function mapFigure(items, label = '가상 핀 · 실제 위치와 무관') {
  return `<figure class="map-example">
    <figcaption>${label}</figcaption>
    <div class="map-grid">
      ${items.map((item) => `<a href="#example/${item.id}" aria-label="${item.name}" title="${item.name}" data-notice="${item.id}" class="map-pin pin-${item.id}">${item.id}</a>`).join('')}
    </div>
    <p class="map-credit">지도 배경(2014) <a href="https://commons.wikimedia.org/wiki/File:Map_Seoul.jpg" target="_blank" rel="noopener noreferrer">XIIIfromTOKYO · OpenStreetMap 기여자</a> · <a href="https://creativecommons.org/licenses/by-sa/2.0/" target="_blank" rel="noopener noreferrer">CC BY-SA 2.0</a> (크기·형식 변경)</p>
  </figure>`;
}

export function animatePage(element) {
  if (!element.animate) return;
  for (const animation of element.getAnimations()) animation.cancel();
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  element.animate(
    [{ opacity: .9, transform: 'translateY(4px)' }, { opacity: 1, transform: 'translateY(0)' }],
    { duration: 200, easing: 'cubic-bezier(.2,.7,.3,1)' }
  );
}

export function detailPanels({ facilities, schedule, finance, guide }) {
  return `<div class="notice-detail">
    ${facilities}
    <div class="detail-grid variant-detail">
      <div class="variant-stack">${schedule}</div>
      <div class="variant-stack">${finance}${guide}</div>
    </div>
  </div>`;
}

const facilityIcons = {
  '지하철역': '<rect x="5" y="3" width="14" height="15" rx="4"/><path d="M5 11h14M8 21l2-3m6 3-2-3M9 15h.01M15 15h.01"/>',
  '버스정류장': '<rect x="4" y="3" width="16" height="16" rx="3"/><path d="M4 11h16M7 21v-2m10 2v-2M8 15h.01M16 15h.01"/>',
  '편의점': '<path d="M4 9h16v12H4zM3 9l2-6h14l2 6M9 21v-7h6v7"/>',
  '마트·슈퍼마켓': '<path d="M3 5h2l3 11h10l3-8H6M9 20h.01M17 20h.01"/>',
  '대형마트': '<path d="M4 9h16v12H4zM3 9l2-5h14l2 5M8 13h3v3H8zm5 0h3v3h-3z"/>',
  '의료시설': '<path d="M12 3v18M3 12h18"/>',
  '어린이집·유치원': '<path d="M3 20V9l9-6 9 6v11H3zm6 0v-6h6v6"/>',
  '초등학교': '<path d="M3 9l9-5 9 5-9 5-9-5zm4 3v6l5 3 5-3v-6"/>',
  '헬스장': '<path d="M6 8v8m12-8v8M3 10v4m18-4v4M6 12h12"/>',
  '공원': '<path d="M12 3 5 13h4l-5 5h16l-5-5h4L12 3zm0 15v4"/>',
};

function facilityIcon(name) {
  const shape = facilityIcons[name] ?? '<circle cx="12" cy="12" r="5"/>';
  return `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.85"
    stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">${shape}</svg>`;
}

export function sampleNeighborhood(item, facilityNames, qualification) {
  const facilities = facilityNames.map((name, index) => {
    const time = item.walk[index];
    return { name, number: index + 1, time, label: time == null ? '시간 미확인' : `도보 ${time}분` };
  });
  return `<section class="neighborhood-panel" aria-labelledby="neighborhood-title">
    <header class="neighborhood-header">
      <div><h2 id="neighborhood-title">주변 생활환경</h2><p>아이콘으로 위치를 강조하고, 시설 이름으로 핀을 켜거나 끌 수 있습니다.</p></div>
      <span class="neighborhood-reference">도보 10분 기준 · 예시</span>
    </header>
    <div class="neighborhood-actions">
      <button type="button" data-facilities="show">전체 표시</button>
      <button type="button" data-facilities="hide">전체 해제</button>
    </div>
    <div class="neighborhood-grid">
      <figure class="neighborhood-map">
        <div class="neighborhood-map-image" role="img" aria-label="생활환경 예시 지도. 이 지도는 실제 단지와 시설의 위치를 나타내지 않습니다.">
          <span class="neighborhood-radius" aria-hidden="true"></span>
          <span class="neighborhood-home" aria-hidden="true"><img src="/mark.svg" width="29" height="29" alt=""></span>
          ${facilities.filter(({ time }) => time != null).map(({ name, number, label }) =>
            `<span class="neighborhood-pin facility-${number}" data-facility-pin="${number}" aria-hidden="true">
              ${facilityIcon(name)}<small>${name}<br>${label}</small>
            </span>`).join('')}
        </div>
        <figcaption>창동 참고 지도 · <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">© OpenStreetMap 기여자 · ODbL</a></figcaption>
      </figure>
      <div class="neighborhood-sidebar">
        <ul class="facility-list" aria-label="표시할 주변 시설">
          ${facilities.map(({ name, number, label, time }) => `<li class="facility-item facility-${number}">
            <button type="button" class="facility-icon" data-locate-facility="${number}" data-facility-name="${name}"
              aria-label="${name} 위치 강조" aria-pressed="false"${time == null ? ' disabled' : ''}>${facilityIcon(name)}</button>
            <button type="button" class="facility-button" data-facility="${number}" aria-pressed="${time != null}"${time == null ? ' disabled' : ''}>
              <strong>${name}</strong><small>${label}</small>
            </button></li>`).join('')}
        </ul>
        <p class="neighborhood-selection" role="status"></p>
        ${qualification}
      </div>
    </div>
    <p class="neighborhood-note">시설 위치와 도보 시간은 예시입니다. 원은 생활권을 설명하기 위한 표시입니다.</p>
  </section>`;
}

export function mountNeighborhood(panel) {
  const toggles = new Map([...panel.querySelectorAll('button[data-facility]:not(:disabled)')]
    .map((button) => [button.dataset.facility, button]));
  const pins = new Map([...panel.querySelectorAll('[data-facility-pin]')].map((pin) => [pin.dataset.facilityPin, pin]));
  const locators = new Map([...panel.querySelectorAll('[data-locate-facility]:not(:disabled)')]
    .map((button) => [button.dataset.locateFacility, button]));
  const status = panel.querySelector('.neighborhood-selection');
  let highlighted;

  function highlight(id) {
    if (highlighted) {
      pins.get(highlighted).classList.remove('facility-highlight');
      locators.get(highlighted).setAttribute('aria-pressed', 'false');
    }
    highlighted = id;
    if (id) {
      pins.get(id).classList.add('facility-highlight');
      locators.get(id).setAttribute('aria-pressed', 'true');
    }
    status.textContent = id ? `${locators.get(id).dataset.facilityName} 위치를 지도에서 강조했습니다.` : '';
  }

  function toggle(id, visible) {
    const button = toggles.get(id);
    if (button.getAttribute('aria-pressed') === String(visible)) return;
    button.setAttribute('aria-pressed', String(visible));
    const pin = pins.get(id);
    pin.classList.toggle('facility-hidden', !visible);
    if (visible) animateNoticeSwitch(pin);
    else if (highlighted === id) highlight();
  }

  for (const [id, button] of toggles) {
    button.onclick = () => toggle(id, button.getAttribute('aria-pressed') !== 'true');
  }
  for (const [id, button] of locators) {
    button.onclick = (event) => {
      toggle(id, true);
      highlight(id);
      if (event.detail > 0) {
        pins.get(id).scrollIntoView({
          block: 'nearest',
          inline: 'nearest',
          behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
        });
      }
    };
  }
  for (const button of panel.querySelectorAll('[data-facilities]')) {
    button.onclick = () => {
      for (const id of toggles.keys()) toggle(id, button.dataset.facilities === 'show');
    };
  }
}

export function noticeSchedule(entries) {
  const datePattern = /^\d{4}-\d{2}-\d{2}$/;
  const dated = entries.map((entry) => ({
    ...entry,
    periods: (entry.periods ?? [entry]).filter(({ start }) => datePattern.test(start))
  })).filter(({ periods }) => periods.length);
  if (!dated.length) return '<section><h2>청약 일정</h2><p>확인된 일정이 없습니다.</p></section>';
  const dateRange = ({ start, end }) => `<time datetime="${start}">${dateText(start)}</time>${
    end && end !== start && datePattern.test(end) ? ` ~ <time datetime="${end}">${dateText(end)}</time>` : ''
  }`;
  const timeline = (events) => `<ol class="detail-timeline">${events.map(({ label, periods, supply }) => `<li>
    ${periods.map((period, index) => {
      const caption = [index === 0 ? supply : '', period.area].filter(Boolean).join(' · ');
      return `<div class="detail-timeline-row">
        <div class="detail-timeline-date">${dateRange(period)}</div>
        <div>${index === 0 ? `<strong>${label}</strong>` : ''}${caption ? `<small>${caption}</small>` : ''}</div>
      </div>`;
    }).join('')}
  </li>`).join('')}</ol>`;
  const allDates = [...new Set(dated.flatMap(({ periods }) => periods.flatMap(({ start, end }) => [start, end]))
    .filter((date) => datePattern.test(date)))].sort();
  const months = [...new Set(allDates.map((date) => date.slice(0, 7)))];
  return `<section data-notice-schedule>
    <header class="detail-schedule-header">
      <h2>청약 일정</h2>
      <div class="detail-schedule-switch" role="group" aria-label="청약 일정 보기">
        <button type="button" data-schedule-view="timeline" aria-pressed="true">타임라인</button>
        <button type="button" data-schedule-view="calendar" aria-pressed="false">캘린더</button>
      </div>
    </header>
    <div data-schedule-pane="timeline">${timeline(dated)}</div>
    <div data-schedule-pane="calendar" hidden>
      ${months.length > 1 ? `<label>일정 월 <select data-schedule-month>${months.map((month) => `<option>${month}</option>`).join('')}</select></label>` : `<p class="detail-calendar-month">${months[0]}</p>`}
      ${months.map((month, index) => {
        const [year, monthNumber] = month.split('-').map(Number);
        const startWeekday = new Date(Date.UTC(year, monthNumber - 1, 1)).getUTCDay();
        const dayCount = new Date(Date.UTC(year, monthNumber, 0)).getUTCDate();
        return `<div data-month="${month}"${index ? ' hidden' : ''}>
          <div class="detail-calendar-grid">
            ${['일', '월', '화', '수', '목', '금', '토'].map((day) => `<span class="detail-calendar-weekday">${day}</span>`).join('')}
            ${'<span aria-hidden="true"></span>'.repeat(startWeekday)}
            ${Array.from({ length: dayCount }, (_, i) => {
              const day = i + 1;
              const date = `${month}-${String(day).padStart(2, '0')}`;
              return allDates.includes(date)
                ? `<button type="button" data-schedule-date="${date}" aria-label="${dateText(date)} 일정" aria-pressed="false">${day}</button>`
                : `<span>${day}</span>`;
            }).join('')}
          </div>
          <div data-schedule-results aria-live="polite">
            ${allDates.filter((date) => date.startsWith(month)).map((date) => {
              const dateEntries = dated.map((entry) => ({
                ...entry,
                periods: entry.periods.filter(({ start, end }) => start === date || end === date)
              })).filter(({ periods }) => periods.length);
              return `<div data-date-result="${date}" hidden>${timeline(dateEntries)}</div>`;
            }).join('')}
          </div>
        </div>`;
      }).join('')}
    </div>
  </section>`;
}

function dateText(date) {
  const [, month, day] = date.split('-').map(Number);
  return `${month}월 ${day}일`;
}

export function mountNoticeSchedule(panel, signal) {
  if (!panel) return;
  const controls = [...panel.querySelectorAll('[data-schedule-view]')];
  const panes = [...panel.querySelectorAll('[data-schedule-pane]')];
  function selectDate(button) {
    const month = button.closest('[data-month]');
    for (const sibling of month.querySelectorAll('[data-schedule-date]')) {
      sibling.setAttribute('aria-pressed', String(sibling === button));
    }
    for (const result of month.querySelectorAll('[data-date-result]')) {
      result.hidden = result.dataset.dateResult !== button.dataset.scheduleDate;
    }
  }
  for (const button of panel.querySelectorAll('[data-schedule-date]')) button.onclick = () => selectDate(button);
  for (const month of panel.querySelectorAll('[data-month]')) selectDate(month.querySelector('[data-schedule-date]'));
  for (const control of controls) {
    control.onclick = () => {
      for (const button of controls) button.setAttribute('aria-pressed', String(button === control));
      for (const pane of panes) {
        pane.hidden = pane.dataset.schedulePane !== control.dataset.scheduleView;
        if (!pane.hidden) animateNoticeSwitch(pane);
      }
    };
  }
  const monthSelect = panel.querySelector('[data-schedule-month]');
  mountSingleDropdown(monthSelect, '일정 월', 'schedule-month', signal);
  if (monthSelect) monthSelect.onchange = () => {
    for (const month of panel.querySelectorAll('[data-month]')) month.hidden = month.dataset.month !== monthSelect.value;
  };
}

function animateNoticeSwitch(element) {
  if (!element.animate || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  element.animate([{ opacity: .75 }, { opacity: 1 }], { duration: 145, easing: 'ease-out' });
}

function mountProfileDate(field, fieldLabel) {
  const parts = document.createElement('div');
  parts.className = 'profile-date-parts';
  const inputs = [['년', 'YYYY'], ['월', 'MM'], ['일', 'DD']].map(([unit, placeholder]) => {
    const label = document.createElement('label');
    const input = document.createElement('input');
    const suffix = document.createElement('span');
    input.inputMode = 'numeric';
    input.maxLength = placeholder.length;
    input.placeholder = placeholder;
    input.setAttribute('aria-label', fieldLabel + ' ' + unit);
    suffix.textContent = unit;
    label.append(input, suffix);
    parts.append(label);
    return input;
  });

  function readDate() {
    const [year, month, day] = inputs.map((input) => input.value);
    const iso = year && month && day ? year + '-' + month.padStart(2, '0') + '-' + day.padStart(2, '0') : '';
    const parsed = new Date(iso);
    const valid = year.length === 4 && Number(year) >= 1900 && !Number.isNaN(parsed.getTime())
      && parsed.toISOString().slice(0, 10) === iso;
    field.value = valid ? iso : '';
    inputs[0].setCustomValidity(inputs.some((input) => input.value) && !valid ? '연·월·일을 올바르게 입력해 주세요.' : '');
  }
  for (const input of inputs) input.oninput = () => {
    input.value = input.value.replace(/[^0-9]/g, '');
    readDate();
  };
  return {
    element: parts,
    sync() {
      const values = field.value.split('-');
      inputs.forEach((input, index) => { input.value = values[index] ?? ''; });
      readDate();
    }
  };
}

function mountProfileChoices(field, headingId, onChange) {
  const choices = document.createElement('div');
  choices.className = 'profile-choices';
  choices.setAttribute('role', 'radiogroup');
  choices.setAttribute('aria-labelledby', headingId);
  const radios = [...field.options].map((option) => {
    const label = document.createElement('label');
    const radio = document.createElement('input');
    const text = document.createElement('span');
    radio.type = 'radio';
    radio.name = 'choice-' + field.name;
    radio.value = option.value;
    radio.onchange = () => { field.value = radio.value; onChange(); };
    text.textContent = option.textContent;
    label.append(radio, text);
    choices.append(label);
    return radio;
  });
  return {
    element: choices,
    sync() {
      for (const radio of radios) radio.checked = radio.value === field.value;
    }
  };
}

export function asksSubscriptionDetails(accountType) {
  return accountType !== 'NONE';
}

export function mountProfileSteps(form, returnTo) {
  const main = form.closest('main');
  main.classList.add('variant-profile');
  const questions = [
    ['birthDate', '생년월일이 언제인가요?', '만 나이(성년 여부)는 입주자모집공고일을 기준으로 계산돼요.'],
    ['sidoCode', '지금 어느 지역에 살고 계신가요?', '공고 지역과 같은 시·도에 살면 해당지역 우선공급 대상이 될 수 있어요.'],
    ['sidoSince', '지금 사는 시·도에 언제부터 계속 살았나요?', '같은 시·도 안에서 이사했다면 처음 전입한 날짜를 입력해 주세요. 잘 모르면 비워 두고 넘어가도 돼요.'],
    [
      'overseasStayExceeded',
      '해외에서 장기간 머무른 적이 있나요?',
      '해외 체류 이력은 청약의 지역 우선공급 자격에 영향을 줄 수 있어요.',
      {
        lead: '다음 중 하나라도 해당하는지 확인해 주세요.',
        items: [
          '해외에서 연속으로 90일을 초과하여 머무른 경우',
          '1년 동안 해외에 머무른 기간이 총 183일을 초과한 경우'
        ]
      }
    ],
    ['accountType', '어떤 청약통장을 가지고 계신가요?', '가입한 통장 종류는 은행 앱이나 청약홈에서 바로 확인할 수 있어요.'],
    ['qualifyingJoinedOn', '청약통장에 언제 가입하셨나요?', '통장 가입일(또는 공고 기준 가입기간 산정 시작일)을 입력해 주세요. 가입 기간에 따라 1순위 자격이 달라져요.'],
    ['recognizedAmountWon', '청약통장에 인정된 납입 금액은 얼마인가요?', '은행 앱이나 청약홈에서 확인한 인정 금액을 만원 단위로 입력해 주세요. (예: 300만원 → 300)']
  ];
  const actions = form.querySelector('.form-actions');
  const save = actions.querySelector('[type="submit"]');
  const restore = actions.querySelector('#restore');
  const remove = actions.querySelector('#delete-draft');
  restore.classList.add('profile-inline-button');
  remove?.classList.add('profile-inline-button');

  const header = main.querySelector('.page-heading');
  const intro = header.querySelector('p');
  const title = header.querySelector('h1');
  const links = document.createElement('div');
  links.className = 'profile-header-actions';
  const demo = document.createElement('button');
  demo.type = 'button';
  demo.className = 'profile-inline-button';
  demo.textContent = '테스트 답변 채우기';
  demo.hidden = document.documentElement.dataset.inspection !== 'on';
  const close = document.createElement('a');
  close.href = returnTo;
  close.textContent = '닫기';
  links.append(demo, restore, ...(remove ? [remove] : []), close);
  header.append(links);
  intro.textContent = '답변은 마지막에 임시 저장되며, 이 브라우저에서 7일 동안 복원할 수 있어요.';

  const progress = document.createElement('div');
  progress.className = 'profile-progress';
  progress.innerHTML = '<p><span data-question-count></span><span data-step-count></span></p><progress aria-label="청약 정보 입력 진행률"></progress>';
  form.prepend(progress);
  const questionCount = progress.querySelector('[data-question-count]');
  const stepCount = progress.querySelector('[data-step-count]');
  const progressBar = progress.querySelector('progress');

  const panes = new Map();
  const syncInputs = [];
  for (const [name, question, hint, guide] of questions) {
    const field = form.elements[name];
    const originalLabel = field.closest('label');
    const pane = document.createElement('section');
    pane.className = 'profile-question';
    const heading = document.createElement('h2');
    heading.id = 'profile-question-' + name;
    heading.tabIndex = -1;
    heading.textContent = question;
    pane.setAttribute('aria-labelledby', heading.id);
    pane.append(heading);
    if (guide) {
      const box = document.createElement('div');
      box.className = 'profile-question-guide';
      const lead = document.createElement('p');
      lead.textContent = guide.lead;
      const list = document.createElement('ul');
      for (const item of guide.items) {
        const li = document.createElement('li');
        li.textContent = item;
        list.append(li);
      }
      box.append(lead, list);
      pane.append(box);
    }
    const control = field.type === 'date' ? mountProfileDate(field, originalLabel.textContent.trim())
      : field instanceof HTMLSelectElement ? mountProfileChoices(field, heading.id, showStep)
      : null;
    if (control) {
      originalLabel.hidden = true;
      pane.append(control.element);
      syncInputs.push(control.sync);
    }
    pane.append(originalLabel);
    const tip = document.createElement('p');
    tip.className = 'profile-question-tip';
    tip.textContent = hint;
    pane.append(tip);
    actions.before(pane);
    panes.set(name, pane);
  }

  const previous = document.createElement('button');
  previous.type = 'button';
  previous.className = 'profile-back';
  previous.innerHTML = '<span aria-hidden="true">←</span> 뒤로';
  header.before(previous);
  const next = document.createElement('button');
  next.type = 'button';
  next.className = 'button';
  next.textContent = '저장 후 계속';
  actions.prepend(next);

  let step = 0;
  function available() {
    const details = asksSubscriptionDetails(form.elements.accountType.value);
    return questions.filter(([name]) => {
      if (name === 'sidoSince') return ['11', '41'].includes(form.elements.sidoCode.value);
      return details || !['qualifyingJoinedOn', 'recognizedAmountWon'].includes(name);
    });
  }
  function showStep(focus = false) {
    const visible = available();
    step = Math.min(step, visible.length - 1);
    const accountStep = step >= visible.findIndex(([name]) => name === 'accountType');
    const pane = panes.get(visible[step][0]);
    for (const item of panes.values()) item.hidden = item !== pane;
    title.textContent = accountStep ? '청약통장 정보' : '나의 기본 정보';
    questionCount.textContent = '질문 ' + (step + 1) + ' / ' + visible.length;
    stepCount.textContent = '단계 ' + (accountStep ? 2 : 1) + ' / 2';
    progressBar.max = visible.length;
    progressBar.value = step + 1;
    next.hidden = step === visible.length - 1;
    save.hidden = !next.hidden;
    if (focus) {
      pane.querySelector('h2').focus({ preventScroll: true });
      animatePage(pane);
    }
  }
  function advance() {
    if (next.hidden) return false;
    const pane = panes.get(available()[step][0]);
    const controls = [...pane.querySelectorAll('input:not([type="date"])')];
    if (controls.every((field) => field.reportValidity())) {
      step += 1;
      showStep(true);
    }
    return true;
  }
  function sync() {
    for (const update of syncInputs) update();
    showStep();
  }
  demo.onclick = () => {
    form.elements.birthDate.value = '2000-04-01';
    form.elements.sidoCode.value = '11';
    form.elements.sidoSince.value = '2020-01-01';
    form.elements.overseasStayExceeded.value = 'NO';
    form.elements.accountType.value = 'HOUSING_SUBSCRIPTION_SAVINGS';
    form.elements.qualifyingJoinedOn.value = '2019-03-15';
    form.elements.recognizedAmountWon.value = '300';
    sync();
  };
  next.onclick = advance;
  previous.onclick = () => {
    if (step === 0) {
      location.hash = returnTo;
      return;
    }
    step -= 1;
    showStep(true);
  };
  sync();
  return { advance, sync };
}
