# 화면별 API 매핑과 검증

아래 매핑은 `develop` 3466fe9(#147 병합) 위의 화면 연결(#150) 기준이며 [첫 통합 OpenAPI](../../산출물/02_설계문서/openapi-first-integration.yaml)와 실제 격리 로컬 백엔드의 HTTP 응답을 대조했습니다.

| 화면 | API와 화면에 사용한 필드 | 현황 |
| --- | --- | --- |
| 공고 상세 | `GET /api/v1/announcements/{id}` · `title`, `noticeAddress`, `officialUrl`, `cancellationNoticeUrl`, `sourceStatus`, `schedules`, `supplies`, `complexes[].housingModels`, `unassignedHousingModels`, `missingFields` | 1024에서 200, 없는 ID에서 404 |
| 내 청약 정보 | `POST /api/v1/guest/draft` · `birthDate`, `residence.current.sidoCode`, `residence.continuousSince`(SIDO), `residence.overseasStayExceeded`, `subscriptionAccount` | 저장 201, 교차 출처 거부 403 |
| 내 청약 정보 복원 | `GET /api/v1/guest/draft` · `answers`, `expiresAt` | 동일 브라우저 쿠키 복원 200, 쿠키 없이 404 |
| 임시 답변 수정 | `PUT /api/v1/guest/draft` · 화면의 답변 전체를 교체 | 저장한 답변이 있으면 200. 만료 시각은 유지 |
| 임시 답변 삭제 | `DELETE /api/v1/guest/draft` · 저장한 답변과 브라우저 쿠키 삭제 | 204(이미 없어도 204). 폼 초기화 및 삭제 안내 표시 |
| 공고 목록 | `GET /api/v1/announcements?region=&page=0&size=20` · `items`, `page`, `size`, `totalElements` | 200. 시·도(`SEOUL`/`GYEONGGI`)는 서버 쿼리로 조회하고, 빈 목록과 실패는 별도 상태로 처리 |
| 자격 분석 | `POST /api/v1/announcements/{id}/supplies/{supplyId}/eligibility?housingModelId=` · `status`, `reason`, `referenceDate`, `priorityGroup`, `checks`, `officialUrl` | 200. 답변 없음·만료와 공급·주택형 없음은 404. 개발 프로필에서만 제공 |
| 지도·시설 | 공고 상세의 `noticeAddress` → 네이버 Geocoder 좌표 → 공고 핀 | 상세의 주소 핀 연동. 백엔드 공고 좌표·시설 API와 도보 경로 미연동 |
| 일정 | `GET /api/v1/announcements/calendar` | 가상 달력, 날짜 선택 및 일정 종류 필터. 후보·즐겨찾기 범위 미연동 |
| 필요 자금 | `POST /api/v1/announcements/{id}/housing-models/{modelId}/finance` | 예시 가격·보증금·월 임대료 표시. 대출과 자금 계산 미연동 |
| 회원·개인 화면 | `/auth/*`, `/members/me/*`, `/dashboard`, `/interests`, `/notifications` | 준비 상태 안내. 인증·개인화·상태 변경 미연동 |
| 청약 신청 안내 | 정적 기본 절차, 공고 상세의 `officialUrl` | 기본 안내 제공. 공고별 별도 안내 API 미연동 |

검증 패널의 진행률 분모는 코드에 등록한 화면별 작업입니다. 전체 OpenAPI 엔드포인트 수를 뜻하지 않습니다. 운영에서 검증 모듈이 노출되지 않는지 별도 포트에서 확인했습니다.

개발 모드에서 **API 검증**을 켜면 현재 화면의 동작과 선택한 동작의 결과가 표시됩니다. 공고 상세 조회나 저장 답변 복원을 실행하면 해당 API가 자동으로 선택됩니다. **응답이 반영되는 화면**의 항목을 누르면 대응 영역을 강조합니다. 예를 들어 `noticeAddress`는 공고 주소로, `schedules`는 모집 일정으로 연결됩니다. 비회원 답변의 요청·응답 본문은 숨깁니다. 조회는 패널에서 다시 실행할 수 있으며 저장은 서비스 모드에서 실행합니다.

## 아직 필요한 작업

공고 목록은 시·도(`SEOUL`/`GYEONGGI`)를 서버에서 조회해 페이지 단위로 표시하고, 각 페이지에서 공고명·공급 방식으로 필터링합니다. 일정, 시설 지도, 자금 계산, 후보·제외 분류, 인증·관심 공고·알림은 기능별 API 연결이 필요합니다.

## 검증 결과

아래는 `001a935` 당시의 기록입니다.

- Node 테스트 3건 통과. Playwright와 Chrome에서 검색·지도 상세 이동, 공고 200·404 화면, 비회원 초안 저장·새로고침 후 복원, 검증 모드 전환 후 검색·입력 유지, 키보드 본문 건너뛰기를 확인했습니다.
- 브라우저에서 390·768·1440px 가로 넘침이 없었고 모바일 다크 테마를 확인했습니다. 기본 글자·버튼 조합의 대비는 라이트 6.41:1 이상, 다크 8.34:1 이상입니다. axe-core와 Lighthouse 전체 감사, 정적 타입 검사는 이번 검증에 포함하지 않았습니다.
- 기본 실행 및 운영 환경의 검증 스크립트 차단과 외부 Origin 저장 요청 거부를 확인했습니다.
- 백엔드 `./gradlew test`는 통과했습니다. 두 차례의 `./gradlew check assemble` 실행에서 `DatabaseOutageErrorLogTest`의 기대 HTTP 500에 실제 200이 반환됐습니다. 동일 테스트를 단독으로 다시 실행했을 때 통과했습니다.

## 자격 분석 화면 (#150)

- 화면 주소는 `#analysis/{공고}/{공급}/{주택형}`입니다. 주소에 공급이 있으면 들어올 때 다시 분석하므로, 답변을 고치고 돌아오거나 새로고침해도 최신 결과가 보입니다. 주택형 부분이 없으면 "선택 안 함"입니다.
- 초안을 열지 않는 환경(`demo`·운영)은 `data-draft="off"`이며 분석 화면과 공고 상세에서 개인 API를 호출하지 않습니다.
- `frontend/test/browser-smoke.mjs`가 답변 없음 → 저장 → 분석 → 수정(PUT) → 재분석, 주택형 미선택, 미지원 공급, 320·390px 가로 넘침, 초안 차단 환경을 확인합니다. 공급 없음(404)은 응답을 흉내 내어 확인합니다.

## 첫 화면 비교

동일 머신의 격리 Chrome에서 1440×1000, 라이트 테마, 로컬 HTTP, 매 탐색 새 컨텍스트로 각 5회 실행했습니다. 신규 앱은 기본 서비스 모드로 측정했습니다.

| 지표 | 기존 HTML | 신규 화면 |
| --- | ---: | ---: |
| DOMContentLoaded 중앙값 | 49 ms | 19 ms |
| 첫 화면 DOM 요소 수 | 816 | 155 |
| 첫 화면 HTTP 리소스 본문 합계 중앙값 | 2,929,705 B | 40,841 B |

두 화면의 기능 범위와 포함 이미지가 다릅니다. 첫 화면 로컬 측정이며 실제 운영 성능으로 일반화할 수 없습니다.

[기존 PC 화면](screenshots/prototype-desktop.webp) · [신규 PC 화면](screenshots/frontend-desktop.webp) · [신규 모바일 다크 화면](screenshots/frontend-mobile-dark.webp)

## 요구사항 점검

| 프롬프트 범위 | 상태 | 이번 작업 |
| --- | --- | --- |
| 1~2. 독립 앱과 프로토타입 보존 | 부분 완료 | 별도 로컬 브랜치에서 독립 실행 경로 구현. 저장한 프롬프트와 기존 HTML 보존 |
| 3. API 매핑 | 부분 완료 | 구현된 3개 작업의 실제 요청 확인. 나머지는 예시 또는 준비 상태 |
| 4~5. 디자인과 도구 | 부분 완료 | 초록 브랜드, 토큰, 반응형, 다크 모드, 시각 캡처, 모션 감소. 별도 디자인 시안 비교 및 전체 접근성 감사 미수행 |
| 6. 서비스와 API 검증 모드 | 부분 완료 | 전환, 실제 관측, 개인정보 가림, 조회 재실행, 운영 차단 확인. 변경 작업 재실행과 계약 전체 유효성 검증 미포함 |
| 7~9. 기술 품질과 안전 | 부분 완료 | 동일 출처 프록시, API와 예시 분리, 백엔드·CI 동작 유지. 운영 HTTPS·호스팅, 전체 계약 타입 검증 미구현 |
| 10. 검증과 개선 | 부분 완료 | 브라우저 스모크와 단위 검사, 전후 첫 화면 측정. 전체 백엔드 통합 검사에 실패 항목 있음 |
| 11. 산출물과 PR | 부분 완료 | 코드, 테스트, 매핑·운영 문서, 화면 캡처, 로컬 커밋. 공개 저장소 이슈 연결 및 PR 대기 |

## 프로토타입 레이아웃 화면 검증

`/`와 `/prototype-layout`은 동일한 마이청약 화면을 엽니다. 공고 목록이 미구현 상태이면 예시 목록과 위치도를 사용합니다. 실제 목록을 받으면 백엔드 좌표 계약이 준비될 때까지 가상 핀을 함께 표시하지 않습니다. 공고 번호로 실제 상세를 조회할 때 발생한 오류는 해당 화면에 표시합니다.

Chrome에서 기존 화면과 프로토타입 레이아웃 화면을 함께 검증했습니다. 지도·목록 배치와 모바일 전환, 공고 유형 필터, 실제 공고 상세 200과 패널의 상태 코드 표시, 단계형 임시 입력과 저장 201·복원, 모드 전환 시 입력 유지, 320·390·768·1440px 가로 넘침, 모션 감소 설정을 확인했습니다. 운영 설정의 두 번째 화면에서도 검증 모듈은 404를 반환합니다.

### 지도 배경과 공고 위치

`/prototype-layout`은 Web Dynamic Map SDK를 사용합니다. 실제 공고 상세에서는 `noticeAddress`를 네이버 Geocoder에 전달합니다. 여러 위치가 일치하거나 정확한 주소를 찾지 못하면 핀 없이 주소 검색 링크를 제공합니다. 해링턴 플레이스 문래(1024)의 지번 주소 응답 200과 PC·모바일의 핀 표시를 확인했습니다. 예시 상세는 기존 시설 아이콘과 예시 위치도를 사용합니다. [Geocoder 공식 가이드](https://navermaps.github.io/maps.js.ncp/docs/tutorial-Geocoder-Geocoding.html)

### 백엔드 좌표 전환

- [`resolveNoticeLocation`](../public/notice-location.js)은 현재 공고 주소를 임시로 변환하고, OpenAPI의 `Point`와 같은 숫자형 `{ latitude, longitude }` 또는 위치를 확인할 수 없을 때 `null`을 반환합니다. 조회 실패는 오류로 전달합니다.
- 백엔드의 상세 좌표 계약이 확정되면 [공고 상세의 지도 호출](../public/app.js)에서 해당 공고와 단지에 맞는 데이터를 전달하고, 위치 조회 모듈에서 확정된 좌표를 반환하도록 교체합니다. 별도 조회가 필요하면 기존 [API 접근 계층](../public/api.js)에 실제 경로를 등록하고 같은 `AbortSignal`을 넘깁니다. 좌표가 없거나 API가 실패하면 핀이 없는 상태와 안내를 유지합니다.
- [지도 렌더러](../public/naver-map.js)는 받은 좌표로 지도 중심과 핀을 그립니다. 임시 변환을 제거할 때 SDK의 `geocoder` 서브모듈과 [프론트 서버](../server.js)의 Geocoding 연결 허용 설정도 정리합니다.
- 주변 시설은 [단지별 시설 API 계약](../../산출물/02_설계문서/openapi.yaml)을 연결합니다. 동일한 공고·단지의 `items[].point`를 지도에 표시하고, 아이콘 클릭은 해당 핀을 강조하는 데 사용합니다.
