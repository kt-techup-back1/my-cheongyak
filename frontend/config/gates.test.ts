// @vitest-environment node
import { execFile } from 'node:child_process';
import { mkdir, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { promisify } from 'node:util';
import { cruise, type ICruiseResult } from 'dependency-cruiser';
import { ESLint } from 'eslint';
import { afterEach, describe, expect, it } from 'vitest';
import rules from '../.dependency-cruiser.mjs';
import { findBuildProblems } from './build-problems.ts';

/** 규칙이 있다는 사실이 아니라, 어겼을 때 실제로 실패하는지를 확인합니다. */

let folder: string | undefined;
async function folderWith(files: Record<string, string>) {
  // macOS의 임시 폴더는 심볼릭 링크라 실제 경로로 바꿔야 규칙의 경로와 맞습니다.
  folder = await mkdtemp(join(await realpath(tmpdir()), 'my-cheongyak-gates-'));
  for (const [path, content] of Object.entries(files)) {
    await mkdir(dirname(join(folder, path)), { recursive: true });
    await writeFile(join(folder, path), content);
  }
  return folder;
}
afterEach(async () => {
  if (folder) await rm(folder, { recursive: true });
  folder = undefined;
});

describe('의존 방향(dependency-cruiser)', () => {
  const violations = async (files: Record<string, string>) => {
    const baseDir = await folderWith(files);
    const { output } = await cruise(['src'], {
      baseDir,
      validate: true,
      ruleSet: { forbidden: rules.forbidden },
      tsPreCompilationDeps: true,
      doNotFollow: { path: 'node_modules' },
    });
    return [...new Set((output as ICruiseResult).summary.violations.map(({ rule }) => rule.name))];
  };
  const target = 'export const value = 1;';
  const use = (path: string) => `import { value } from '${path}'; export const used = value;`;

  it.each<[string, Record<string, string>]>([
    ['no-circular', { 'src/shared/a.ts': use('./b'), 'src/shared/b.ts': use('./a') }],
    [
      'shared-is-base',
      { 'src/shared/a.ts': use('../features/x/b'), 'src/features/x/b.ts': target },
    ],
    [
      'features-below-pages',
      { 'src/features/x/a.ts': use('../../pages/b'), 'src/pages/b.ts': target },
    ],
    [
      'features-are-separate',
      { 'src/features/x/a.ts': use('../y/b'), 'src/features/y/b.ts': target },
    ],
    ['pages-below-app', { 'src/pages/a.ts': use('../app/b'), 'src/app/b.ts': target }],
    [
      'mocks-only-from-main',
      { 'src/app/routes.ts': "void import('../mocks/b');", 'src/mocks/b.ts': target },
    ],
    ['mocks-only-dynamic', { 'src/app/main.tsx': use('../mocks/b'), 'src/mocks/b.ts': target }],
    [
      'msw-only-in-mocks',
      { 'src/pages/a.ts': "import { http } from 'msw/http'; export { http };" },
    ],
    [
      'inspection-only-dynamic',
      {
        'src/app/main.tsx': use('../features/inspection/b'),
        'src/features/inspection/b.ts': target,
      },
    ],
    [
      'session-is-private',
      { 'src/pages/a.ts': use('../shared/auth/session'), 'src/shared/auth/session.ts': target },
    ],
    [
      'generated-types-are-private',
      {
        'src/pages/a.ts': use('../shared/api/generated/b'),
        'src/shared/api/generated/b.ts': target,
      },
    ],
    ['no-legacy-screen', { 'src/pages/a.ts': use('../../public/b'), 'public/b.ts': target }],
    [
      'no-dev-dependency',
      {
        'src/pages/a.ts': "import tool from 'tool'; export { tool };",
        'package.json': '{"devDependencies":{"tool":"1.0.0"}}',
        'node_modules/tool/package.json': '{"name":"tool","main":"index.js"}',
        'node_modules/tool/index.js': 'module.exports = 1;',
      },
    ],
    ['no-unresolvable', { 'src/pages/a.ts': use('./nothing') }],
  ])('%s 위반을 찾는다', async (rule, files) => {
    expect(await violations(files)).toContain(rule);
  });

  it('허용한 방향은 막지 않는다', async () => {
    expect(
      await violations({
        'src/app/main.tsx': "void import('../mocks/b'); void import('../pages/a');",
        'src/pages/a.ts': use('../features/x/b'),
        'src/features/x/b.ts': `${use('../../shared/c')} export { value } from '../../shared/c';`,
        'src/shared/c.ts': target,
        'src/mocks/b.ts': target,
      }),
    ).toEqual([]);
  });
});

describe('인증·API 계약(ESLint)', () => {
  const eslint = new ESLint();
  /** 타입 정보가 필요하므로 이미 있는 파일의 내용만 바꿔 검사합니다. */
  const errors = async (code: string, filePath = 'src/app/routes.tsx') => {
    const [result] = await eslint.lintText(code, { filePath });
    return result?.messages.map(({ ruleId }) => ruleId) ?? [];
  };

  it.each([
    ['화면에서 fetch 직접 호출', "void fetch('/api/v1/announcements');", 'no-restricted-globals'],
    ['window.fetch 우회', "void window.fetch('/api/v1/x');", 'no-restricted-properties'],
    ['XMLHttpRequest', 'new XMLHttpRequest();', 'no-restricted-globals'],
    ['localStorage에 토큰 저장', "localStorage.setItem('token', 'x');", 'no-restricted-globals'],
    ['window.sessionStorage 우회', 'window.sessionStorage.clear();', 'no-restricted-properties'],
    ['쿠키 직접 접근', 'export const cookie = document.cookie;', 'no-restricted-properties'],
    [
      'HTML 주입',
      'export const x = <p dangerouslySetInnerHTML={{ __html: "" }} />;',
      'no-restricted-syntax',
    ],
    ['any로 계약 우회', 'export const x = (y: any) => y;', '@typescript-eslint/no-explicit-any'],
  ])(
    '%s을(를) 막는다',
    async (_, code, rule) => {
      expect(await errors(code)).toContain(rule);
    },
    30_000,
  );

  it('API 클라이언트의 fetch는 허용하고 저장소는 막는다', async () => {
    const client = 'src/shared/api/client.ts';
    expect(await errors("void fetch('/api/v1/x');", client)).toEqual([]);
    expect(await errors('localStorage.clear();', client)).toContain('no-restricted-globals');
  });
});

describe('빌드 결과물', () => {
  const html =
    '<html lang="ko" data-inspection="off" data-draft="on" data-email="off" data-sign-in="off" data-unborn="off" data-family="off" data-layout="prototype" data-naver-map-client-id="">';

  it('Mock·기존 화면·바뀐 서버 치환 속성을 찾는다', async () => {
    const dist = await folderWith({
      'index.html': html.replace('data-draft="on"', 'data-draft="true"'),
      'mockServiceWorker.js': '',
      'layout.js': '',
      'assets/index.js': 'const notice = "Mock 모드";',
      'assets/inspection-a1.js': '',
    });
    expect(await findBuildProblems(dist)).toHaveLength(4);
  });

  it('정상 결과물은 통과한다', async () => {
    const dist = await folderWith({
      'index.html': html,
      'assets/index.js': 'export {};',
      'assets/inspection-a1.js': '',
    });
    expect(await findBuildProblems(dist)).toEqual([]);
  });

  it('검증 패널의 파일 이름이 바뀌어 서버가 운영에서 막지 못하는 상태를 찾는다', async () => {
    const dist = await folderWith({ 'index.html': html, 'assets/panel-a1.js': '' });
    expect(await findBuildProblems(dist)).toEqual(['검증 패널 파일 없음: assets/inspection-*.js']);
  });

  it('빌드 명령은 문제가 있으면 실패하고, 없으면 확인했다고 남긴다', async () => {
    const verify = (dist: string) =>
      promisify(execFile)(process.execPath, [join(import.meta.dirname, 'verify-build.ts'), dist]);
    const good = await folderWith({ 'index.html': html, 'assets/inspection-a1.js': '' });
    expect((await verify(good)).stdout).toContain('빌드 결과물 확인');
    await writeFile(join(good, 'layout.js'), '');
    await expect(verify(good)).rejects.toMatchObject({ code: 1 });
  });
});
