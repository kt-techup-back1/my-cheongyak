import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

const playwrightModule = process.env.PLAYWRIGHT_MODULE;
if (!playwrightModule) throw new Error('이미 설치한 Playwright index.mjs 경로를 PLAYWRIGHT_MODULE로 지정하세요.');
const { chromium } = await import(pathToFileURL(resolve(playwrightModule)).href);
const origin = process.env.FRONTEND_TEST_ORIGIN ?? 'http://localhost:24173';
const artifacts = resolve(process.env.FRONTEND_ARTIFACT_DIR ?? '.local/scratch');
await mkdir(artifacts, { recursive: true });
const browser = await chromium.launch({channel:'chrome',headless:true});
try {
  const page = await browser.newPage({viewport:{width:1440,height:1000},reducedMotion:'reduce'});
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.goto(new URL('../../산출물/00_UI_프로토타입/마이청약_프로토타입.html', import.meta.url).href);
  await page.screenshot({path:resolve(artifacts, 'prototype-desktop.png')});
  const baseline = await page.evaluate(() => {
    const entry = performance.getEntriesByType('navigation')[0];
    return {domContentLoaded:Math.round(entry.domContentLoadedEventEnd),elements:document.querySelectorAll('*').length};
  });
  await page.goto(`${origin}/first-integration`);
  await page.getByRole('heading',{name:'청약 공고 탐색'}).waitFor();
  await page.screenshot({path:resolve(artifacts, 'frontend-desktop.png')});
  const after = await page.evaluate(() => {
    const entry = performance.getEntriesByType('navigation')[0];
    return {domContentLoaded:Math.round(entry.domContentLoadedEventEnd),elements:document.querySelectorAll('*').length};
  });
  await page.keyboard.press('Tab');
  assert.equal(await page.evaluate(() => document.activeElement.textContent), '본문 바로가기');
  await page.getByRole('searchbox').fill('창동');
  await page.getByText('예시 공고 1건').waitFor();
  await page.getByRole('button',{name:'API 검증',exact:true}).click();
  await page.getByRole('complementary',{name:'API 검증 패널'}).waitFor();
  await page.getByRole('button',{name:'서비스 모드',exact:true}).click();
  assert.equal(await page.getByRole('searchbox').inputValue(),'창동');
  await page.getByRole('button',{name:'지도',exact:true}).click();
  await page.getByRole('link',{name:'창동 리버뷰 아파트',exact:true}).click();
  await page.getByRole('heading',{name:'창동 리버뷰 아파트'}).waitFor();
  await page.goto(`${origin}/first-integration#notice/1024`);
  await page.getByRole('heading',{name:'해링턴 플레이스 문래',level:1}).waitFor();
  await page.getByRole('link',{name:'공식 공고문'}).waitFor();
  await page.goto(`${origin}/first-integration#notice/999999`);
  await page.getByText('해당 번호의 공고를 찾을 수 없습니다.').waitFor();
  await page.getByRole('link',{name:'내 청약 정보',exact:true}).click();
  await page.getByLabel('생년월일').fill('1999-04-20');
  await page.getByLabel('현재 거주 지역').selectOption('41');
  await page.getByLabel('청약통장 종류').selectOption('HOUSING_SUBSCRIPTION_SAVINGS');
  await page.getByLabel('인정 금액').fill('300');
  await page.getByRole('button',{name:'API 검증',exact:true}).click();
  await page.getByRole('button',{name:'서비스 모드',exact:true}).click();
  assert.equal(await page.getByLabel('생년월일').inputValue(),'1999-04-20');
  const saved = page.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'POST');
  await page.getByRole('button',{name:'임시 저장',exact:true}).click();
  const savedResponse = await saved;
  assert.equal(savedResponse.status(),201);
  // 인정 금액은 만원 단위로 입력받아 원 단위로 전송합니다.
  assert.equal(JSON.parse(savedResponse.request().postData()).subscriptionAccount.recognizedAmountWon,3000000);
  // 저장에 성공하면 공고 탐색으로 이동합니다.
  await page.waitForFunction(() => location.hash === '#explore');
  await page.getByRole('link',{name:'내 청약 정보',exact:true}).click();
  await page.getByRole('button',{name:'저장 답변 복원'}).click();
  await page.getByText(/복원했습니다/).waitFor();
  assert.equal(await page.getByLabel('생년월일').inputValue(),'1999-04-20');
  assert.equal(await page.getByLabel('인정 금액').inputValue(),'300');
  await page.getByRole('button',{name:'API 검증',exact:true}).click();
  assert.doesNotMatch(await page.locator('#inspection-panel').innerText(),/1999-04-20/);
  await page.getByRole('button',{name:'서비스 모드',exact:true}).click();
  await page.getByRole('link',{name:'청약 일정',exact:true}).click();
  await page.getByRole('heading',{name:'청약 일정'}).waitFor();
  await page.getByRole('button',{name:/^7일,/}).click();
  await page.getByRole('heading',{name:'7일 일정'}).waitFor();
  await page.getByRole('link',{name:'창동 리버뷰 아파트'}).waitFor();
  await page.goto(`${origin}/first-integration`);
  await page.getByRole('heading',{name:'청약 공고 탐색'}).waitFor();
  for (const width of [390,768,1440]) {
    await page.setViewportSize({width,height:844});
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),true,`overflow at ${width}`);
  }
  await page.setViewportSize({width:390,height:844});
  await page.emulateMedia({colorScheme:'dark'});
  assert.equal(await page.locator('#theme').count(), 0);
  assert.equal(await page.evaluate(() => getComputedStyle(document.documentElement).colorScheme),'light');
  await page.screenshot({path:resolve(artifacts, 'frontend-mobile-light.png')});
  assert.deepEqual(errors,[]);
  const variant = await browser.newPage({viewport:{width:1440,height:1000},colorScheme:'light'});
  // 예시 지도는 목록 API의 명시적 미구현 응답에서만 열립니다.
  await variant.route(/\/api\/v1\/announcements\?/, route =>
    route.fulfill({ status: 501, json: { code: 'NOT_IMPLEMENTED' } }));
  variant.on('pageerror', error => errors.push(error.message));
  await variant.clock.setFixedTime(new Date('2026-12-11T06:00:00Z'));
  await variant.goto(`${origin}/`);
  await variant.getByRole('heading',{name:'내 집을 향한 첫 청약'}).waitFor();
  const week = variant.getByRole('region',{name:'이번 주 청약 일정'});
  await week.getByText('예시 일정',{exact:true}).waitFor();
  assert.equal(await week.locator('li').count(),3);
  await variant.getByRole('region',{name:'내 청약 준비'}).getByRole('link',{name:'청약 정보 입력하기'}).waitFor();
  assert.equal(await variant.locator('#variant-map').count(),0);
  await variant.screenshot({path:resolve(artifacts, 'prototype-layout-home.png')});
  await variant.getByRole('searchbox',{name:'지역 검색'}).fill('서울 도봉구');
  await variant.getByRole('button',{name:'공고 검색',exact:true}).click();
  await variant.getByRole('heading',{name:'청약 공고 탐색'}).waitFor();
  assert.equal(await variant.getByRole('searchbox').inputValue(),'서울 도봉구');
  await variant.getByText('예시 공고 · 공고 목록 API는 준비 중입니다.').waitFor();
  const areaUnits = variant.getByRole('group',{name:'면적 단위'});
  const sizeFilter = variant.locator('#size');
  await sizeFilter.fill('17.8475');
  await variant.getByText('예시 공고 1건').waitFor();
  await areaUnits.getByRole('button',{name:'㎡',exact:true}).click();
  assert.equal(await sizeFilter.inputValue(),'59');
  await variant.locator('#results').getByText('59㎡',{exact:true}).waitFor();
  await areaUnits.getByRole('button',{name:'평',exact:true}).click();
  assert.equal(await sizeFilter.inputValue(),'17.8475');
  await variant.locator('#results').getByText('17.85평',{exact:true}).waitFor();
  await variant.getByRole('button',{name:'정렬 예시 순서'}).click();
  await variant.getByRole('region',{name:'정렬 선택'}).getByRole('button',{name:'이름순'}).click();
  await variant.getByRole('button',{name:'정렬 이름순'}).waitFor();
  await variant.getByText('예시 공고 1건').waitFor();
  const map = variant.locator('#variant-map');
  const list = variant.getByRole('region',{name:'공고 목록'});
  const mapBounds = await map.boundingBox();
  const listBounds = await list.boundingBox();
  assert.ok(mapBounds.x < listBounds.x);
  assert.ok(Math.abs(mapBounds.y + mapBounds.height - listBounds.y - listBounds.height) < 1);
  const mapBackground = await variant.request.get(`${origin}/layout-map.webp`);
  assert.equal(mapBackground.headers()['content-type'],'image/webp');
  assert.equal((await mapBackground.body()).toString('ascii',0,4),'RIFF');
  await variant.screenshot({path:resolve(artifacts, 'prototype-layout-desktop.png')});
  await variant.getByRole('searchbox').fill('창동');
  await variant.getByText('예시 공고 1건').waitFor();
  const mainContent = variant.locator('main');
  const beforeInspection = await mainContent.boundingBox();
  const inspector = variant.getByRole('complementary',{name:'API 검증 패널'});
  await variant.getByRole('button',{name:'API 검증',exact:true}).click();
  for (const width of [1440,1080,864,390,320]) {
    await variant.setViewportSize({width,height:900});
    const content = await mainContent.boundingBox();
    const panel = await inspector.boundingBox();
    // 넓은 화면은 오른쪽 고정 패널만큼 본문을 비우고, 좁은 화면은 하단 고정 패널로 띄웁니다.
    if (width >= 864) {
      assert.ok(content.width < beforeInspection.width && content.x + content.width <= panel.x, `split layout at ${width}`);
      assert.ok(panel.y <= 60 && panel.x + panel.width <= width, `docked panel at ${width}`);
    } else {
      assert.ok(panel.x >= 0 && panel.x + panel.width <= width, `bottom panel width at ${width}`);
      assert.ok(Math.abs(panel.y + panel.height - 888) <= 1, `bottom panel position at ${width}`);
    }
    assert.ok(await variant.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `overflow at ${width}`);
  }
  await inspector.getByRole('button',{name:'검증 닫기'}).click();
  assert.equal(await inspector.isVisible(),false);
  assert.equal(await variant.evaluate(() => document.activeElement.textContent),'API 검증');
  await variant.setViewportSize({width:1440,height:1000});
  await variant.getByRole('button',{name:'API 검증',exact:true}).click();
  await variant.getByRole('button',{name:'서비스 모드',exact:true}).click();
  assert.equal(await variant.getByRole('searchbox').inputValue(),'창동');
  assert.equal((await mainContent.boundingBox()).width,beforeInspection.width);
  await variant.getByRole('button',{name:'후보',exact:true}).click();
  await variant.getByRole('heading',{name:'후보·제외 분류 준비 중'}).waitFor();
  await variant.getByRole('button',{name:'전체',exact:true}).click();
  await variant.getByText('예시 공고 1건').waitFor();
  await list.locator('[data-notice="1"]').click();
  await variant.getByRole('heading',{name:'창동 리버뷰 아파트',level:1}).waitFor();
  const neighborhood = variant.getByRole('region',{name:'주변 생활환경'});
  assert.ok((await neighborhood.locator('.neighborhood-map').boundingBox()).x
    < (await neighborhood.getByRole('list',{name:'표시할 주변 시설'}).boundingBox()).x);
  const transport = neighborhood.locator('button[data-facility="1"]');
  await transport.click();
  assert.equal(await transport.getAttribute('aria-pressed'),'false');
  assert.equal(await neighborhood.locator('[data-facility-pin="1"]').isVisible(),false);
  const locate = neighborhood.getByRole('button',{name:'지하철역 위치 강조'});
  await locate.press('Enter');
  assert.equal(await locate.getAttribute('aria-pressed'),'true');
  assert.equal(await transport.getAttribute('aria-pressed'),'true');
  assert.equal(await neighborhood.locator('[data-facility-pin="1"].facility-highlight').isVisible(),true);
  await neighborhood.getByRole('button',{name:'버스정류장 위치 강조'}).click();
  assert.equal(await locate.getAttribute('aria-pressed'),'false');
  assert.equal(await neighborhood.locator('[data-facility-pin="2"].facility-highlight').isVisible(),true);
  const qualification = neighborhood.getByRole('heading',{name:'내 청약 자격 분석'});
  const filters = neighborhood.getByRole('list',{name:'표시할 주변 시설'});
  assert.ok((await qualification.boundingBox()).y > (await filters.boundingBox()).y + (await filters.boundingBox()).height);
  const neighborhoodMap = await neighborhood.locator('.neighborhood-map').boundingBox();
  const qualificationCard = await neighborhood.locator('.neighborhood-qualification').boundingBox();
  assert.ok(Math.abs(neighborhoodMap.y + neighborhoodMap.height - qualificationCard.y - qualificationCard.height) < 1);
  await neighborhood.getByRole('button',{name:'전체 해제'}).click();
  assert.equal(await neighborhood.locator('.facility-highlight').count(),0);
  assert.equal(await neighborhood.locator('[data-facility-pin]:visible').count(),0);
  await neighborhood.getByRole('button',{name:'전체 표시'}).click();
  assert.equal(await neighborhood.locator('[data-facility-pin]:visible').count(),10);
  await variant.getByRole('button',{name:'캘린더',exact:true}).click();
  await variant.getByRole('button',{name:'12월 9일 일정',exact:true}).click();
  await variant.locator('[data-date-result="2026-12-09"]').getByText('접수 마감').waitFor();
  await variant.getByRole('link',{name:'← 공고 탐색'}).click();
  await variant.getByLabel('공고 번호').fill('1024');
  const lookup = variant.waitForResponse(response => response.url().endsWith('/api/v1/announcements/1024'));
  await variant.getByRole('button',{name:'상세 조회'}).click();
  assert.equal((await lookup).status(),200);
  await variant.getByRole('heading',{name:'해링턴 플레이스 문래',level:1}).waitFor();
  await variant.getByText('주택형별 최고가 17.75억~18.27억',{exact:true}).waitFor();
  await variant.locator('#notice-complexes').getByText('25.69평',{exact:true}).first().waitFor();
  await variant.getByRole('group',{name:'면적 단위'}).getByRole('button',{name:'㎡',exact:true}).click();
  await variant.locator('#notice-complexes').getByText('84.9409㎡',{exact:true}).waitFor();
  await variant.getByRole('group',{name:'면적 단위'}).getByRole('button',{name:'평',exact:true}).click();
  const timeline = variant.locator('#notice-schedule [data-schedule-pane="timeline"]');
  const priority1 = timeline.locator('li').filter({hasText:'1순위 접수'});
  const priority2 = timeline.locator('li').filter({hasText:'2순위 접수'});
  assert.equal(await priority1.count(),1);
  assert.match(await priority1.innerText(),/11월 24일[\s\S]*해당지역[\s\S]*11월 25일[\s\S]*기타지역/);
  const firstDate = await priority1.locator('time').first().boundingBox();
  const firstDescription = await priority1.getByText('1순위 접수',{exact:true}).boundingBox();
  assert.ok(firstDate.x + firstDate.width < firstDescription.x);
  assert.equal(await priority2.count(),1);
  assert.match(await priority2.first().innerText(),/11월 26일[\s\S]*해당지역·기타지역/);
  await variant.locator('#notice-schedule').getByRole('button',{name:'캘린더',exact:true}).click();
  await variant.getByRole('button',{name:'일정 월 2026-11'}).click();
  await variant.getByRole('region',{name:'일정 월 선택'}).getByRole('button',{name:'2026-12'}).click();
  await variant.getByRole('button',{name:'일정 월 2026-12'}).click();
  await variant.getByRole('region',{name:'일정 월 선택'}).getByRole('button',{name:'2026-11'}).click();
  await variant.getByRole('button',{name:'11월 24일 일정',exact:true}).click();
  const localDate = variant.locator('[data-date-result="2026-11-24"]');
  await localDate.getByText('일반공급 · 해당지역',{exact:true}).waitFor();
  assert.doesNotMatch(await localDate.innerText(),/기타지역/);
  await variant.getByRole('button',{name:'11월 25일 일정',exact:true}).click();
  await variant.locator('[data-date-result="2026-11-25"]').getByText('일반공급 · 기타지역',{exact:true}).waitFor();
  await variant.getByRole('link',{name:/네이버지도에서 주소 검색/}).waitFor();
  assert.equal(await variant.locator('.facility-list').count(),0);
  await variant.getByRole('button',{name:'API 검증',exact:true}).click();
  await variant.locator('#inspection-panel').getByText(/HTTP 200/).waitFor();
  await variant.getByRole('button',{name:'→ 공고 주소',exact:true}).click();
  assert.ok(await variant.locator('#notice-address.inspection-highlight').isVisible());
  const repeatLookup = variant.waitForResponse(response => response.url().endsWith('/api/v1/announcements/1024'));
  await variant.getByRole('button',{name:'조회 실행',exact:true}).click();
  assert.equal((await repeatLookup).status(),200);
  await variant.getByRole('button',{name:'지도',exact:true}).filter({visible:true}).click();
  await variant.locator('#inspection-panel').getByText('백엔드 API 미연동').waitFor();
  assert.doesNotMatch(await variant.locator('#inspection-panel').innerText(), /HTTP \d+/);
  await variant.getByRole('button',{name:'서비스 모드',exact:true}).click();
  await variant.screenshot({path:resolve(artifacts, 'prototype-layout-detail.png'),animations:'disabled'});

  const navigationMotion = async (hash) => variant.evaluate((destination) => new Promise((resolve) => {
    addEventListener('hashchange', () => {
      resolve(document.querySelector('main').getAnimations().map(animation => animation.effect.getTiming().duration));
    }, { once:true });
    location.hash = destination;
  }), hash);
  assert.deepEqual(await navigationMotion('calendar'),[200]);
  await variant.emulateMedia({reducedMotion:'reduce'});
  assert.deepEqual(await navigationMotion('explore'),[]);
  assert.equal(await variant.getByRole('searchbox').inputValue(),'창동');
  await variant.getByRole('button',{name:'조건 초기화'}).click();
  const housing = variant.getByRole('region',{name:'주택 유형 필터'});
  await variant.getByRole('button',{name:'주택 유형 전체'}).click();
  await housing.locator('input[value="3"]').check();
  await housing.getByRole('button',{name:'적용'}).click();
  await variant.locator('#results').getByText('고덕 그린포레 행복주택').waitFor();
  await variant.getByText('예시 공고 1건').waitFor();
  await variant.getByRole('button',{name:'조건 초기화'}).click();
  for (const width of [320,390,768,1440]) {
    await variant.setViewportSize({width,height:844});
    assert.equal(await variant.evaluate(() => document.documentElement.scrollWidth <= innerWidth),true,`variant overflow at ${width}`);
  }
  await variant.setViewportSize({width:390,height:844});
  const regionTrigger = variant.getByRole('button',{name:'지역 전체'});
  const regionFilter = variant.getByRole('region',{name:'지역 필터'});
  await regionTrigger.press('Enter');
  await regionFilter.getByRole('checkbox',{name:'서울 도봉구',exact:true}).check();
  await regionFilter.getByRole('checkbox',{name:'경기 남양주시',exact:true}).check();
  assert.equal(await variant.locator('#count').textContent(),'예시 공고 8건');
  const menuBounds = await regionFilter.boundingBox();
  const triggerBounds = await regionTrigger.boundingBox();
  assert.ok(menuBounds.x >= 0 && menuBounds.x + menuBounds.width <= 390
    && menuBounds.y >= 0 && menuBounds.y + menuBounds.height <= 844);
  assert.ok(menuBounds.y >= triggerBounds.y + triggerBounds.height);
  await regionFilter.getByRole('button',{name:'적용'}).click();
  assert.equal(await variant.locator('#count').textContent(),'예시 공고 3건');
  const appliedRegion = variant.getByRole('button',{name:'지역 서울 도봉구 외 1개'});
  await appliedRegion.press('Enter');
  await regionFilter.getByRole('button',{name:'초기화'}).click();
  await regionFilter.getByRole('checkbox',{name:'전체',exact:true}).press('Escape');
  assert.equal(await regionFilter.isVisible(),false);
  assert.equal(await variant.locator('#count').textContent(),'예시 공고 3건');
  await appliedRegion.press('Enter');
  await regionFilter.getByRole('button',{name:'초기화'}).click();
  await regionFilter.getByRole('button',{name:'적용'}).click();
  assert.equal(await variant.locator('#count').textContent(),'예시 공고 8건');
  await variant.getByRole('button',{name:'지도',exact:true}).click();
  assert.equal(await map.isVisible(),true);
  assert.equal(await list.isVisible(),false);
  await variant.emulateMedia({colorScheme:'dark'});
  assert.equal(await variant.locator('#theme').count(), 0);
  assert.equal(await variant.evaluate(() => getComputedStyle(document.documentElement).colorScheme),'light');
  await variant.screenshot({path:resolve(artifacts, 'prototype-layout-mobile.png')});
  await variant.goto(`${origin}/prototype-layout#profile`);
  await variant.getByRole('heading',{name:'나의 기본 정보'}).waitFor();
  await variant.getByLabel('생년월일 년',{exact:true}).fill('1999');
  await variant.getByLabel('생년월일 월',{exact:true}).fill('04');
  await variant.getByLabel('생년월일 일',{exact:true}).fill('20');
  await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  await variant.getByRole('radio',{name:'경기도'}).check();
  await variant.getByRole('button',{name:'뒤로',exact:true}).click();
  assert.equal(await variant.getByLabel('생년월일 년',{exact:true}).inputValue(),'1999');
  await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  assert.ok(await variant.getByRole('radio',{name:'경기도'}).isChecked());
  // 거주 시작일과 국외 체류는 비워 두고 통장 질문으로 이동합니다.
  for (let skipped = 0; skipped < 3; skipped += 1) {
    await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  }
  await variant.getByRole('heading',{name:'청약통장 정보'}).waitFor();
  await variant.getByRole('radio',{name:'정확히 모르겠어요.',exact:true}).check();
  await variant.getByText('질문 5 / 7',{exact:true}).waitFor();
  await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  await variant.getByRole('heading',{name:'청약통장에 언제 가입하셨나요?'}).waitFor();
  await variant.getByRole('button',{name:'뒤로',exact:true}).click();
  assert.ok(await variant.getByRole('radio',{name:'정확히 모르겠어요.',exact:true}).isChecked());
  await variant.getByRole('radio',{name:'주택청약종합저축'}).check();
  await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  await variant.getByRole('heading',{name:'청약통장에 언제 가입하셨나요?'}).waitFor();
  await variant.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  await variant.getByLabel('인정 금액').fill('0');
  await variant.getByRole('button',{name:'API 검증',exact:true}).click();
  await variant.getByRole('button',{name:'서비스 모드',exact:true}).click();
  assert.equal(await variant.getByLabel('인정 금액').inputValue(),'0');
  const variantSave = variant.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'POST');
  await variant.getByRole('button',{name:'임시 저장',exact:true}).click();
  assert.equal((await variantSave).status(),201);
  // 저장 직후에는 공고 탐색의 후보 탭으로 이동합니다.
  await variant.waitForFunction(() => location.hash === '#explore');
  await variant.locator('[data-group="candidate"][aria-pressed="true"]').waitFor({state:'attached'});
  await variant.goto(`${origin}/prototype-layout#profile`);
  await variant.getByRole('button',{name:'저장 답변 복원'}).click();
  await variant.getByText(/복원했습니다/).waitFor();
  assert.equal(await variant.getByLabel('생년월일 년',{exact:true}).inputValue(),'1999');
  await variant.getByRole('link',{name:'홈',exact:true}).click();
  await variant.getByRole('link',{name:'저장한 답변 이어보기'}).click();
  await variant.getByText(/복원했습니다/).waitFor();
  assert.equal(await variant.getByLabel('생년월일 일',{exact:true}).inputValue(),'20');

  const listSource = await browser.newPage({viewport:{width:390,height:844}});
  let responseType = 'page';
  await listSource.route(/\/api\/v1\/announcements\?/, async (route) => {
    const page = Number(new URL(route.request().url()).searchParams.get('page'));
    if (responseType === 'error') {
      await route.fulfill({ status: 502, json: { code: 'UPSTREAM_UNAVAILABLE' } });
      return;
    }
    const items = responseType === 'empty' ? [] : [{
      id: page ? '1025' : '1024',
      title: page ? '두 번째 페이지 공고' : '서버 응답 확인용 공고',
      region: 'SEOUL',
      supplyTypes: ['GENERAL'],
      noticeDate: '2026-12-01'
    }];
    await route.fulfill({ json: { items, page, size: 20, totalElements: items.length ? 21 : 0 } });
  });
  await listSource.goto(`${origin}/prototype-layout#explore`);
  const first = listSource.getByRole('link', { name: /서버 응답 확인용 공고/ });
  await first.waitFor();
  assert.equal(await first.getAttribute('href'), '#notice/1024');
  assert.equal(await listSource.locator('#variant-map .map-pin').count(),0);
  await listSource.getByRole('navigation', { name: '공고 결과 페이지' }).getByRole('button', { name: '다음' }).click();
  await listSource.getByRole('link', { name: /두 번째 페이지 공고/ }).waitFor();
  responseType = 'empty';
  await listSource.reload();
  await listSource.getByText('이 페이지에는 검색 조건에 맞는 공고가 없습니다.').waitFor();
  assert.equal(await listSource.locator('#results .notice-row').count(),0);
  responseType = 'error';
  await listSource.reload();
  await listSource.getByRole('button', { name:'목록 다시 조회' }).waitFor();
  assert.equal(await listSource.locator('#results .notice-row').count(),0);
  responseType = 'page';
  await listSource.getByRole('button', { name:'목록 다시 조회' }).click();
  await first.waitFor();
  let releaseRequest;
  const pending = new Promise(resolve => { releaseRequest = resolve; });
  await listSource.route(/\/api\/v1\/announcements\/1024$/, async route => {
    await pending;
    await route.fulfill({ status: 502, json: { code: 'UPSTREAM_UNAVAILABLE' } }).catch(() => {});
  });
  await first.click();
  await listSource.getByRole('status').filter({ hasText: '공고를 불러오고 있습니다.' }).waitFor();
  await listSource.locator('.skeleton-list').waitFor();
  await listSource.getByRole('link', { name: '홈', exact: true }).click();
  await listSource.getByRole('heading', { name: '내 집을 향한 첫 청약' }).waitFor();
  releaseRequest();
  await listSource.unrouteAll({ behavior: 'wait' });
  assert.equal(await listSource.getByRole('button', { name: '다시 조회', exact: true }).count(), 0);
  await listSource.close();
  // 자격 분석: 답변 없음 → 저장 → 분석 → 수정 → 재분석. 1024 표본(munrae.sql)이 있는 DB가 필요합니다.
  const analysisContext = await browser.newContext({viewport:{width:1280,height:900},reducedMotion:'reduce'});
  const analysis = await analysisContext.newPage();
  analysis.on('pageerror', error => errors.push(error.message));
  await analysis.goto(`${origin}/#analysis`);
  await analysis.getByRole('heading',{name:'청약 자격 분석',level:1}).waitFor();
  await analysis.getByLabel('공고 번호').fill('1024');
  await analysis.getByRole('button',{name:'공고 불러오기'}).click();
  const supplySelect = analysis.getByLabel('공급 유형');
  const modelSelect = analysis.getByLabel('주택형');
  await supplySelect.waitFor();
  assert.equal(await supplySelect.inputValue(),'2050');
  assert.equal(await modelSelect.inputValue(),'3101');
  const run = analysis.getByRole('button',{name:'자격 분석하기'});
  await run.click();
  await analysis.getByText('저장한 답변이 없거나 만료됐습니다.').waitFor();
  await analysis.getByRole('link',{name:'청약 정보 입력하기'}).click();

  const nextStep = () => analysis.getByRole('button',{name:'저장 후 계속',exact:true}).click();
  const fillDate = async (label, [year, month, day]) => {
    await analysis.getByLabel(`${label} 년`,{exact:true}).fill(year);
    await analysis.getByLabel(`${label} 월`,{exact:true}).fill(month);
    await analysis.getByLabel(`${label} 일`,{exact:true}).fill(day);
  };
  await fillDate('생년월일', ['1990','01','01']);
  await nextStep();
  await analysis.getByRole('radio',{name:'서울특별시'}).check();
  await nextStep();
  await fillDate('현재 시도 계속 거주 시작일', ['2024','11','13']);
  await nextStep();
  await analysis.getByRole('radio',{name:'아니요'}).check();
  await nextStep();
  await analysis.getByRole('radio',{name:'주택청약종합저축'}).check();
  await nextStep();
  await fillDate('청약통장 가입일 (가입기간 산정 시작일)', ['2020','01','01']);
  await nextStep();
  await analysis.getByLabel('인정 금액').fill('300');
  const created = analysis.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'POST');
  await analysis.getByRole('button',{name:'임시 저장',exact:true}).click();
  assert.equal((await created).status(),201);
  // 자격 분석에서 답변을 입력하러 왔다면 저장 후 보던 분석으로 돌아갑니다.
  const backToAnalysis = () => analysis.waitForFunction(() => location.hash === '#analysis/1024/2050/3101');
  await backToAnalysis();

  // 선택을 유지한 채 돌아오면 최신 답변으로 다시 분석합니다.
  const result = analysis.getByRole('region',{name:'분석 결과'});
  const condition = code => result.locator(`[data-condition="${code}"]`);
  await result.getByText('추가 확인 필요').waitFor();
  assert.equal(await result.locator('[data-condition]').count(),6);
  assert.equal(await result.locator('[data-status="MET"]').count(),6);
  await result.getByText('해당지역',{exact:true}).waitFor();
  assert.equal(await condition('SUBSCRIPTION_ACCOUNT_AMOUNT').getByRole('link',{name:/근거 공고문/}).count(),1);
  await analysis.screenshot({path:resolve(artifacts, 'eligibility-desktop.png'),fullPage:true});

  await analysis.getByRole('link',{name:'답변 수정'}).click();
  await analysis.getByText(/복원했습니다/).waitFor();
  assert.equal(await analysis.getByLabel('생년월일 년',{exact:true}).inputValue(),'1990');
  for (let step = 0; step < 6; step += 1) await nextStep();
  assert.equal(await analysis.getByLabel('인정 금액').inputValue(),'300');
  await analysis.getByLabel('인정 금액').fill('299');
  const replaced = analysis.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'PUT');
  await analysis.getByRole('button',{name:'임시 저장',exact:true}).click();
  assert.equal((await replaced).status(),200);
  await backToAnalysis();
  await condition('SUBSCRIPTION_ACCOUNT_AMOUNT').getByText('미충족',{exact:true}).waitFor();
  await analysis.screenshot({path:resolve(artifacts, 'eligibility-desktop-not-met.png'),fullPage:true});

  // 선택을 바꾸면 이전 결과를 지웁니다.
  await modelSelect.selectOption('');
  assert.equal(await result.locator('[data-condition]').count(),0);
  await run.click();
  await result.getByText('주택형을 선택하지 않아 청약통장 조건을 확인하지 않았습니다.').waitFor();
  assert.equal(await result.locator('[data-status="NOT_ANSWERED"]').count(),3);
  await supplySelect.selectOption({label:'다자녀'});
  await modelSelect.selectOption('3101');
  await run.click();
  await result.getByText('이 공급 유형은 아직 조건별 분석을 지원하지 않습니다.').waitFor();
  assert.equal(await result.locator('[data-condition]').count(),0);

  await supplySelect.selectOption({label:'일반공급'});
  await run.click();
  await condition('MINIMUM_ADULT_AGE').waitFor();
  for (const width of [320,390]) {
    await analysis.setViewportSize({width,height:844});
    assert.ok(await analysis.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `analysis overflow at ${width}`);
  }
  await analysis.screenshot({path:resolve(artifacts, 'eligibility-mobile.png'),fullPage:true});

  await analysis.route(/\/api\/v1\/announcements\/1024\/supplies\//, route =>
    route.fulfill({ status: 404, json: { code: 'RESOURCE_NOT_FOUND' } }));
  await run.click();
  await analysis.getByText('선택한 공급 유형·주택형을 찾을 수 없습니다.').waitFor();
  await analysis.unrouteAll({ behavior: 'wait' });
  await analysis.goto(`${origin}/#notice/1024`);
  await analysis.getByRole('link',{name:'내 자격 분석하기'}).click();
  await supplySelect.waitFor();

  // 자격 분석이 아닌 곳에서 답변을 저장하면 공고 탐색의 후보 탭에서 저장한 답변으로 공고를 분류합니다.
  const saveToExplore = async () => {
    await analysis.getByText(/복원했습니다/).waitFor();
    for (let step = 0; step < 6; step += 1) await nextStep();
    const replacedAgain = analysis.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'PUT');
    await analysis.getByRole('button',{name:'임시 저장',exact:true}).click();
    assert.equal((await replacedAgain).status(),200);
    await analysis.waitForFunction(() => location.hash === '#explore');
    await analysis.locator('[data-group="candidate"][aria-pressed="true"]').waitFor();
    // 로컬 표본의 첫 페이지에는 후보가 없을 수 있어 전체 탭에서 분류 배지를 확인합니다.
    await analysis.locator('[data-group="all"]').click();
    // 분석 중 배지도 같은 클래스이므로, 모든 공고의 분석이 끝날 때까지 기다립니다.
    await analysis.waitForFunction(() => {
      const badges = [...document.querySelectorAll('.notice-eligibility-badge')];
      return badges.length > 0 && badges.every(badge => badge.dataset.bucket !== 'pending');
    });
    assert.equal(await analysis.locator('.notice-eligibility-badge',{hasText:'분석 실패'}).count(),0);
  };
  await analysis.goto(`${origin}/#notice/1024`);
  await analysis.getByRole('link',{name:'내 청약 준비'}).first().click();
  await analysis.getByRole('link',{name:'내 청약 정보',exact:true}).click();
  await saveToExplore();
  await analysis.getByRole('link',{name:'홈',exact:true}).click();
  await analysis.getByRole('link',{name:'저장한 답변 이어보기'}).click();
  await saveToExplore();
  await analysis.goto(`${origin}/#analysis/1024/2050/3101`);
  await supplySelect.waitFor();

  // 초안을 열지 않는 환경(demo·운영)에서는 개인 API를 부르지 않습니다.
  const closed = await browser.newPage({viewport:{width:390,height:844}});
  closed.on('pageerror', error => errors.push(error.message));
  const personalCalls = [];
  closed.on('request', request => {
    if (/\/guest\/draft|\/eligibility/.test(request.url())) personalCalls.push(request.url());
  });
  await closed.route(`${origin}/`, async route => {
    const response = await route.fetch();
    await route.fulfill({ response, body: (await response.text()).replace('data-draft="on"', 'data-draft="off"') });
  });
  await closed.goto(`${origin}/#analysis/1024/2050/3101`);
  await closed.getByText('이 환경에서는 자격 분석을 사용할 수 없습니다.').waitFor();
  await closed.goto(`${origin}/#notice/1024`);
  await closed.getByRole('heading',{name:'해링턴 플레이스 문래',level:1}).waitFor();
  assert.equal(await closed.getByRole('link',{name:/자격 분석/}).count(),0);
  assert.deepEqual(personalCalls,[]);
  assert.deepEqual(errors,[]);
  console.log({baseline,after,prototypeLayout:'passed',eligibility:'passed',errors});
} finally {
  await browser.close();
}
