import js from '@eslint/js';
import prettier from 'eslint-config-prettier';
import reactHooks from 'eslint-plugin-react-hooks';
import { defineConfig, globalIgnores } from 'eslint/config';
import globals from 'globals';
import tseslint from 'typescript-eslint';

const useClient = '서버 호출은 shared/api/client.ts의 request로만 합니다.';
const useMemory =
  '토큰·개인정보를 브라우저에 저장하지 않습니다. 화면 설정은 preferences.ts를 씁니다.';

const network = ['fetch', 'XMLHttpRequest', 'EventSource', 'WebSocket'];
const storage = ['localStorage', 'sessionStorage', 'indexedDB'];
const restrict = (names, message) => names.map((name) => ({ name, message }));
const restrictOn = (names, message) =>
  names.flatMap((property) =>
    ['window', 'globalThis', 'self'].map((object) => ({ object, property, message })),
  );

/** 인증·API 계약 규칙입니다. 의존 방향은 .dependency-cruiser.mjs가 맡습니다. */
const boundaries = ({ allowNetwork = false, allowStorage = false } = {}) => ({
  'no-restricted-globals': [
    'error',
    ...(allowNetwork ? [] : restrict(network, useClient)),
    ...(allowStorage ? [] : restrict(storage, useMemory)),
  ],
  'no-restricted-properties': [
    'error',
    ...(allowNetwork ? [] : restrictOn(network, useClient)),
    { object: 'navigator', property: 'sendBeacon', message: useClient },
    ...(allowStorage ? [] : restrictOn(storage, useMemory)),
    { object: 'document', property: 'cookie', message: useMemory },
  ],
});

export default defineConfig(
  globalIgnores([
    'dist/',
    'public/',
    'test/',
    'server.js',
    'src/shared/api/generated/',
    'playwright-report/',
    'test-results/',
  ]),
  { linterOptions: { reportUnusedDisableDirectives: 'error' } },
  js.configs.recommended,
  {
    files: ['**/*.{ts,tsx}'],
    extends: [tseslint.configs.recommendedTypeChecked],
    languageOptions: {
      parserOptions: { projectService: true, tsconfigRootDir: import.meta.dirname },
    },
    rules: {
      '@typescript-eslint/consistent-type-imports': 'error',
      '@typescript-eslint/switch-exhaustiveness-check': [
        'error',
        { considerDefaultExhaustiveForUnions: true },
      ],
      // AbortSignal.reason은 타입이 any라서 그대로 넘기는 경우를 허용합니다.
      '@typescript-eslint/prefer-promise-reject-errors': [
        'error',
        { allowThrowingAny: true, allowThrowingUnknown: true },
      ],
    },
  },
  {
    files: ['src/**/*.{ts,tsx}'],
    extends: [reactHooks.configs.flat.recommended],
    languageOptions: { globals: globals.browser },
    rules: {
      ...boundaries(),
      'no-console': 'error',
      'no-restricted-syntax': [
        'error',
        {
          selector: 'JSXAttribute[name.name="dangerouslySetInnerHTML"]',
          message: '서버 문자열을 HTML로 넣지 않습니다.',
        },
        {
          selector: 'AssignmentExpression[left.property.name=/^(innerHTML|outerHTML)$/]',
          message: '서버 문자열을 HTML로 넣지 않습니다.',
        },
      ],
    },
  },
  { files: ['src/shared/api/client.ts'], rules: boundaries({ allowNetwork: true }) },
  { files: ['src/shared/lib/preferences.ts'], rules: boundaries({ allowStorage: true }) },
  // 테스트는 서버 호출을 가로채고, 토큰이 저장소에 없는지 직접 확인합니다.
  {
    files: ['src/**/*.test.{ts,tsx}'],
    rules: { 'no-restricted-globals': 'off', 'no-restricted-properties': 'off' },
  },
  { files: ['*.{js,mjs}', 'config/**', 'tests/**'], languageOptions: { globals: globals.node } },
  prettier,
);
