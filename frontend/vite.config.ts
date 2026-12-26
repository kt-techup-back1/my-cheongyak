import react from '@vitejs/plugin-react';
import { defineConfig } from 'vitest/config';
import { mockWorker } from './config/mock-worker.ts';
import { serverPage } from './config/server-page.ts';

const port = Number(process.env.FRONTEND_PORT ?? 24173);
const backend = process.env.BACKEND_ORIGIN ?? 'http://127.0.0.1:8080';

export default defineConfig(({ mode }) => {
  const mock = mode === 'mock';
  const server = {
    host: '127.0.0.1',
    port,
    strictPort: true,
    // Origin 헤더를 그대로 넘깁니다. 백엔드의 SERVICE_ORIGIN이 이 화면 주소와 같아야 저장할 수 있습니다.
    proxy: mock
      ? undefined
      : { '/api': { target: backend, timeout: 15_000, proxyTimeout: 15_000 } },
  };
  return {
    plugins: [
      react(),
      mockWorker(),
      serverPage({
        inspection: process.env.FRONTEND_INSPECTION !== 'off',
        draft: process.env.FRONTEND_DRAFT !== 'off',
        // 로컬 백엔드처럼 기본은 켜고, 값을 정했다면 'on'일 때만 켭니다.
        email: (process.env.FRONTEND_EMAIL ?? 'on') === 'on',
        // 로컬 백엔드처럼 기본은 켜고, 값을 정했다면 'on'일 때만 켭니다.
        signIn: (process.env.FRONTEND_SIGN_IN ?? 'on') === 'on',
        // 백엔드의 태아 수 수집 설정처럼 기본은 끕니다.
        unborn: process.env.FRONTEND_UNBORN === 'on',
        // 백엔드의 로컬 기본값처럼 끕니다. 켜려면 백엔드 설정도 함께 켭니다.
        family: process.env.FRONTEND_FAMILY === 'on',
        mapClientId: process.env.NAVER_MAPS_WEB_CLIENT_ID?.trim() ?? '',
      }),
    ],
    // public/은 전환 전까지 서비스하는 기존 화면이라 새 빌드에 복사하지 않습니다.
    publicDir: false,
    server,
    preview: server,
    // 서버 CSP(img-src 'self')가 data: 주소를 막으므로 이미지를 인라인하지 않습니다.
    build: { assetsInlineLimit: 0 },
    test: {
      environment: 'jsdom',
      include: ['src/**/*.test.{ts,tsx}', 'config/**/*.test.ts'],
      setupFiles: ['./config/vitest-setup.ts'],
      restoreMocks: true,
    },
  };
});
