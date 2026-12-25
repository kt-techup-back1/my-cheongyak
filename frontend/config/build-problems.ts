import { readdir, readFile } from 'node:fs/promises';
import { join } from 'node:path';

/** 서버(FrontendController)가 문자열로 찾아 바꾸는 속성입니다. */
const serverAttributes = [
  'data-inspection="off"',
  'data-draft="on"',
  'data-email="off"',
  'data-sign-in="off"',
  'data-unborn="off"',
  'data-family="off"',
  'data-naver-map-client-id=""',
];
/** Mock 화면 문구와 MSW 워커 이름입니다. 하나라도 있으면 Mock이 섞인 것입니다. */
const mockMarks = ['mockServiceWorker', 'Mock 모드'];

export async function findBuildProblems(dist: string): Promise<string[]> {
  const problems: string[] = [];
  const files = (await readdir(dist, { recursive: true, withFileTypes: true }))
    .filter((entry) => entry.isFile())
    .map((entry) => join(entry.parentPath, entry.name));
  for (const file of files) {
    const name = file.slice(dist.length + 1).replaceAll('\\', '/');
    // 해시가 붙은 assets와 index.html 외의 파일은 기존 화면이나 Mock 워커입니다.
    if (name !== 'index.html' && !name.startsWith('assets/'))
      problems.push(`예상하지 않은 파일: ${name}`);
    if (!/\.(js|css|html)$/.test(name)) continue;
    const content = await readFile(file, 'utf8');
    for (const mark of mockMarks) if (content.includes(mark)) problems.push(`Mock 포함: ${name}`);
    if (name !== 'index.html') continue;
    for (const attribute of serverAttributes) {
      if (!content.includes(attribute)) problems.push(`서버 치환 속성 없음: ${attribute}`);
    }
  }
  // 서버(ApiSecurity)가 이 이름으로 운영에서 API 검증 패널을 막습니다. 이름이 바뀌면 그대로 공개됩니다.
  if (!files.some((file) => /[\\/]assets[\\/]inspection-[^\\/]+\.js$/.test(file)))
    problems.push('검증 패널 파일 없음: assets/inspection-*.js');
  if (!files.some((file) => file === join(dist, 'index.html'))) problems.push('index.html 없음');
  return problems;
}
