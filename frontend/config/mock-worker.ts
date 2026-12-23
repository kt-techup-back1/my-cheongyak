import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { dirname, resolve } from 'node:path';
import type { Plugin } from 'vite';

/**
 * Mock 모드의 개발 서버에서만 MSW 워커를 내려줍니다. 파일을 저장소나 정적 폴더에 두지 않으므로
 * 빌드 결과물에 섞일 수 없습니다.
 */
export function mockWorker(): Plugin {
  return {
    name: 'my-cheongyak-mock-worker',
    apply: (_, { command, mode, isPreview }) =>
      command === 'serve' && mode === 'mock' && !isPreview,
    configureServer(server) {
      const root = dirname(createRequire(import.meta.url).resolve('msw/package.json'));
      server.middlewares.use('/mockServiceWorker.js', (_request, response, next) => {
        readFile(resolve(root, 'lib/mockServiceWorker.js')).then((worker) => {
          response.setHeader('Content-Type', 'text/javascript; charset=utf-8');
          response.setHeader('Cache-Control', 'no-store');
          response.end(worker);
        }, next);
      });
    },
  };
}
