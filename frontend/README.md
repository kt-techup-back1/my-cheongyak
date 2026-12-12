# 마이청약 프론트엔드

마이청약 홈에서 지역 검색, 이번 주 일정, 내 청약 준비로 이동합니다. 공고 상세 조회와 비회원 답변 저장·복원은 Spring Boot API를 사용합니다. 공고 탐색은 목록 API의 응답을 사용하고, 현재 백엔드처럼 명시적으로 미구현 응답을 보내면 예시 공고를 표시합니다.

## 로컬 실행

Node.js 24 이상과 기존 백엔드 실행 환경이 필요합니다. 프론트엔드는 별도 패키지 설치와 빌드 과정 없이 실행합니다.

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

격리한 개발·시연 서버를 사용하고 `npm --prefix frontend run dev`로 실행합니다. 상단 **API 검증** 버튼에서 매핑 목록, 요청 경로, 관측한 HTTP 상태·요청 시간과 공개 공고 상세 JSON을 확인할 수 있습니다. 임시 답변 요청과 응답은 패널에 싣지 않습니다. 패널은 페이지를 다시 렌더링하지 않으므로 열고 닫아도 입력값과 검색 조건이 유지됩니다. 조회만 패널에서 재실행할 수 있습니다.

기본 실행은 검증 모드를 끕니다. `NODE_ENV=production`에서는 플래그를 전달해도 검증 스크립트 요청이 404를 반환합니다. 개발 서버는 루프백에만 바인딩합니다. 서비스 배포 구성은 이 작업에 포함되지 않습니다.

## 개발과 테스트

- `public/app.js`는 화면과 사용자 흐름, `public/api.js`는 요청과 화면별 API 등록 정보를 담당합니다.
- `public/data.js`의 가상 공고는 목록 API의 `501 NOT_IMPLEMENTED` 응답 및 아직 연결되지 않은 일정 화면에 사용합니다. 정상적인 빈 목록과 실제 요청 실패는 각 상태를 화면에 표시합니다. 데이터 출처는 모드 전환과 독립적입니다.
- 새 API가 구현되면 계약과 실제 응답을 확인하고, API 등록 정보와 서버 프록시 허용 목록을 갱신합니다. 실제 데이터 화면에서 로딩·실패·빈 응답을 확인하고 예시 ID를 백엔드 ID로 사용하지 않습니다.
- `npm --prefix frontend test`는 API 오류, 미연동 요청 차단 및 초안 개인정보 가림을 확인합니다.
- 기존 Playwright와 Chrome을 이용한 브라우저 검증은 아래처럼 실행합니다. 실제 201 응답을 확인하므로 테스트용 DB에만 실행합니다.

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

로컬 HTTP 미리보기에서는 지도 화면에만 SDK가 사용하는 네이버 HTTP 호스트를 허용합니다. 운영에서는 HTTPS 서비스 주소를 Maps 애플리케이션에 등록하세요.
