import { defineConfig } from '@playwright/test';

const serverPort = process.env.E2E_SERVER_PORT ?? '24173';
const mockPort = process.env.E2E_MOCK_PORT ?? '24175';
const serverOrigin = `http://localhost:${serverPort}`;
const mockOrigin = `http://localhost:${mockPort}`;
/** 지정하면 미리보기 서버 대신 화면을 담은 JAR(Spring Boot)을 직접 검사합니다. CI가 사용합니다. */
const jarOrigin = process.env.E2E_JAR_ORIGIN;

/**
 * server: 빌드한 화면 + 실제 Spring Boot(로컬 표본 DB). mock: Mock 개발 서버. 결과를 섞어 보고하지 않습니다.
 * server는 백엔드를 먼저 켜야 하고, SERVICE_ORIGIN이 이 화면 주소(기본 http://localhost:24173)여야 답변을 저장할 수 있습니다.
 */
export default defineConfig({
  testDir: 'tests',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  workers: 4,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    channel: 'chrome',
    locale: 'ko-KR',
    timezoneId: 'Asia/Seoul',
    // 답변이 담긴 화면을 남기지 않도록 실패했을 때만 저장합니다. 표본 값만 입력합니다.
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
  projects: [
    {
      name: 'server',
      testDir: 'tests/server',
      use: { baseURL: jarOrigin ?? serverOrigin },
      webServer: jarOrigin
        ? undefined
        : {
            command: 'npm run preview',
            url: serverOrigin,
            env: { FRONTEND_PORT: serverPort },
            reuseExistingServer: false,
          },
    },
    {
      name: 'mock',
      testDir: 'tests/mock',
      use: { baseURL: mockOrigin },
      webServer: {
        command: 'npm run dev:mock',
        url: mockOrigin,
        env: { FRONTEND_PORT: mockPort },
        reuseExistingServer: false,
      },
    },
  ],
});
