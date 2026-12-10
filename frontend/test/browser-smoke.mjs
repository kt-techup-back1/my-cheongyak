import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { mkdir } from 'node:fs/promises';
import { resolve } from 'node:path';

const playwrightModule = process.env.PLAYWRIGHT_MODULE;
if (!playwrightModule) throw new Error('이미 설치한 Playwright index.mjs 경로를 PLAYWRIGHT_MODULE로 지정하세요.');
const { chromium } = await import(pathToFileURL(resolve(playwrightModule)).href);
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
  await page.goto('http://localhost:24173');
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
  await page.goto('http://localhost:24173/#notice/1024');
  await page.getByRole('heading',{name:'해링턴 플레이스 문래',level:1}).waitFor();
  await page.getByRole('link',{name:'공식 공고문'}).waitFor();
  await page.goto('http://localhost:24173/#notice/999999');
  await page.getByText('해당 번호의 공고를 찾을 수 없습니다.').waitFor();
  await page.getByRole('link',{name:'내 청약 정보',exact:true}).click();
  await page.getByLabel('생년월일').fill('1999-04-20');
  await page.getByLabel('현재 거주 시도').selectOption('41');
  await page.getByLabel('청약통장 종류').selectOption('HOUSING_SUBSCRIPTION_SAVINGS');
  await page.getByLabel('인정 금액 (원)').fill('0');
  await page.getByRole('button',{name:'API 검증',exact:true}).click();
  await page.getByRole('button',{name:'서비스 모드',exact:true}).click();
  assert.equal(await page.getByLabel('생년월일').inputValue(),'1999-04-20');
  const saved = page.waitForResponse(response => response.url().endsWith('/api/v1/guest/draft') && response.request().method() === 'POST');
  await page.getByRole('button',{name:'임시 저장',exact:true}).click();
  assert.equal((await saved).status(),201);
  await page.getByText(/저장했습니다/).waitFor();
  await page.reload();
  await page.getByRole('button',{name:'저장 답변 복원'}).click();
  await page.getByText(/복원했습니다/).waitFor();
  assert.equal(await page.getByLabel('생년월일').inputValue(),'1999-04-20');
  await page.getByRole('button',{name:'API 검증',exact:true}).click();
  assert.doesNotMatch(await page.locator('#inspection-panel').innerText(),/1999-04-20/);
  await page.getByRole('button',{name:'서비스 모드',exact:true}).click();
  await page.getByRole('link',{name:'청약 일정',exact:true}).click();
  await page.getByRole('heading',{name:'청약 일정'}).waitFor();
  await page.getByRole('button',{name:/^7일,/}).click();
  await page.getByRole('heading',{name:'7일 일정'}).waitFor();
  await page.getByRole('link',{name:'창동 리버뷰 아파트'}).waitFor();
  await page.goto('http://localhost:24173');
  await page.getByRole('heading',{name:'청약 공고 탐색'}).waitFor();
  for (const width of [390,768,1440]) {
    await page.setViewportSize({width,height:844});
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),true,`overflow at ${width}`);
  }
  await page.setViewportSize({width:390,height:844});
  await page.getByLabel('화면 테마').selectOption('dark');
  assert.equal(await page.evaluate(() => getComputedStyle(document.documentElement).colorScheme),'dark');
  await page.screenshot({path:resolve(artifacts, 'frontend-mobile-dark.png')});
  assert.deepEqual(errors,[]);
  console.log({baseline,after,errors});
} finally {
  await browser.close();
}
