# 마이청약 프론트엔드

마이청약 홈에서 지역 검색, 이번 주 일정, 내 청약 준비로 이동합니다. 공고 상세 조회, 비회원 답변 저장·복원·수정, 공급 유형·주택형별 자격 분석은 Spring Boot API를 사용합니다. 발표 시연 순서는 [로컬 실행 가이드의 시연 절](../docs/LOCAL_SETUP.md#7-자격-분석-화면-시연)에 있습니다. 공고 탐색은 목록 API의 응답을 사용하고, 명시적으로 미구현 응답을 보내는 개발 환경에서는 예시 공고를 표시합니다.

> **전환 예정(2026-12-15 결정)** · 이 화면은 #178 완료 직후 김한욱이 React·TypeScript·Vite로 옮깁니다. 아래 내용은 전환 전 현재 구조입니다. 팀원은 전환 뒤에도 Node.js·npm 없이 서버만 실행하면 화면을 볼 수 있습니다. 계획: [화면 연동 계획](docs/integration.md#전체-mvp-화면-연동-계획-2026-12-15), [기술 스택·빌드 통합](../산출물/02_설계문서/05_시스템아키텍처_기술스택.md#프론트엔드-기술-스택-2026-12-15-추가-결정).

## 로컬 실행

[로컬 PostgreSQL](../docs/LOCAL_SETUP.md)을 준비하고 저장소 루트에서 실행하세요. 이 방식은 화면과 API를 같은 출처에서 제공하며 Node.js 설치가 필요하지 않습니다.

```sh
SERVICE_ORIGIN=http://localhost:24173 ./gradlew bootRun --args='--server.port=24173'
```

브라우저에서 `http://localhost:24173/`에 접속합니다. 비회원 답변의 쿠키와 서버의 Origin 검사를 확인할 때도 같은 주소를 사용하세요.

### 프론트엔드만 빠르게 수정할 때

개발용 프록시는 Node.js 24 이상에서 동작합니다.

1. [백엔드 로컬 실행 가이드](../docs/LOCAL_SETUP.md)를 따라 로컬 PostgreSQL을 준비합니다. 브라우저에서 비회원 임시 답변을 저장할 수 있도록 백엔드 출처 허용값을 지정합니다.

   ```sh
   SERVICE_ORIGIN=http://localhost:24173 ./gradlew bootRun
   ```

2. 저장소 루트에서 프론트엔드를 실행하고 브라우저에서 `http://localhost:24173`에 접속합니다.

   ```sh
   npm --prefix frontend start
   ```

별도 백엔드 포트는 `BACKEND_ORIGIN=http://127.0.0.1:28080`처럼 지정합니다. `FRONTEND_PORT`를 변경하면 백엔드의 `SERVICE_ORIGIN`도 맞춰야 합니다. 비회원 쿠키 복원 테스트는 IP 주소 대신 `localhost`를 사용합니다. 공고 번호 1024는 백엔드의 로컬 개발 표본입니다.

## API 검증 모드

`local`, `development`, `test`, `shared-dev`, `demo` 프로필의 Spring Boot 화면에서 열 수 있습니다. Node 개발 프록시에서는 `npm --prefix frontend run dev`로 켭니다. 상단 **API 검증** 버튼에서 매핑 목록, 요청 경로, 관측한 HTTP 상태·요청 시간과 공개 공고 상세 JSON을 확인할 수 있습니다. 임시 답변과 자격 분석의 요청·응답은 패널에 싣지 않습니다. 패널은 페이지를 다시 렌더링하지 않으므로 열고 닫아도 입력값과 검색 조건이 유지됩니다. 조회만 패널에서 재실행할 수 있습니다.

프로필을 지정하지 않은 Spring Boot JAR에서는 검증 버튼이 표시되지 않으며 스크립트 URL은 404를 반환합니다. `demo`에서도 실제 허용 API는 기존 시연 계약을 따릅니다. 개발 프록시는 루프백에만 바인딩되며 `NODE_ENV=production`에서는 검증 스크립트를 제공하지 않습니다.

## 빌드와 배포

`./gradlew bootJar`는 화면·CSS·JavaScript 모듈과 API를 같은 JAR에 담습니다. `docker build -t my-cheongyak .`로 같은 구성의 Java 런타임 이미지를 만듭니다. JAR 또는 컨테이너에 백엔드가 요구하는 `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD`를 실행 시 전달하세요. 프로필 없이 실행하면 `ACCESS_JWT_ISSUER`, `ACCESS_JWT_AUDIENCE`, `ACCESS_JWT_SECRET_BASE64`도 필수이고, 가입·로그인에는 `SERVICE_ORIGIN`이 필요합니다([설정 방법](../docs/LOCAL_SETUP.md#회원-가입로그인과-jwt-설정)). Docker 컨테이너 포트는 8080입니다. 운영용 DB와 HTTPS 구성은 기존 배포 환경을 따릅니다.

`/`와 `/prototype-layout`은 같은 화면이고 `/first-integration`은 이전 비교 화면입니다. 화면 내부 이동은 해시를 사용하므로 하위 경로를 API로 보내는 라우팅 규칙을 추가할 필요가 없습니다. GitHub Actions에서 프론트엔드 단위 테스트, Gradle 검증과 Docker 이미지 빌드를 실행합니다.

## 개발과 테스트

- `public/app.js`는 화면과 사용자 흐름, `public/api.js`는 요청과 화면별 API 등록 정보를 담당합니다.
- `public/data.js`의 가상 공고는 목록 API의 `501 NOT_IMPLEMENTED` 응답 및 아직 연결되지 않은 일정 화면에 사용합니다. 정상적인 빈 목록과 실제 요청 실패는 각 상태를 화면에 표시합니다. 데이터 출처는 모드 전환과 독립적입니다.
- 새 API가 구현되면 계약과 실제 응답을 확인하고, API 등록 정보와 서버 프록시 허용 목록을 갱신합니다. 실제 데이터 화면에서 로딩·실패·빈 응답을 확인하고 예시 ID를 백엔드 ID로 사용하지 않습니다.
- `npm --prefix frontend test`는 API 오류, 미연동 요청 차단 및 초안 개인정보 가림을 확인합니다.
- 기존 Playwright와 Chrome을 이용한 브라우저 검증은 아래처럼 실행합니다. 실제 저장·분석 응답을 확인하므로 표본 1024가 있는 테스트용 DB에만 실행합니다. 주소는 `FRONTEND_TEST_ORIGIN`(기본 `http://localhost:24173`)으로 바꿉니다.

  ```sh
  PLAYWRIGHT_MODULE=/설치경로/playwright/index.mjs node frontend/test/browser-smoke.mjs
  ```

[API 매핑과 검증 기록](docs/integration.md) · [디자인 시스템 및 UI 가이드](docs/design.md)

## 화면 버전

- [마이청약 홈](http://localhost:24173/)이 기본 화면입니다. 기존 [프로토타입 레이아웃 주소](http://localhost:24173/prototype-layout)도 동일한 화면을 엽니다. `#explore`, `#calendar`, `#notice/1024` 같은 바로가기를 두 주소에서 사용할 수 있습니다.
- 초기 비교 화면은 [첫 통합 화면](http://localhost:24173/first-integration)에서 열 수 있습니다.

두 버전은 같은 API 요청, 데이터 출처 표시, 검증 모드와 운영 차단 정책을 사용합니다. [레이아웃과 지도 출처](docs/design.md#프로토타입-레이아웃-버전)

### 네이버지도 연결

네이버 클라우드 **Maps** 애플리케이션에서 **Web Dynamic Map**과 **Geocoding**을 선택하고 Web 서비스 URL에 `http://localhost`를 등록합니다. Tailscale처럼 다른 호스트를 통해 접속하면 해당 서비스 주소도 등록합니다. 포트와 경로를 제외한 호스트 주소를 입력합니다. 발급받은 브라우저용 Client ID를 지정해 실행합니다. [네이버 지도 서비스 URL 안내](https://guide.ncloud-docs.com/docs/en/application-maps-troubleshoot) · [Geocoder 공식 가이드](https://navermaps.github.io/maps.js.ncp/docs/tutorial-Geocoder-Geocoding.html)

```sh
NAVER_MAPS_WEB_CLIENT_ID=발급받은_Client_ID npm --prefix frontend run dev
```

마이청약 공고 탐색에서 실제 지도를 확대·이동할 수 있습니다. Client ID가 없거나 인증·로드에 실패하면 참고 지도 배경을 표시합니다. 실제 공고 상세에서는 백엔드의 `noticeAddress`로 네이버 Geocoder를 호출해 일치하는 주소의 좌표에 핀을 표시합니다. 주소를 확인할 수 없으면 공고 주소와 네이버지도 검색 링크를 가능한 범위에서 제공합니다. SDK에는 브라우저용 Client ID만 전달합니다.

Node 개발 프록시는 로컬 HTTP에서 사용할 네이버 지도 호스트를 허용합니다. Spring Boot에서는 HTTPS로 제공하고, 같은 환경 변수에 Client ID를 지정한 뒤 서비스 주소를 Maps 애플리케이션에 등록하세요. 키 없이 실행하면 참고 지도와 주소를 표시합니다.
