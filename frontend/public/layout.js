export const sections = [['all', '전체'], ['candidate', '후보'], ['excluded', '제외'], ['closed', '마감']];

export const lookup = `<form id="lookup" class="lookup"><label>공고 번호
  <input name="id" inputmode="numeric" pattern="[0-9]+" required placeholder="예: 1024"></label><button>상세 조회</button></form>`;

export function introduction(home) {
  if (!home) return `<div class="page-heading variant-explore-heading"><div><h1>청약 공고 탐색</h1><p>지역과 모집 유형을 골라 공고를 살펴보세요.</p></div><a class="button" href="#profile">내 조건 입력</a></div>`;
  return `<div class="hero">
    <div><h1>내 집을 향한 첫 청약</h1><p>공고와 접수 일정을 살펴보고, 청약에 필요한 정보를 준비하세요.</p>
    <a class="button" href="#profile">내 청약 정보 입력 <span aria-hidden="true">↗</span></a></div>
    <div class="hero-skyline" aria-hidden="true"><i></i><i></i><i></i></div>
  </div>`;
}

export function resultsControls() {
  return `<div class="variant-controls">
    <div class="variant-tabs" role="group" aria-label="공고 분류">${sections.map(([key, label]) => `<button type="button" data-group="${key}">${label}</button>`).join('')}</div>
    <button type="button" id="reset">조건 초기화</button>
  </div>
  <div class="view-switch" role="group" aria-label="검색 결과 보기"><button id="list" type="button">목록</button><button id="map" type="button">지도</button></div>`;
}

export function mapFigure(items, label = '가상 핀 · 실제 위치와 무관') {
  return `<figure class="map-example">
    <figcaption>${label}</figcaption>
    <div class="map-grid">
      ${items.map((item) => `<a href="#example/${item.id}" aria-label="${item.name}" title="${item.name}" class="map-pin pin-${item.id}">${item.id}</a>`).join('')}
    </div>
    <p class="map-credit">지도 배경(2014) <a href="https://commons.wikimedia.org/wiki/File:Map_Seoul.jpg" target="_blank" rel="noopener noreferrer">XIIIfromTOKYO · OpenStreetMap 기여자</a> · <a href="https://creativecommons.org/licenses/by-sa/2.0/" target="_blank" rel="noopener noreferrer">CC BY-SA 2.0</a> (크기·형식 변경)</p>
  </figure>`;
}

export function animatePage(element) {
  if (!element.animate) return;
  for (const animation of element.getAnimations()) animation.cancel();
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  element.animate(
    [{ opacity: .78, transform: 'translateY(6px)' }, { opacity: 1, transform: 'translateY(0)' }],
    { duration: 200, easing: 'cubic-bezier(.2,.7,.3,1)' }
  );
}

export function detailPanels({ facilities, qualification, schedule, finance, guide }) {
  return `<div class="detail-grid variant-detail">
    <div class="variant-stack">${facilities}</div>
    <div class="variant-stack">${qualification}${schedule}</div>
    <div class="variant-wide variant-stack">${finance}${guide}</div>
  </div>`;
}

export function mountProfileSteps(form) {
  form.closest('main').classList.add('variant-profile');
  const headings = ['생년월일과 거주지', '청약통장 정보'];
  const labels = [...form.querySelectorAll('label')];
  const actions = form.querySelector('.form-actions');
  const save = actions.querySelector('[type="submit"]');
  const stepHeading = document.createElement('h2');
  stepHeading.tabIndex = -1;
  const progress = document.createElement('progress');
  progress.max = headings.length;
  progress.setAttribute('aria-label', '청약 정보 입력 진행률');
  form.prepend(stepHeading, progress);
  const panes = [labels.slice(0, 2), labels.slice(2)].map((fields) => {
    const pane = document.createElement('div');
    pane.className = 'variant-fields';
    pane.append(...fields);
    actions.before(pane);
    return pane;
  });
  const previous = document.createElement('button');
  previous.type = 'button';
  previous.textContent = '이전';
  const next = document.createElement('button');
  next.type = 'button';
  next.className = 'button';
  next.textContent = '다음';
  actions.prepend(previous, next);

  let step = 0;
  function showStep(focus = false) {
    panes.forEach((pane, index) => { pane.hidden = index !== step; });
    stepHeading.textContent = headings[step];
    progress.value = step + 1;
    previous.hidden = step === 0;
    next.hidden = step === headings.length - 1;
    save.hidden = !next.hidden;
    if (focus) {
      stepHeading.focus({ preventScroll: true });
      animatePage(panes[step]);
    }
  }
  function advance() {
    if (next.hidden) return false;
    const controls = [...panes[step].querySelectorAll('input, select')];
    if (controls.every((field) => field.reportValidity())) {
      step += 1;
      showStep(true);
    }
    return true;
  }
  next.onclick = advance;
  previous.onclick = () => { step -= 1; showStep(true); };
  showStep();
  return { advance };
}
