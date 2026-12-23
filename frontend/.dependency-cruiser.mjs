/**
 * 의존 방향은 app → pages → features → shared 하나뿐입니다.
 * 규칙마다 위반 예시가 실제로 걸리는지는 config/gates.test.ts가 확인합니다.
 * @type {import('dependency-cruiser').IConfiguration}
 */
export default {
  forbidden: [
    {
      name: 'no-circular',
      severity: 'error',
      comment: '서로 가져다 쓰는 파일은 따로 고치거나 테스트할 수 없습니다.',
      from: {},
      to: { circular: true },
    },
    {
      name: 'shared-is-base',
      severity: 'error',
      from: { path: '^src/shared/' },
      to: { path: '^src/(app|pages|features|mocks)/' },
    },
    {
      name: 'features-below-pages',
      severity: 'error',
      from: { path: '^src/features/' },
      to: { path: '^src/(app|pages|mocks)/' },
    },
    {
      name: 'features-are-separate',
      severity: 'error',
      comment: '여러 기능이 함께 쓰는 코드는 shared로 옮기고, 조합은 pages에서 합니다.',
      from: { path: '^src/features/([^/]+)/' },
      to: { path: '^src/features/', pathNot: '^src/features/$1/' },
    },
    {
      name: 'pages-below-app',
      severity: 'error',
      from: { path: '^src/pages/' },
      to: { path: '^src/(app|mocks)/' },
    },
    {
      name: 'mocks-only-from-main',
      severity: 'error',
      comment: 'Mock은 main.tsx의 개발 모드 분기에서만 켭니다.',
      from: { path: '^src/', pathNot: '^src/(mocks/|app/main\\.tsx$)|\\.test\\.tsx?$' },
      to: { path: '^src/mocks/' },
    },
    {
      name: 'mocks-only-dynamic',
      severity: 'error',
      comment: '정적으로 가져오면 운영 빌드에 Mock이 섞입니다.',
      from: { path: '^src/app/main\\.tsx$' },
      to: { path: '^src/mocks/', dynamic: false },
    },
    {
      name: 'msw-only-in-mocks',
      severity: 'error',
      from: { path: '^src/', pathNot: '^src/mocks/|\\.test\\.tsx?$' },
      to: { path: '(^|/)msw(/|$)' },
    },
    {
      name: 'inspection-only-dynamic',
      severity: 'error',
      comment: 'API 검증 패널은 서버가 허용한 환경에서만 내려받습니다.',
      from: { path: '^src/', pathNot: '^src/features/inspection/' },
      to: { path: '^src/features/inspection/', dynamic: false },
    },
    {
      name: 'session-is-private',
      severity: 'error',
      comment: '토큰은 API 클라이언트와 AuthProvider만 다룹니다. 화면은 useAuth를 씁니다.',
      from: {
        path: '^src/',
        pathNot: '^src/shared/(auth/(AuthProvider|session)|api/client)(\\.test)?\\.tsx?$',
      },
      to: { path: '^src/shared/auth/session\\.ts$' },
    },
    {
      name: 'generated-types-are-private',
      severity: 'error',
      comment: 'OpenAPI 생성 타입은 types.ts와 endpoints.ts를 거쳐 씁니다.',
      from: { path: '^src/', pathNot: '^src/shared/api/(types|endpoints)\\.ts$' },
      to: { path: '^src/shared/api/generated/' },
    },
    {
      name: 'no-legacy-screen',
      severity: 'error',
      from: { path: '^src/' },
      to: { path: '^(public|test|server\\.js)' },
    },
    {
      name: 'no-dev-dependency',
      severity: 'error',
      from: { path: '^src/', pathNot: '(^src/mocks/|\\.test\\.tsx?$)' },
      to: {
        dependencyTypes: ['npm-dev'],
        dependencyTypesNot: ['type-only'],
        pathNot: '^node_modules/@types/',
      },
    },
    {
      name: 'no-unresolvable',
      severity: 'error',
      from: { path: '^src/' },
      to: { couldNotResolve: true, pathNot: '\\.css$' },
    },
  ],
  options: {
    doNotFollow: { path: 'node_modules' },
    tsPreCompilationDeps: true,
    tsConfig: { fileName: 'tsconfig.app.json' },
    enhancedResolveOptions: {
      exportsFields: ['exports'],
      conditionNames: ['import', 'browser', 'default', 'types'],
    },
  },
};
