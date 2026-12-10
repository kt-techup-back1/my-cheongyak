# 화면별 API 매핑과 검증

코드 기준은 `001a935`이며 [첫 통합 OpenAPI](../../산출물/02_설계문서/openapi-first-integration.yaml)와 실제 격리 로컬 백엔드의 HTTP 응답을 대조했습니다.

| 화면 | API와 화면에 사용한 필드 | 현황 |
| --- | --- | --- |
| 공고 상세 | `GET /api/v1/announcements/{id}` · `title`, `noticeAddress`, `officialUrl`, `cancellationNoticeUrl`, `sourceStatus`, `schedules`, `supplies`, `complexes[].housingModels`, `unassignedHousingModels`, `missingFields` | 1024에서 200, 없는 ID에서 404 |
| 내 청약 정보 | `POST /api/v1/guest/draft` · `birthDate`, `residence.current.sidoCode`, `subscriptionAccount` | 저장 201, 교차 출처 거부 403 |
| 내 청약 정보 복원 | `GET /api/v1/guest/draft` · `answers`, `expiresAt` | 동일 브라우저 쿠키 복원 200, 쿠키 없이 404 |
| 임시 답변 수정·삭제 | `PUT/DELETE /api/v1/guest/draft` | 둘 다 501. 관련 버튼 미제공 |
| 공고 목록 | `GET /api/v1/announcements` · 예정 필드 `items`, `totalElements` | 501. 필터가 작동하는 가상 공고 목록 |
| 자격 분석 | `POST /api/v1/announcements/{id}/supplies/{supplyId}/eligibility` | 저장된 테스트 답변을 사용한 호출에서 501. 정적 결과 화면 예시 |
| 지도·시설 | `GET /api/v1/announcements/map`, `GET /api/v1/announcements/{id}/complexes/{complexId}/facilities` | 가상 위치도와 시설 시간. 실제 지도, 경로 및 영역 검색 미연동 |
| 일정 | `GET /api/v1/announcements/calendar` | 가상 달력, 날짜 선택 및 일정 종류 필터. 후보·즐겨찾기 범위 미연동 |
| 필요 자금 | `POST /api/v1/announcements/{id}/housing-models/{modelId}/finance` | 예시 가격·보증금·월 임대료 표시. 대출과 자금 계산 미연동 |
| 회원·개인 화면 | `/auth/*`, `/members/me/*`, `/dashboard`, `/interests`, `/notifications` | 준비 상태 안내. 인증·개인화·상태 변경 미연동 |
| 청약 신청 안내 | 정적 기본 절차, 공고 상세의 `officialUrl` | 기본 안내 제공. 공고별 별도 안내 API 미연동 |

검증 패널의 진행률 분모는 코드에 등록한 화면별 작업입니다. 전체 OpenAPI 엔드포인트 수를 뜻하지 않습니다. 운영에서 검증 모듈이 노출되지 않는지 별도 포트에서 확인했습니다.

## 아직 필요한 작업

백엔드 담당 이슈가 완료되면 실제 공고 목록부터 연결합니다. 프로필의 조건부 질문과 요약, 실제 일정과 시설 지도, 공급·주택형별 실제 분석과 자금 계산, 인증·관심 공고·알림 검증이 남아 있습니다. 배포 환경과 운영용 API 게이트웨이는 별도 합의가 필요합니다.

## 검증 결과

- Node 테스트 3건 통과. Playwright와 Chrome에서 검색·지도 상세 이동, 공고 200·404 화면, 비회원 초안 저장·새로고침 후 복원, 검증 모드 전환 후 검색·입력 유지, 키보드 본문 건너뛰기를 확인했습니다.
- 브라우저에서 390·768·1440px 가로 넘침이 없었고 모바일 다크 테마를 확인했습니다. 기본 글자·버튼 조합의 대비는 라이트 6.41:1 이상, 다크 8.34:1 이상입니다. axe-core와 Lighthouse 전체 감사, 정적 타입 검사는 이번 검증에 포함하지 않았습니다.
- 기본 실행 및 운영 환경의 검증 스크립트 차단과 외부 Origin 저장 요청 거부를 확인했습니다.
- 백엔드 `./gradlew test`는 통과했습니다. 두 차례의 `./gradlew check assemble` 실행에서 `DatabaseOutageErrorLogTest`의 기대 HTTP 500에 실제 200이 반환됐습니다. 동일 테스트를 단독으로 다시 실행했을 때 통과했습니다.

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

`/prototype-layout`은 첫 통합 화면과 API 계약을 공유합니다. 지도와 목록은 예시 데이터, 후보·제외 및 즐겨찾기는 연동 준비 상태로 표시합니다. 공고 번호로 실제 상세를 조회할 때 발생한 오류는 해당 화면에 표시합니다.

Chrome에서 기존 화면과 프로토타입 레이아웃 화면을 함께 검증했습니다. 지도·목록 배치와 모바일 전환, 공고 유형 필터, 실제 공고 상세 200과 패널의 상태 코드 표시, 단계형 임시 입력과 저장 201·복원, 모드 전환 시 입력 유지, 320·390·768·1440px 가로 넘침, 모션 감소 설정을 확인했습니다. 운영 설정의 두 번째 화면에서도 검증 모듈은 404를 반환합니다.
