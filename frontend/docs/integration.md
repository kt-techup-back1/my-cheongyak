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
| 지도 | 공고 상세의 `noticeAddress` → 네이버 Geocoder 좌표 → 공고 핀 | 상세의 주소 핀 연동. 백엔드 지도 핀 API(#193)는 미연동 |
| 주변 시설 | `GET /announcements/{id}/complexes/{complexId}/facilities` · `status`, `items`; `GET …/facilities/{facilityId}/walking-route` · `evaluationState` | 표본에는 단지 좌표와 시설이 없어 위치 미확인(`NEEDS_REVIEW`)만 자동 확인. 목록은 가상 시설로 수동 확인. 도보 시간은 누른 시설만 조회하며, 카카오 키가 없는 환경의 `ROUTE_FAILED`까지 확인. 지도 위 시설 핀은 미연동 |
| 일정 | `GET /api/v1/announcements/calendar` | 가상 달력, 날짜 선택 및 일정 종류 필터. 후보·즐겨찾기 범위 미연동 |
| 필요 자금 | `POST /api/v1/announcements/{id}/housing-models/{modelId}/finance` | 예시 가격·보증금·월 임대료 표시. 대출과 자금 계산 미연동 |
| 가입·로그인 | `POST /auth/signup`, `/auth/login`, `/auth/logout`, `/auth/reissue` | 가입·로그인·로그아웃과 새로고침 뒤 복원 확인. 카카오(#180)·탈퇴(#182)는 미연동 |
| 메일 링크 | `/#verify-email/{token}`, `/#reset-password/{token}` → 이메일 확인·비밀번호 재설정 API | 요청과 쓸 수 없는 토큰 안내를 확인. 정상 토큰은 Fake 발송기에서 꺼낼 수 없어 Mock으로만 확인 |
| 프로필·선호 | `GET·PUT /members/me/profile`, `POST /members/me/profile/import-draft`, `GET·PUT /members/me/preferences` | 항목별 수정, 가족, 비회원 답변 이관, 분석의 질문 연결 확인. 저장은 읽은 `revision`으로 전체를 교체 |
| 관심 공고 | `GET /interests`, `PUT·DELETE /interests/{announcementId}` | 상세의 즐겨찾기·신청 기록과 `/saved` 목록 확인. 목록 응답에 공고명이 없어 공고마다 상세를 조회 |
| 대시보드·알림 | `/dashboard`, `/notifications` | 준비 상태 안내(#194·#187) |
| 청약 신청 안내 | 정적 콘텐츠(신청 순서, 공식 접수처, LH 서류 예시, 용어), 공고 상세의 `officialUrl` | 기본 안내 제공. 별도 안내 API는 없음(2026-12-15 제거). 서류는 공고문이 기준이라고 표시 |

검증 패널의 진행률 분모는 코드에 등록한 화면별 작업입니다. 전체 OpenAPI 엔드포인트 수를 뜻하지 않습니다. 운영에서 검증 모듈이 노출되지 않는지 별도 포트에서 확인했습니다.

개발 모드에서 **API 검증**을 켜면 현재 화면의 동작과 선택한 동작의 결과가 표시됩니다. 공고 상세 조회나 저장 답변 복원을 실행하면 해당 API가 자동으로 선택됩니다. **응답이 반영되는 화면**의 항목을 누르면 대응 영역을 강조합니다. 예를 들어 `noticeAddress`는 공고 주소로, `schedules`는 모집 일정으로 연결됩니다. 비회원 답변의 요청·응답 본문은 숨깁니다. 조회는 패널에서 다시 실행할 수 있으며 저장은 서비스 모드에서 실행합니다.

## 아직 필요한 작업

공고 탐색은 두 가지로 조회합니다.

- **회원·답변이 있는 비회원**: `searchRecommendations`로 전체 공고에서 탭·지역·공급 방식·검색어·페이지를 조회합니다. 상태·보류 이유·확인 안내는 응답 값을 그대로 표시합니다. 공급 방식은 하나만 고를 수 있고 순서는 서버가 정합니다(계약에 정렬 조건이 없음). 시·도 이름만 검색하면 지역 조건으로 바꿔 보냅니다. `districtCode`는 501이므로 보내지 않습니다.
- **답변이 없는 방문자**: 공개 목록을 유지합니다. 시·도(`SEOUL`/`GYEONGGI`)는 서버에서 조회하고, 공고명·공급 방식·이름순은 지금 보는 페이지에만 적용합니다. 추천 API가 닫힌 환경(403)에서도 이 목록과 이유를 보여줍니다.

추천은 1분 20회로 제한됩니다. 검색어는 입력을 멈춘 뒤 한 번 보내고, 429는 `Retry-After` 동안 다시 조회를 막으며 자동으로 재시도하지 않습니다. 생활시설 거리는 데이터(#257)가 없어 확인 전으로 표시합니다.

일정, 지도 핀, 자금 계산, 가점, 카카오 로그인, 탈퇴, 대시보드, 알림은 백엔드 구현 뒤 연결합니다.

## 전체 MVP 화면 연동 계획

`evaluationBasis`는 기준일 구분, `scoreCompleteness`는 점수 산정 범위, `status`는 처리 결과입니다. `CONFIRMED`나 `MET`만 보고 “확인됨” 배지를 붙이지 않습니다. 추정 그룹이 없다는 사실만으로 미확인 조건까지 확인된 것으로 표시할 수 없습니다. 추정으로 산정된 총점은 “현재 정보 기준 가점”으로 표시합니다.

D3 가족 판정 화면 검증은 #199가 기본 프로필 화면과 가족 최소 질문(보안 §6-1)을 함께 구현합니다. #204는 #199 완료 뒤 정밀 판정용 질문을 추가합니다. 가상 프로필로 입력 → 재분석 → 수정·삭제 후 재분석을 확인합니다. UI 연결 전에는 API·Fixture로 백엔드를 검증하고, 입력이 빠진 가족 조건은 추가 정보 필요로 표시합니다. (2026-12-15)

API 요청·응답과 오류 코드는 [전체 MVP OpenAPI](../../산출물/02_설계문서/openapi.yaml)가 원본입니다. 화면과 서버가 무엇을 맡는지는 [아키텍처 "프론트엔드·백엔드 책임 경계"](../../산출물/02_설계문서/05_시스템아키텍처_기술스택.md#프론트엔드백엔드-책임-경계-2026-12-15-추가-결정)를 따릅니다. 이 절은 화면 작업의 범위·순서·완료 기준만 적습니다.

**기술 스택 상태** · #197에서 화면을 React·TypeScript·Vite(`frontend/src`)로 옮겼습니다([React 화면](#react-화면-197)). `./gradlew bootRun`과 `bootJar`가 이 화면을 빌드해 Spring Boot로 제공합니다([빌드와 배포](../README.md#빌드와-배포), [기능 정의서 3-6](../../산출물/02_설계문서/04_MVP_기능정의서.md#3-6-화면-제공-범위-2026-12-15-추가-결정), [아키텍처 4절](../../산출물/02_설계문서/05_시스템아키텍처_기술스택.md#프론트엔드-기술-스택-2026-12-15-추가-결정)). 화면 작업은 김한욱이 전담하고, 백엔드 기능 구현의 선행 조건이 아닙니다. 신규 화면은 React로 만듭니다.

**실제 API와 Mock 구분** · 화면 완료는 실제 Spring Boot 응답으로 확인한 결과만 인정합니다. Mock 화면 검증은 디자인·상태 확인용이며 API 연동 완료로 세지 않습니다. 실제 API 모드에서 501은 "미구현"으로 안내해, 팀원이 자기 API 구현 상태를 화면에서 바로 알 수 있게 합니다.

| 화면 작업 | 관련 operation | 선행 백엔드 이슈 | 완료 기준 |
| --- | --- | --- | --- |
| 이메일 가입·로그인·로그아웃 | `signUp`·`login`·`reissue`·`logout` | #81 | 가입 화면에서 인앱·이메일 알림을 각각 직접 고르고(기본 선택 없음), 401·409·429 안내가 보임 |
| 이메일 확인·비밀번호 재설정 | `requestEmailVerification`·`confirmEmailVerification`·`requestPasswordReset`·`confirmPasswordReset` | #181 | 메일 링크의 토큰으로 확인·재설정이 끝나고, 만료·재사용 토큰 오류가 안내됨 |
| 카카오 로그인·가입·연결 | `startKakaoLogin`·`completeKakaoLogin`·`completeKakaoLink` | #180 | 미가입이면 가입 화면으로 이동해 알림을 고른 뒤 `mode=SIGNUP`으로 다시 시작. 콜백이 돌려보낼 화면 경로와 결과 코드는 #180에서 OpenAPI `completeKakaoLogin`의 `Location`에 확정한 뒤 연결. 연결은 비밀번호로 다시 로그인한 직후에만 동의 화면을 보여 주고, 403이면 재인증으로 안내 |
| 회원 탈퇴 | `withdrawMember` | #182 | 재인증 안내 → 확인 → 204 뒤 로그아웃 상태로 이동. 403이면 재인증 화면으로 이동 |
| 프로필·선호 | `getMyProfile`·`replaceMyProfile`·`importGuestDraft`·`getMyPreferences`·`replaceMyPreferences` | #183·#184 | [프로필 질문 정책](../../산출물/02_설계문서/01_서비스기획서.md#프로필-질문-정책-2026-12-15-추가-결정)대로 표시: Q1 **청약 분석 명의**(`applyingWith`)와 Q2 **혼인 상태**(`maritalStatus` 5종)를 독립 구성하고 모든 모순 조합(`SINGLE`/`DIVORCED`/`WIDOWED`+`SPOUSE`/`FIANCE`, `PRE_MARRIED`+`SPOUSE`, `MARRIED`+`FIANCE`) 400 안내. `maritalStatus`가 기혼·혼인 예정이면 `applyingWith=ALONE`이어도 법적 배우자 항목·배우자 청약통장(기혼 `ALONE` 50% 가산용)을 보존. 구버전 화면(`clientSchemaVersion` 생략/1)에서 v2 중첩 세대원·당첨 충돌 409 시 최신 화면 수정 안내; `#199`의 MVP 가족 편집은 `clientSchemaVersion: 2`와 마지막으로 읽은 `revision`으로 전체 교체합니다. 기존 세대원 `memberKey`는 보존하고 신규 세대원 키는 서버 응답을 사용합니다. 명시 삭제에만 null·빈 배열을 사용하고, #204 화면에서 관리하는 기존 확장 값과 참조 키도 재전송에서 보존합니다. 배우자 교체·종료는 해당 시 `spouseResetConfirmed`를 보내고, 확인일은 그룹 전체 확인 때만 갱신합니다. #204는 같은 v2 계약에 정밀 판정용 주택·이력 질문을 추가하며, 해당 편집에서 `homeKey`와 명시적인 `reconfirmationResolution` 및 관련 기준연도를 다룹니다. **가족 정보(`spouse`, `household[]`)는 2026-12-15 결정 D3로 MVP 판정에 쓰며, 입력 단계에서 수집 목적·항목·보유 기간과 "가족에게 입력 사실을 알려 주세요"를 안내합니다. 이름·주민등록번호·연락처 입력란은 두지 않습니다. 실제 사용자 공개 환경 노출은 `03_보안요구사항.md` §6-1 공개 전 조치 후(로컬·테스트·데모는 가상 프로필). 민감정보일 수 있는 태아 수(`unbornChildCount`)는 서버가 수집을 켠 환경(`data-unborn="on"`)에서만 별도 동의를 받고 묻고, 기본값(꺼짐)에서는 노출·수집하지 않음(#376)** |
| 탐색·지도·달력·대시보드 | `searchRecommendations`·`listAnnouncementMapPins`·`getCalendarSummary`·`getCalendarDay`·`getDashboard`·`summarizeEligibility` | #186·#191·#193·#194·#195 | 실제 응답 표시. 맞춤 탐색·상세·대시보드·캘린더·알림 전반에서 **5가지 분석 상태**(`analysisState`)·`evaluationBasis`(`CONFIRMED` vs `PROJECTED_FUTURE` — 상세 `reason=FUTURE_REFERENCE_DATE` 및 복수 `deferralCauses` 일치, `receiptRouteScheduleIds=[]`, 확정 후보 건수 분리)·`candidateBases[].basisStatus`·`noticeLifecycleStatus`를 일관 구분하고 모든 관련 명의·공급·주택형이 확정 `NOT_MET`일 때만 제외. 근거가 있는 부족 요건 개선 안내(`improvementHints`, 미래 자격 미보장) 표시. 현재 정보로 공고일 상태를 가정한 조건(`checks[].assumedCurrentState=true`, 결과 `assumedCurrentStateGroups`)에는 "현재 정보 기준" 표시와 "공고일 이후 바뀐 점이 있으면 프로필에서 날짜와 함께 고쳐 주세요" 안내, 예치금이 추정이면 청약홈 순위확인서 안내를 붙임. 공고일 이후 변동으로 보류된 조건(`unknownCause=CHANGED_AFTER_REFERENCE_DATE`)은 해당 날짜 입력 단계로 안내([06-1 기준 시점](../../산출물/02_설계문서/06-1_청약판정_구현명세.md#법적-판정-기준-시점과-비소급-원칙), 2026-12-15 결정 D1). 추천 카드에서는 근거별 `candidateBases[].assumedCurrentStateGroups`, 가점에서는 `ScoreResult.assumedCurrentStateGroups`로 같은 표시를 적용. 공고별 재확인 질문은 두지 않으며 화면에서 공고일 사실을 다시 계산하지 않음. 잔여세대 공고는 상세의 `recruitmentType=REMAINING`·`remainingSupplyKind`로 무순위 사후·임의공급·불법행위 재공급을 구분해 표시하고 접수 기간이 짧음을 강조(D2) |
| 시설·자금·가점 | `listNearbyFacilities`·`getWalkingRoute`·`estimateFinances`·`analyzeScore` | #188·#190·#191 | 생활환경 **6가지 평가 상태**(`MET`/`NOT_MET`/`LOCATION_UNCONFIRMED`/`ROUTE_FAILED`/`QUOTA_PARTIAL`/`NOT_EVALUATED`)를 구분하고 미평가·실패·읍면동 중심점을 충족/미충족처럼 표시 금지. 가점은 확정 총점(`totalPoints`)과 부분 확인 점수(`partialConfirmedPoints`)를 구분(미입력 0점 합산 금지). 자금은 계약금 분납·중도금 다회차·조건부 시점(`dueConditionText`)·금액/날짜 독립 확인 상태(`paymentSchedule`)와 확인값·가정값·미확인 및 월 단순이자·원리금 상환액 구분 표시. `SERVICE_ORIGIN`·카카오 웹 플랫폼 도메인·Redirect URI는 역할별 독립 설정 |
| 관심 공고·알림 | `/interests*`·`/notifications*` | #185·#187 | 확인 전 이메일 수신 켜기는 허용하되 "확인 후 발송" 안내. 주소 없는 회원의 409 안내. 신규 맞춤 알림(`NEW_MATCH`)은 맞춤 목록 노출과 분리(`NOTICE_RULE_CHECK_NEEDED`/`UNSUPPORTED`/`INELIGIBLE` 미발송), 추정 근거로 발송하는 신규 맞춤 알림은 “현재 정보 기준”과 공고일 사실 확인 안내를 포함하며, 확인된 신청 가능이라고 표현하지 않음. 정정공고 알림은 확인된 변경 분류(`changeCategories` 5종)·요약(`changeSummary`)을 표시하고 미확인 변경은 추정 문구 금지 |
| 공통 오류 | 전체 | #178(공통 오류 코드) | 429는 `Retry-After`를 읽어 다시 시도 가능한 시각을 안내하고 자동 재시도를 반복하지 않음. 401은 재발급 한 번 뒤 로그인 화면으로 이동. 501은 미구현 안내 |
| 공통 신청 안내 | `getAnnouncement`(일정·공급 유형·`officialUrl`) | 없음 | 신청 방법·용어·기본 서류는 정적 콘텐츠, 공고별 값은 상세 응답에서 표시 |

**제외 범위** · 다크 모드는 제공하지 않습니다(현재도 `color-scheme: light`만 사용). 화면 전용 상태(진행 단계, 마지막 탭)는 서버에 저장하지 않고 브라우저에 둡니다. 서버가 판단할 자격·집계를 화면에서 다시 계산하지 않습니다.

**연동 검증 순서**

1. 계약 확인 · 화면 작업 전 해당 operation이 `notImplemented` 목록에서 빠졌는지 확인하고, 실제 응답을 OpenAPI와 대조합니다(`python3 .github/scripts/lint-openapi.py`, 개발 Swagger).
2. 단위·컴포넌트 · `npm --prefix frontend run check`(Vitest·React Testing Library)로 API 오류 처리(401·403·409·429·501)와 주요 상호작용을 확인합니다.
3. 시나리오 · Playwright로 테스트용 DB의 실제 Spring Boot에 연결해 가입 → 프로필 입력 → 탐색 → 관심 등록 → 알림 확인 → 탈퇴 흐름, 320·390·768·1440px 넘침, 키보드 이동, axe-core 접근성을 확인합니다. 기준선 시나리오는 `frontend/tests/server`에 있습니다. 공용 DB에서는 실행하지 않습니다.
4. 통합 빌드 · `./gradlew clean check assemble`과 `docker build`로 화면과 API가 한 JAR·이미지에 담기는지, JAR의 화면이 현재 소스로 만든 것인지 확인합니다. 빌드·보안 파일 변경은 화면 전환과 다른 PR에서 코드 소유자 승인을 받습니다.
5. 성능·PWA · Lighthouse와 실제 기기 크기 확인, PWA 설치·업데이트·캐시 무효화·로그아웃 뒤 개인 응답 미캐시를 확인합니다. 품질 기준은 [코드 안전장치 계획 9절](../../docs/POST_MIDTERM_CODE_SAFETY.md#9-프론트엔드-안전장치와-감사-2026-12-15-추가-결정)입니다.

## React 화면 (#197)

화면을 고르는 주소가 해시에서 일반 주소로 바뀌었습니다. 예전 주소로 열면 새 주소로 바꿉니다.

| 새 주소 | 예전 주소 | 화면 |
| --- | --- | --- |
| `/` | `#home` | 홈 |
| `/explore` | `#explore`, `/first-integration` | 공고 탐색 |
| `/calendar` | `#calendar` | 청약 일정 |
| `/notice/{공고}` | `#notice/{공고}` | 공고 상세 |
| `/example/{예시}` | `#example/{예시}` | 예시 공고 상세 |
| `/analysis/{공고}/{공급}/{주택형}` | `#analysis/…` | 자격 분석. 뒤쪽 값은 생략 가능 |
| `/profile`, `/profile/restore` | `#profile`, `#profile/restore` | 비회원 답변 입력, 이어보기 |
| `/profile/details` | 없음 | 비회원의 추가 정보(선택) 목록. 회원에게는 내 청약 정보를 보여 줌 |
| `/profile/edit/{항목}`, `/profile/import` | 없음 | 회원·비회원의 항목별 수정(선호는 회원만), 비회원 답변 가져오기. `?question=`은 해당 질문으로 이동 |
| `/account`, `/account/password`, `/signup` | `#account`, `#signup` | 로그인·내 계정, 재설정 메일 요청, 가입 |
| `/saved` | `#saved` | 관심 공고. `?view=applications`는 신청 기록, `?page=`는 쪽 번호 |
| `/guide`, `/dashboard` | 같은 이름의 해시 | 신청 안내, 내 청약 준비 |
| `/privacy` | 없음 | 개인정보 처리방침. 입력하던 답변을 잃지 않도록 링크는 새 창으로 엶. 문의 이메일과 시행일은 `shared/config/privacy.ts`에서 관리 |

- 해시 주소는 `/`, `/prototype-layout`, `/first-integration`에서, 위 표의 이름만 바꿉니다. 메일 링크(`/#reset-password/{token}`, `/#verify-email/{token}`)는 토큰이 서버 기록에 남지 않도록 주소를 그대로 두고 화면이 해시를 직접 읽습니다. 초기 비교 화면(`/first-integration`)은 탐색 화면과 겹쳐 따로 옮기지 않았습니다.
- 서버의 401은 로그인한 요청에서만 토큰을 한 번 재발급하고 원래 요청을 한 번 다시 보냅니다. 토큰은 메모리에만 둡니다. 브라우저에는 로그인한 적이 있다는 표시만 남겨 새로고침 때 재발급을 요청합니다.
- 429는 `Retry-After`의 초를 안내하고 자동으로 다시 보내지 않습니다. 501은 미구현으로, 응답을 받지 못하면 연결 문제로 안내합니다. 화면을 그리다 실패하면 메뉴를 남기고 새로고침을 안내합니다. 전환 전 화면과 달리 공고 목록의 501도 예시 공고로 바꾸지 않습니다.
- `index.html`의 `data-inspection`, `data-draft`, `data-email`, `data-sign-in`, `data-unborn`, `data-family`, `data-kakao-maps-js-key`는 서버가 문자열로 바꾸는 속성입니다. 빌드 뒤에도 남아 있는지 `run build`가 확인합니다. `data-email="on"`(`my-cheongyak.auth.email-enabled=true`)일 때만 확인·재설정 메일을 요청하는 버튼과 링크를 보여 줍니다. 메일 링크를 여는 화면은 설정과 관계없이 남습니다. `data-sign-in="on"`(`my-cheongyak.auth.sign-in-enabled=true`)일 때만 로그인·가입 링크와 회원 기능을 보여 줍니다. 꺼져 있으면 로그인·가입·회원 전용 주소는 아직 열지 않은 기능이라고 안내하고, 남아 있는 로그인 표시로 재발급을 요청하지 않습니다. `data-unborn="on"`(`my-cheongyak.privacy.sensitive-profile-collection-enabled=true`)일 때만 태아 수의 별도 동의와 입력란을 보여 줍니다. 꺼져 있으면 화면은 태아 수를 보내지 않습니다. `data-family="on"`(`my-cheongyak.privacy.family-profile-collection-enabled=true`)일 때만 비회원에게 가구·배우자·주택 정보를 묻습니다. 꺼져 있으면 비회원 화면은 그 값을 빼고 저장합니다.

## 검증 결과

이 아래의 절은 전환 전 화면의 기록입니다.


아래는 `001a935` 당시의 기록입니다.

- Node 테스트 3건 통과. Playwright와 Chrome에서 검색·지도 상세 이동, 공고 200·404 화면, 비회원 초안 저장·새로고침 후 복원, 검증 모드 전환 후 검색·입력 유지, 키보드 본문 건너뛰기를 확인했습니다.
- 브라우저에서 390·768·1440px 가로 넘침이 없었고 모바일 다크 테마를 확인했습니다. 기본 글자·버튼 조합의 대비는 라이트 6.41:1 이상, 다크 8.34:1 이상입니다. axe-core와 Lighthouse 전체 감사, 정적 타입 검사는 이번 검증에 포함하지 않았습니다.
- 기본 실행 및 운영 환경의 검증 스크립트 차단과 외부 Origin 저장 요청 거부를 확인했습니다.
- 백엔드 `./gradlew test`는 통과했습니다. 두 차례의 `./gradlew check assemble` 실행에서 `DatabaseOutageErrorLogTest`의 기대 HTTP 500에 실제 200이 반환됐습니다. 동일 테스트를 단독으로 다시 실행했을 때 통과했습니다.

## 자격 분석 화면 (#150)

- 화면 주소는 `#analysis/{공고}/{공급}/{주택형}`(새 화면은 `/analysis/…`)입니다. 주소에 공급이 있으면 들어올 때 다시 분석하므로, 답변을 고치고 돌아오거나 새로고침해도 최신 결과가 보입니다. 주택형 부분이 없으면 "선택 안 함"입니다.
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

`/prototype-layout`과 현행 탐색·공고 상세 화면은 카카오맵 웹 SDK(`KAKAO_MAPS_JS_KEY`, `libraries=services`, `autoload=false`)를 사용합니다. 실제 공고 탐색과 상세에서는 정규화한 원문 주소를 카카오 `Geocoder.addressSearch`(`AnalyzeType.EXACT`)에 전달하고, 지번·건물번호가 없는 블록·동 주소 공고에 한해 `Places.keywordSearch` 결과를 도로명/지번·행정구역·단지명 기준으로 검증합니다. 여러 위치가 일치하거나 정확한 주소를 찾지 못하면 핀 없이 카카오맵 주소 검색 링크를 제공합니다. 예시 상세는 기존 시설 아이콘과 예시 위치도를 사용합니다. [카카오맵 웹 SDK 문서](https://apis.map.kakao.com/web/documentation/)

### 백엔드 좌표 전환

- [`resolveNoticeLocation` / `resolveNoticeLocationWithPlaces`](../src/shared/maps/notice-location.ts)은 현재 공고·단지 주소를 화면 표시용으로만 일시 조회해 OpenAPI의 `Point`와 같은 숫자형 `{ latitude, longitude }` 또는 위치를 확인할 수 없을 때 `null`을 반환합니다. 카카오 정책에 따라 좌표는 재사용 캐시나 브라우저 저장소에 보관하지 않으며, 조회 실패는 오류로 전달합니다.
- 백엔드의 상세 좌표 계약(#256)이 확정되면 [공고 상세의 지도 호출](../src/features/notice/NoticeLocation.tsx)과 탐색 지도에서 확정된 좌표를 반환하도록 교체합니다. 별도 조회가 필요하면 기존 [API 등록 정보](../src/shared/api/endpoints.ts)에 실제 경로를 등록하고 같은 `AbortSignal`을 넘깁니다. 좌표가 없거나 API가 실패하면 핀이 없는 상태와 안내를 유지합니다.
- [지도 렌더러](../src/shared/maps/kakao-map.ts)는 받은 좌표로 지도 중심과 마커·오버레이를 그립니다. 임시 주소 변환을 제거할 때 SDK의 `services` 라이브러리 의존과 [미리보기 서버](../config/server-page.ts)·서버 보안 헤더의 관련 연결 허용 설정도 정리합니다.
- 주변 시설은 [단지별 시설 API 계약](../../산출물/02_설계문서/openapi.yaml)을 연결합니다. 동일한 공고·단지의 `items[].point`를 지도에 표시하고, 아이콘 클릭은 해당 핀을 강조하는 데 사용합니다.
