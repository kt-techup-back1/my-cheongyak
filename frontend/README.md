# 마이청약 프론트엔드

마이청약 홈에서 지역 검색, 이번 주 일정, 내 청약 준비로 이동합니다. 공고 목록·상세·주변 시설, 가입·로그인, 프로필·선호, 관심 공고, 비회원 답변, 자격 분석은 Spring Boot API를 사용합니다. 발표 시연 순서는 [로컬 실행 가이드의 시연 절](../docs/LOCAL_SETUP.md#7-자격-분석-화면-시연)에 있습니다.

> **화면 제공 방식(#198)** · 화면은 React·TypeScript·Vite(`src/`)이고, Gradle이 `bootRun`과 `bootJar`에서 자동으로 빌드해 Spring Boot가 제공합니다. 팀원은 Node.js·npm 없이 서버만 실행하면 화면을 볼 수 있습니다. 전환 전 화면(`public/`)은 더 이상 JAR에 들어가지 않으며 비교용으로만 남아 있습니다.

## 로컬 실행

[로컬 PostgreSQL](../docs/LOCAL_SETUP.md)을 준비하고 저장소 루트에서 실행하세요. 이 방식은 화면과 API를 같은 출처에서 제공하며 Node.js 설치가 필요하지 않습니다.

```sh
SERVICE_ORIGIN=http://localhost:24173 ./gradlew bootRun --args='--server.port=24173'
```

브라우저에서 `http://localhost:24173/`에 접속합니다. 비회원 답변의 쿠키와 서버의 Origin 검사를 확인할 때도 같은 주소를 사용하세요.

### 새 화면 개발

Node.js 24가 필요합니다(`.node-version`).

```sh
npm --prefix frontend ci
```

| 명령 | 응답 | 용도 |
| --- | --- | --- |
| `npm --prefix frontend run dev` | 실제 Spring Boot(프록시) | 연동 개발과 확인 |
| `npm --prefix frontend run dev:mock` | 가짜 응답(MSW). 화면 위에 "Mock 모드"를 항상 표시 | 서버 없이 화면 상태 개발 |
| `npm --prefix frontend run build` | — | API 타입 생성 → 타입 검사 → 빌드 → 결과물 검사 |
| `npm --prefix frontend run preview` | 실제 Spring Boot(프록시) | 빌드 결과물 확인 |

`dev`와 `preview`는 [로컬 PostgreSQL](../docs/LOCAL_SETUP.md)과 백엔드를 먼저 실행하고 `http://localhost:24173`으로 접속합니다. 비회원 답변의 쿠키와 Origin 검사 때문에 IP 주소 대신 `localhost`를 사용합니다.

```sh
SERVICE_ORIGIN=http://localhost:24173 ./gradlew bootRun
```

| 환경 변수 | 기본값 | 설명 |
| --- | --- | --- |
| `BACKEND_ORIGIN` | `http://127.0.0.1:8080` | 백엔드 주소 |
| `FRONTEND_PORT` | `24173` | 화면 포트. 바꾸면 백엔드의 `SERVICE_ORIGIN`도 맞춥니다 |
| `FRONTEND_INSPECTION` | 켜짐 | `off`면 API 검증 버튼을 숨깁니다 |
| `FRONTEND_DRAFT` | 켜짐 | `off`면 답변·분석을 열지 않는 환경(demo·운영)을 재현합니다 |
| `FRONTEND_EMAIL` | 켜짐 | `off`면 메일 확인·재설정을 열지 않는 환경(demo·운영 기본)을 재현합니다. 값을 정했다면 `on`일 때만 켭니다 |
| `FRONTEND_SIGN_IN` | 켜짐 | `off`면 가입·로그인을 닫은 환경(첫 공개 배포)을 재현합니다. 값을 정했다면 `on`일 때만 켭니다 |
| `FRONTEND_UNBORN` | 꺼짐 | `on`이면 태아 수를 별도 동의와 함께 묻는 환경을 재현합니다. 백엔드도 `MYCHEONGYAK_PRIVACY_SENSITIVEPROFILECOLLECTIONENABLED=true`로 켜야 저장됩니다 |
| `FRONTEND_FAMILY` | 꺼짐 | `on`이면 비회원에게도 가구·배우자·주택 정보를 묻는 환경(demo 기본)을 재현합니다. 백엔드도 `my-cheongyak.privacy.family-profile-collection-enabled=true`로 켜야 저장됩니다 |
| `NAVER_MAPS_WEB_CLIENT_ID` | 없음 | 네이버지도 브라우저용 Client ID |

전환 전 화면은 `npm --prefix frontend start`(검증 모드는 `run legacy:dev`)로 엽니다.

## API 검증 모드

`local`, `development`, `test`, `shared-dev`, `demo` 프로필의 Spring Boot 화면에서 열 수 있습니다. Vite 개발 서버와 미리보기에서는 기본으로 켜집니다. 상단 **API 검증** 버튼에서 매핑 목록, 요청 경로, 관측한 HTTP 상태·요청 시간과 공개 공고 상세 JSON을 확인할 수 있습니다. 임시 답변과 자격 분석의 요청·응답은 패널에 싣지 않습니다. 패널을 열고 닫아도 입력값과 검색 조건이 유지됩니다. 조회만 패널에서 재실행할 수 있습니다.

프로필을 지정하지 않은 Spring Boot JAR에서는 검증 버튼이 표시되지 않으며 스크립트 URL은 404를 반환합니다. `demo`에서도 실제 허용 API는 기존 시연 계약을 따릅니다. 개발 프록시는 루프백에만 바인딩되며 `NODE_ENV=production`에서는 검증 스크립트를 제공하지 않습니다.

## 빌드와 배포

`./gradlew bootJar`는 화면·CSS·JavaScript 모듈과 API를 같은 JAR에 담습니다. `docker build -t my-cheongyak .`로 같은 구성의 Java 런타임 이미지를 만듭니다. JAR 또는 컨테이너에 백엔드가 요구하는 `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`를 실행 시 전달하세요. 프로필 없이 실행하면 `ACCESS_JWT_ISSUER`, `ACCESS_JWT_AUDIENCE`, `ACCESS_JWT_SECRET_BASE64`도 필수이고, 가입·로그인에는 `SERVICE_ORIGIN`이 필요합니다([설정 방법](../docs/LOCAL_SETUP.md#회원-가입로그인과-jwt-설정)). Docker 컨테이너 포트는 8080입니다. 운영용 DB와 HTTPS 구성은 기존 배포 환경을 따릅니다.

| 명령 | 화면 처리 |
| --- | --- |
| `./gradlew bootRun` | 화면을 준비한 뒤 서버를 켭니다. 소스가 그대로면 건너뜁니다. 빌드에 실패하면 원인을 로그에 남기고 마지막으로 성공한 화면이나 안내로 서버를 켭니다 |
| `./gradlew bootRun -PskipFrontend` | 화면 빌드를 건너뜁니다 |
| `./gradlew bootJar` | 화면 빌드가 실패하면 멈춥니다. JAR의 화면이 현재 소스로 만든 것인지, Mock·Storybook 파일이 없는지 검사하며 건너뛸 수 없습니다 |
| `./gradlew test`, `integrationTest` | 화면을 빌드하지 않습니다 |

빌드 과정은 [`gradle/frontend.gradle`](../gradle/frontend.gradle)에 있습니다. `.node-version`의 Node.js를 내려받아 SHA-256을 확인하고 `npm ci`, `npm run build`를 실행합니다. Node 버전을 올릴 때는 그 파일의 SHA-256도 함께 바꿉니다.

서버는 화면 주소([주소 목록](docs/integration.md#react-화면-197))에 같은 `index.html`을 돌려주고, 목록에 없는 주소에는 JSON 404를 돌려줍니다. 새 최상위 주소를 추가하면 `FrontendController`와 `ApiSecurity`에도 등록합니다. CI가 실행하는 검사는 [CI/CD 안내](../docs/CI_CD.md)에 있습니다.

## 개발과 테스트

```text
src/app       라우터·공통 셸·Provider. 화면을 조립하는 곳
src/pages     주소 하나에 대응하는 화면
src/features  기능별 화면 조각과 규칙(explore, notice, profile, analysis …)
src/shared    API 클라이언트·인증·공용 컴포넌트·예시 데이터
src/mocks     Mock 개발 모드 전용. 운영 빌드에 들어가지 않음
```

의존 방향은 `app → pages → features → shared` 하나이고 기능끼리는 서로 가져다 쓰지 않습니다. 서버 호출은 `shared/api/client.ts`의 `request`로만 하며, 주소와 요청·응답 타입은 [OpenAPI](../산출물/02_설계문서/openapi.yaml)에서 생성합니다. 새 API는 `shared/api/endpoints.ts`에 등록합니다.

| 명령 | 확인하는 것 |
| --- | --- |
| `npm --prefix frontend run check` | 형식·빌드·ESLint·의존 방향·단위와 컴포넌트 테스트 |
| `npm --prefix frontend run test:e2e -- --project=server` | 빌드한 화면과 **실제 Spring Boot**의 기준선 시나리오, axe-core 접근성 |
| `npm --prefix frontend run test:e2e -- --project=mock` | Mock 개발 모드. API 연동의 근거로 쓰지 않음 |
| `npm --prefix frontend test` | 전환 전 화면(`public/`)의 단위 테스트. 설치 없이 실행되며 CI가 사용 |

`config/gates.test.ts`는 인증·API 계약·Mock·의존 방향 규칙을 일부러 어긴 코드가 실제로 걸리는지 확인합니다. 규칙을 바꾸면 이 테스트도 함께 고칩니다.

`--project=server`는 먼저 `run build`를 실행하고, 표본 1024가 있는 로컬 DB와 `SERVICE_ORIGIN=http://localhost:24173`인 백엔드를 켠 뒤 실행합니다. 답변을 저장하고 가상 회원을 가입시키므로 공용 DB에서는 실행하지 않습니다. 설치된 Chrome을 사용합니다. `E2E_JAR_ORIGIN`에 실행 중인 서버 주소를 지정하면 미리보기 서버 대신 화면을 담은 JAR을 직접 검사합니다. 이때 백엔드의 `SERVICE_ORIGIN`도 같은 주소여야 하며 CI가 이 방식을 씁니다.

- 포트를 바꾸려면 `E2E_SERVER_PORT`(기본 24173), `E2E_MOCK_PORT`(기본 24175), `BACKEND_ORIGIN`을 지정하고 백엔드의 `SERVICE_ORIGIN`도 맞춥니다.
- 시나리오마다 새 회원을 가입시키므로, 로컬 백엔드의 `my-cheongyak.rate-limit.policies.*.requests`를 높여야 429 없이 끝납니다. 추천(`recommendation`)은 기본값(1분 20회)으로 통과하도록 작성했으므로, 추천 시나리오를 더할 때는 비회원 대신 새 회원을 쓰세요.
- 가족 정보 시나리오는 백엔드에 `my-cheongyak.privacy.family-profile-collection-enabled=true`가 필요합니다. 로컬 기본값은 꺼짐입니다.
- 회원 분석 시나리오는 표본 1024의 `housing_type`이 `PRIVATE_APT`여야 합니다. 표본(`fixtures/munrae.sql`)에 들어 있지만, 1024가 이미 있으면 다시 넣지 않으므로 그 전에 만든 로컬 DB는 새로 만듭니다.

가상 공고(`shared/samples`)는 아직 연결하지 않은 일정 화면과 그 상세(`/example/…`)에만 쓰고 항상 예시라고 표시합니다. 공고 목록은 `501 NOT_IMPLEMENTED`에도 예시로 바꾸지 않고 미구현이라고 안내합니다. 빈 목록과 요청 실패도 각 상태를 그대로 보여줍니다.

[API 매핑과 검증 기록](docs/integration.md) · [디자인 시스템 및 UI 가이드](docs/design.md)

## 네이버지도 연결

네이버 클라우드 **Maps** 애플리케이션에서 **Web Dynamic Map**과 **Geocoding**을 선택하고 Web 서비스 URL에 `http://localhost`를 등록합니다. Tailscale처럼 다른 호스트를 통해 접속하면 해당 서비스 주소도 등록합니다. 포트와 경로를 제외한 호스트 주소를 입력합니다. 발급받은 브라우저용 Client ID를 지정해 실행합니다. [네이버 지도 서비스 URL 안내](https://guide.ncloud-docs.com/docs/en/application-maps-troubleshoot) · [Geocoder 공식 가이드](https://navermaps.github.io/maps.js.ncp/docs/tutorial-Geocoder-Geocoding.html)

```sh
NAVER_MAPS_WEB_CLIENT_ID=발급받은_Client_ID npm --prefix frontend run dev
```

마이청약 공고 탐색에서 실제 지도를 확대·이동할 수 있습니다. Client ID가 없거나 인증·로드에 실패하면 참고 지도 배경을 표시합니다. 실제 공고 상세에서는 백엔드의 `noticeAddress`로 네이버 Geocoder를 호출해 일치하는 주소의 좌표에 핀을 표시합니다. 주소를 확인할 수 없으면 공고 주소와 네이버지도 검색 링크를 가능한 범위에서 제공합니다. SDK에는 브라우저용 Client ID만 전달합니다.

Vite 미리보기 서버는 로컬 HTTP에서 사용할 네이버 지도 호스트를 허용합니다. Spring Boot에서는 HTTPS로 제공하고, 같은 환경 변수에 Client ID를 지정한 뒤 서비스 주소를 Maps 애플리케이션에 등록하세요. 키 없이 실행하면 참고 지도와 주소를 표시합니다.
