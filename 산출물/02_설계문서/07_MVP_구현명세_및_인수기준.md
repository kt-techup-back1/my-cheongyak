# MVP 42개 API 구현과 인수 기준

이 문서는 기능별 작업 순서·검증표의 원본입니다. HTTP 계약은 [OpenAPI](openapi.yaml), 자격 평가 명세는 [06-1](06-1_청약판정_구현명세.md), 스키마는 [ERD](02_ERD_스키마정의서.md), JWT·개인정보 정책은 [보안 요구사항](03_보안요구사항.md)을 따릅니다. 검증 상태는 문서 설계·공식 근거의 상태입니다. V3, 스켈레톤과 실제 후속 업무 코드의 통과 증거는 구현 뒤 기록합니다.

## 1. #178 작업 묶음

1. PR #196의 승인된 설계가 병합되어야 합니다. `2b87476`를 포함한 사용자 변경을 별도 백업한 뒤 최신 develop과의 차이를 확인합니다. #178에서는 기존 7개 엔드포인트의 코드·의미를 보존하고 후속 35개의 실제 Controller·입출력 DTO·인가 상태를 연결합니다. 보호 검증 통과 후 업무 미구현 응답은 기존 설계의 501을 적용합니다. 범위는 [코드 안전장치 8절](../../docs/POST_MIDTERM_CODE_SAFETY.md#8-전체-mvp-스켈레톤의-안전장치와-테스트-2026-12-15-결정-같은-날-추가-결정-반영)입니다.
2. V3와 의존 Repository를 먼저 구성합니다. 새 PostgreSQL에서 빈 DB → V1~V3와 V2가 배포된 DB → V3를 각각 테스트합니다. DB 제약은 위반을 검증하고, 경합 테스트는 실제 별도 세션에서 시작 순서와 커밋 순서를 제어합니다. 기존 `fixtures/s03.json`의 기대값을 함께 실행합니다.
3. 공통 기반은 DTO 검증, 인증 필터 및 DB 세션 확인, 역할 검사, Origin/쿠키/민감 응답 보호, 요청량 제한과 OpenAPI-Controller 대응을 활성 상태로 검증합니다. 각 API의 계약 테스트는 operationId별 표본을 데이터로 주입해 재사용합니다.
4. 각 행에 명시된 업무 인수 사례를 코드화해 담당자에게 제공합니다. D1 ①~⑩을 자격·가점 담당 테스트 입력과 기대 결과에 포함합니다. ⑩은 11/13 공고의 A(현재 보유)와 B(11/20 처분·취득일 미상)로 구성합니다. A가 공고일 보유·예외 미해당이면 확인된 `NOT_MET`, A가 예외·미확인 또는 공고일 후 취득이면 `UNKNOWN/CHANGED_AFTER_REFERENCE_DATE`를 기대하고, 11/13 당일 취득도 확인된 보유에 포함합니다. 전체 주택 수는 별도 조건으로 검증합니다. 업무 코드가 아직 없으면 기대값이 있는 해당 테스트를 이슈 번호와 함께 일시 비활성으로 표시하며, 입력/보안/DB 기반 테스트는 실제 통과시킵니다. 커버리지 기준과 기존 코드 소유자 승인 조건을 유지합니다.
5. 42개 경로 누락·미구현 상태 오류, 타 도메인 의존, 잘못된 인증/역할, SQL 변경·삭제·중복 번호, 비활성 테스트 은폐의 대표 위반을 검출하도록 한 뒤 정상 코드 통과·위반 코드 실패를 기록합니다. 자체 검증 → 별도 독립 감사 → 수정·재검증 순서로 마칩니다.

### 도메인 간 공개 계약 제작과 인수

#178은 42개 operation과 수집·배치의 호출 흐름을 검토해 기능별로 소비자 → 제공자, 호출 목적, 사용 메서드와 담당 이슈를 기록합니다. 공고 조회/적재, 계정·세션, 임시 입력·프로필/선호, 자격·가점, 시설·도보, 추천·대시보드·달력, 관심·알림과 외부 수집의 연결을 확인합니다. 공고 조회의 `AnnouncementQueryService.requireEligibilitySource`·`EligibilitySource`, 임시 입력의 `GuestDraftService.requireActiveAnswers`처럼 기존 공개 계약을 먼저 재사용합니다.

병렬 구현에 필요한 경계는 문서에 그치지 않고 제공자 application의 실제 공개 메서드 또는 좁은 인터페이스, 입력·결과 타입, 호출부나 대표 소비자 계약 테스트까지 만듭니다. 메서드별로 소유권·인증 전제, ID·null·미확인의 의미, 실패 결과, 읽기/쓰기 및 트랜잭션 경계, 미구현 동작을 적습니다. 팀원은 실제 실행 가능한 공통 기반과 Fixture로 자신의 핵심 로직을 구현합니다. 호출자가 필요로 하는 능력이 다르거나 공개 면을 줄일 때 인터페이스를 분리하고, 기존 서비스 메서드로 충분하면 같은 계약을 사용합니다.

인수 시에는 공개 메서드를 통한 정상 호출과 반환값·실패 계약을 테스트합니다. 내부 구현은 필요한 범위에서 접근 제한자로 감추고, Entity·Repository 대신 필요한 사실만 담은 타입을 넘깁니다. 선언한 경계에 맞춰 금지된 직접 호출은 컴파일 또는 ArchUnit, 잘못된 소속 데이터는 검증·DB 제약, 계약과 보호 규칙의 회귀는 기존 테스트와 CI로 확인합니다. 같은 도메인 하위 모듈 우회, 잘못된 방향 또는 순환 호출, 다른 회원 자원 참조, 잘못된 FK·허용되지 않는 상태를 대표 위반으로 삼고 각 방어 수단의 정상 통과와 위반 실패 증거를 기록합니다.

| 소비자 → 제공자 | 공개 계약과 호출 목적 | 트랜잭션·실패 경계 / 개발 이슈 |
| --- | --- | --- |
| 인증 필터 → 계정 | `ActiveMemberSession.findRole(sessionId, memberId)`로 토큰 주체와 현재 회원 역할 확인 | DB 시각으로 세션 절대 만료를 확인합니다. 만료·폐기·타 회원이면 빈 결과와 401. JWT 발급과 회전은 #81·#82 |
| 자격 → 공고 | `AnnouncementQueryService.requireEligibilitySource(announcementId, supplyId, modelId)`로 공식 기준일·revision·모집 유형·공급·주택형·일정 조회 | 읽기 스냅샷 하나에서 같은 공고·공급 소속 확인. 선택 주택형 생략은 null, 소속 불일치 404. #191·#192·#209 |
| 자격·개인화 → 비회원 입력 | `AnalysisIdentityResolver.required/optional(member, cookie)`로 회원·임시 입력·익명 분리 | 유효한 회원 우선. 쿠키가 제출됐으나 유효한 초안이 없으면 기존 404. 자격 분석에 둘 다 없으면 401. #186·#191·#194·#195 |
| 프로필 → 비회원 입력 | `GuestDraftService.requireActiveAnswers(cookie)`로 최초 이관의 임시 답변 확인 | 같은 회원과 완료 키 검사가 먼저. 최초 저장·완료 기록·초안 삭제는 호출자 트랜잭션. #184 |
| 비회원·프로필 → 공통 답변 | `ProfileAnswerValidator.validateGuest/validateMember`, `ProfileCollectionPolicy.requireAllowed` | 같은 가족·민감 수집 설정을 요청과 가져온 답변에 적용. 검증 실패는 400. #183·#184 |
| 수집 어댑터 → 공고 | `AnnouncementImportService.apply(batch)`에 검증된 원천 배치·페이지 증거 전달 | 원천 공고 식별자는 지역별로 정규화. 마이홈은 `notice_no=region`. 배치 처리 실패와 부분 응답을 구분. #189·#209 |
| 자금 → 공고/db | `HousingModelPaymentScheduleRepository.findForCurrentRevision`에서 현재 공식 시간표 읽기 | 같은 도메인만 직접 호출. 공고·주택형과 revision 일치 회차만 반환. 좌표·단지 보강으로 revision이 오르면 구 revision 회차는 재적재 전까지 반환하지 않으며 `UNKNOWN`으로 안내. #188 |

추가 구현에 사용하는 공통 진입점은 다음과 같습니다.

- #191·#192는 `ProfileAnswerReader.findMemberAnswers/requireGuestAnswers`에서 같은 답변 타입을 읽습니다. 회원 조회는 호출자의 쓰기 트랜잭션과 구분된 REPEATABLE READ에서 커밋된 프로필과 종속 사실을 반환합니다. 호출자 트랜잭션의 미커밋 변경이 필요한 구현은 커밋 후 조회합니다. #183·#184의 최초 삽입은 회원 잠금 뒤 프로필을 재조회합니다.
- #186·#191·#193·#194·#195는 `AnnouncementQueryService`의 일정 겹침 조회, 활성 공고 커서 배치, 검증 좌표 bbox 조회를 사용합니다. `MemberInterestService`는 즐겨찾기 ID를, `MemberProfileService.readPreferences`는 독립 선호 집합을 제공합니다.
- #189·#209는 `AnnouncementImportService.Notice.recruitment`에 확정된 모집 메타데이터를 담습니다. `AnnouncementLineageService`에서 계보를 연결하고, 확정 LH 승격은 보강과 같은 트랜잭션에서 기존 ID를 유지합니다. `AnnouncementSyncQueue`는 원천별 요청 중복을 막고 저장 상태를 조건부 갱신합니다.
- #189의 단지·좌표 보강은 판정 지문을 바꾸지 않고 공개 단지 정보가 실제로 바뀔 때만 `revision`을 올립니다(`RecordedNotice.change = REVISED`). 이때 해당 공고의 납부 일정은 새 revision으로 다시 적재해야 #188에 노출됩니다. 단순 좌표 변경은 정정 사건이 아니므로 `ConfirmedCorrection`을 발행하지 않습니다.
- #189·#187의 연결점은 `AnnouncementLineageService.ConfirmedCorrection`입니다. 수집기가 트랜잭션에서 확정 근거를 Outbox에 쓴 뒤 소비자가 계보와 수신 대상을 확인합니다. `CorrectionNotificationStore.storeWithEmail`은 발송 예약 자격이 확인된 수신자의 최초 정정 알림과 큐 적재를 함께 커밋합니다. 알림 발송 워커는 `NotificationEmailQueue`를 `claimNextDue`(실행권 획득) → `prepareSend`(발송 직전 수신 자격·실행권 재확인과 승인) → 트랜잭션 밖 외부 발송 → `finish`(실행권을 검증하며 결과 저장) 순서로 호출합니다. 세 메서드는 각각 독립 트랜잭션(`REQUIRES_NEW`)이며, 실행권이 바뀐 뒤의 늦은 결과는 `finish`가 `false`로 거절합니다. 공급자가 멱등 처리를 보장할 때 동일 알림의 `deliveryKey`를 재사용합니다. 수락 여부가 불명인 응답은 `ACCEPTANCE_UNKNOWN`으로 격리하고 자동 재시도에서 제외합니다.
- #82는 `MemberAuthService.reissue(refresh, issuer)`에서 잠금 후 DB 시각을 기준으로 회전합니다. issuer는 같은 세션의 서명·응답 값만 만들며 발급 실패 시 회전도 롤백됩니다. #82가 실제 서명과 쿠키 발급을 연결하기 전 정상 HTTP 재발급은 501입니다.
- #189·#209의 수동 워커는 시작 시 필수·보강 단계 집합을 확정합니다. 단계별 실제 공고·누락·취소·계보·증거 쓰기에 현재 실행권을 검증합니다. 모든 단계의 종료 증거가 준비될 때까지 종료를 보류합니다. 필수 단계의 PARTIAL·FAILED 또는 확정된 누락은 요청 FAILED이며 이미 커밋한 공고는 보존합니다. 필수 단계가 모두 COMPLETE인 경우 보강 실패 증거를 남기고 COMPLETED로 종료할 수 있습니다.
- #190·#195는 `LocationMvpService.findCandidates`의 시설 좌표와 `LocationMvpContract.evaluateWalking`의 거리·시간 검증 결과를 공유합니다. 경로 실패나 공급자 쿼터 소진은 `NEEDS_REVIEW`로 표현합니다.
- 확정 정정의 Outbox는 공고 트랜잭션에 저장합니다. 처리 시점 즐겨찾기·수신 설정의 결과를 이용해 회원별 알림과 이메일 예약을 멱등 처리합니다. 버전과 임대가 일치하는 실행자만 쓰거나 완료할 수 있습니다. 기존 알림의 인앱 노출 여부는 생성 시점 값이 계속 적용됩니다.
- 이메일 발송은 짧은 실행권 획득·발송 직전 확인, 외부 호출, 실행권을 검증하는 결과 저장으로 나뉩니다. 같은 페이로드와 키의 재시도는 최초 시도부터 20시간 이내로 제한합니다. 공급자 수락 여부가 불명이고 동일 요청을 안전하게 복원할 수 없으면 수동 확인 대상으로 격리합니다.
- 목록의 현재 공개 쿼리는 `region`, `page`, `size`입니다. 9개 확장 필터 후보는 OpenAPI의 `x-planned-query-parameters`에 보존하고 구현 이슈가 확정될 때 활성 계약에 반영합니다.

개발 스켈레톤의 `...Controller`에서 API 입력을 확인하고 `...Service`의 TODO에서 기능을 구현합니다. DB 계약은 소유 도메인의 `persistence`에서 읽고, 다른 도메인으로는 application의 공개 메서드와 값 타입을 사용합니다. 먼저 [협업 가이드 10~11절](../../docs/GUIDE.md#10-주석과-문서-작성-규칙)의 테스트와 TODO 규칙을 확인합니다. 그다음 담당 이슈의 `@Disabled` 인수 테스트를 실행 가능한 테스트로 전환하고, 성공 동작을 붙인 operation만 OpenAPI의 501 목록에서 제거합니다.

## 2. 기능별 구현 및 조사 현황표

| 작업·영역 | operationId | 스켈레톤 시작점과 업무 순서 | 인수 테스트 / 검증 상태 |
| --- | --- | --- | --- |
| 기존 공고 조회 · housing/application | `listAnnouncements`, `getAnnouncement` | 기존 공고·단지·공급·일정 조회. 정규화된 검색조건 → 공개 가능 공고 필터 → 안정 정렬/페이지 → 상세 소속 검사 | 동일 날짜 동률 재현, 빈 페이지 200, 없는 공고 404, 취소/누락 상세와 검색 공개 정책 분리. 기존 회귀 |
| 기존 임시 입력 · member/guest | `createGuestDraft`, `getGuestDraft`, `replaceGuestDraft`, `deleteGuestDraft` | 기존 Controller·임시 행·opaque 쿠키 경로를 재사용. Origin → 쿠키 상태 → 만료 → 데이터 저장/삭제. 생성 시에만 새 7일 기한 | 201 생성, 기존 쿠키 접근, 만료 시 404, 삭제 반복과 쿠키 제거, v1 명시 null/생략 및 0/false 유지. 기존 회귀 |
| 기존 공고 분석 · eligibility | `analyzeGuestEligibility` | 기존 `EligibilityService`의 공고 조회·RuleSetCatalog·평가기 경계 유지. 유효한 회원 JWT가 있으면 임시 쿠키와 관계없이 회원 분기를 선택합니다. 이 분기는 #192에서 회원 평가를 연결할 때까지 501을 반환합니다. | S03 300만/299만9999원, 지역·공고 소속·기준일, 정정으로 지문 변경 시 보류. 기존 회귀 + 후속 검증 |
| #81 계정 · member/account | `signUp`, `login` | 정규화 이메일·비밀번호 검증 → 가입에 계정과 12개 알림 설정 같은 트랜잭션 → 로그인 해시 확인 및 세션 발급. #178의 인증 필터를 통과시킴 | 중복 이메일 409, 실패 인증 메시지 균일, 비밀번호 평문 미저장, 설정 12행 롤백, 무효 JWT·폐기 세션 401. 설계 검증, 연동 후 검증 |
| #82 세션 · member/account | `reissue`, `logout` | DB 세션 행의 현재/직전 해시와 만료 확인 → 원자적 회전·폐기 → 커밋 후 응답 쿠키 | 같은 토큰 20개 중 1회 회전, 경쟁 시 새 쿠키 미제거, 만료를 넘는 잠금 대기 실패, 관련 없는 세션 유지. 설계 검증, DB/JWT 연동 후 |
| #181 이메일 · member/account | `requestPasswordReset`, `confirmPasswordReset`, `requestEmailVerification`, `confirmEmailVerification` | 요청량 제한 → 열거 방지 응답 → 해시·만료 등록 → 커밋 후 메일. 확인은 유효 토큰 잠금과 변경 원자 처리 | 유효 토큰 1회, 만료·재사용·이전 토큰 실패, 재설정 시 다른 세션 폐기, 메일 실패를 성공 발송처럼 기록하지 않음. Resend 샌드박스 발송·실제 수신 확인 완료, 운영 발신 도메인 인증 대기 |
| #180 카카오 · member/account | `startKakaoLogin`, `completeKakaoLogin`, `completeKakaoLink` | 방식·동의 검증 → 거래 및 브라우저 결속 → 콜백 코드 교환과 사용자 확인 → 기존 계정 충돌 시 재인증 연결. 기존 이메일 자동 연결 금지 | 교환 오류·취소, 검증 오류, 병행 연결 하나만 커밋, 제약 충돌 후 거래 소비. 로컬 콜백 실호출 검증 완료(HTTP 200 토큰·`v2/user/me` `id`·코드 재사용 `KOE320`, 현재 앱 `scope=openid`로 이메일 미제공 → `member.email NULL` 정책 적용) |
| #182 탈퇴 · member/account | `withdrawMember` | 최근 재인증 → 계정·세션·종속 삭제 → 커밋 후 외부 연결 해제와 실패 관측 | 동시 탈퇴·갱신, 타인 삭제 불가, 전파/보존 정책 검증. 기술 설계 부분 검증, 법적 주체 및 운영 설정 미확인 |
| #183 프로필·선호 · member/profile | `getMyProfile`, `replaceMyProfile`, `getMyPreferences`, `replaceMyPreferences` | 계정 식별 → 답변/선호 DTO 검증(전수 혼인·명의 모순 조합 400 거부, `clientSchemaVersion` 1 구버전 최상위·배우자 내부 생략 필드 보존 및 v2 중첩 세대원·당첨 충돌 시 `409 STATE_CONFLICT` 안내, 중복·타 회원·삭제된 `memberKey` 참조 400 차단, `spouseResetConfirmed` 시 배우자 단독 파기 + 공동 소유 `JOINT_APPLICANT_SPOUSE` `ownershipNeedsReconfirmation=true` 보존, `homeKey`+`reconfirmationResolution` 명시 처리로만 재확인 해제·처분 반영, `factConfirmationDates` 4종+기준연도 2종 전체 확인 시에만 갱신·명시적 NULL fallback 차단, `DISPOSED` 처리 시 최근 처분일 max·보유 주택 수 감소·`owns_home` 조건부 갱신을 한 트랜잭션으로, 개인정보 수집 게이트 OFF 시 API 우회 입력 400 차단, 가족 정보는 D3 항목표의 수집 허용 항목만 저장 — [보안 §6](03_보안요구사항.md)) → 독립 저장 | ① 구버전 409 시 기존 확장 데이터·관계 100% 보존 ② 중복·타 회원·삭제된 `memberKey` 참조 차단 ③ 공동 소유 재확인 상태의 일반 수정/생략/구버전 임의 해제·삭제 방지 및 4종 `reconfirmationResolution` 검증 ④ 개인정보 수집 비활성화 상태에서 API 직접 호출 우회 입력 400 차단 ⑤ 전수 모순 조합 400, 유효 0 revision, stale 409, 탈퇴 CASCADE 확인 |
| #184 이관 · member/profile | `importGuestDraft` | 현재 프로필 확인 화면 → 동일 회원·키 해시 분기 → 임시 행/버전 확인 → 개인정보 수집 게이트 일관 적용 + 확장 프로필 필드(`ownedHomes[]`·`homeKey`·`memberKey`·`factConfirmationDates`·기준연도·배우자 당첨 등) 포함 원자 쓰기 | 아래 §3 테스트 + 비회원 이관 전후 `memberKey`/`homeKey` 안정 키 및 보유 주택 귀속 유지, 개인정보 수집 비활성화 상태에서 비회원·이관 경로 우회 입력 400 차단, 기존 회원 프로필 충돌 시 보존 검증 |
| #193 지도 · housing/application | `listAnnouncementMapPins` | 지도 경계 → 검색과 동일한 공고 공개 조건 → 좌표 유효·경계 검증 → 정렬 및 응답 상한 | 경계 좌표·공고 여러 단지·미확인 좌표 제외. 저장 제공자 조건 부분 |
| #186 달력 · personalization | `getCalendarSummary`, `getCalendarDay` | KST 기준 지역(`region` 생략 시 회원 선호 지역, 선호 없음·비회원은 전체. 프로필은 바꾸지 않음)·기간·대상 → 동작하는 동일 일정 집합에서 월/일 집계 → 공식 일정과 개인 추천 분리 | 선호 지역 기본 적용·직접 변경·선호 없음 전체, 필터 조회 후 프로필 불변, 월 경계·윤일·정정 후 월/일 건수 일치, 기간 외 일정 제외, 회원 범위 격리. 설계 검증 |
| #189 수집 · integration/sync | `requestAnnouncementSync` | ADMIN 확인 → 중복 작업 키 → `integration.cheongyakhome` 또는 `integration.myhome` + **`integration.lh`(LH 3종 보강·누락 공고 보완, 핵심 MVP)** → 원천 페이지 검증 및 원자 반영 → 상태/지표 기록 | 진행 중 409, 부분 실패 시 누락으로 전환하지 않음, 재등장·취소·다단계 정정 대체·**동시 쓰기 순환 차단 잠금**·LH 교차 중복 방지·비주거 필터·멱등 재수집. 청약홈·마이홈·LH 3종 실호출 검증 완료(아래 §4·§5) |
| #209 잔여세대 수집 · integration.cheongyakhome | `requestAnnouncementSync`(기존 `APPLYHOME` 요청에 포함) | 기존 `CheongyakHomeClient`·`Mapper`·`AnnouncementSyncJob` 재사용 → `getRemndrLttotPblancDetail/Mdl`·`getOPTLttotPblancDetail/Mdl`을 공고일 범위로 조회(지역 조건 없이 받아 `SUBSCRPT_AREA_CODE_NM`으로 서울·경기만 남김 — 두 API는 지역명 조건을 지원하지 않음) → `source=CHEONGYAKHOME_REMAINING`/`CHEONGYAKHOME_OPTIONAL`, `recruitment_type=REMAINING`, `remaining_supply_kind`(`HOUSE_SECD` 04→`POST_UNRANKED`, 06→`ILLEGAL_RESUPPLY`, 임의공급→`OPTIONAL_SUPPLY`) → 일정은 `SUBSCRPT_RCEPT_*`·`GNRL_RCEPT_*`·`SPSPLY_RCEPT_*`·`PRZWNER_PRESNATN_DE`·`CNTRCT_CNCLS_*` | ① 착수 시 실호출로 응답 형식(특히 임의공급 `RCRIT_PBLANC_DE`가 명세상 `YYYYMMDD`), `HOUSE_SECD` 값, 페이지·건수, 키 오류를 확인하고 표본을 `fixtures/`에 저장 ② 같은 원천 재수집 시 행이 늘지 않음, 본청약과 같은 `HOUSE_MANAGE_NO`가 와도 다른 공고로 저장 ③ 원천별 배치로 누락 판정 분리 ④ 접수 기간이 1~3일이므로 수집 주기는 본청약과 같거나 더 짧게(구체 주기는 호출량 실측 후 이슈에 합의) ⑤ 호출 한도는 응답 헤더에 없으므로 공공데이터포털 계정의 일일 트래픽 표기와 하루 호출 수를 비교해 기록 |
| #191·#192 자격·가점 · eligibility | `summarizeEligibility`, `analyzeScore` | 공고/답변 조회 경계(공고 모집 유형·잔여 세부 구분 포함), 공고일 기준 사실(D1: 사건일로 알 수 있으면 사건일 우선, 공고일 이후 변동이 확인됐는데 되돌릴 정보가 없으면 그 조건만 `CHANGED_AFTER_REFERENCE_DATE` 보류, 변동 정보가 없으면 현재 상태로 추정 판정하고 `assumedCurrentState`·`assumedCurrentStateGroups` 표시, 산정 기준연도 요건은 연도 일치 시만 — [06-1 기준 시점](06-1_청약판정_구현명세.md#법적-판정-기준-시점과-비소급-원칙)), 가족 정보 기반 판정(D3: 세대 무주택·세대주·세대 구성·부양가족·미성년 자녀·노부모·신생아 자녀 2세 경계, 06-1 §7의 MVP·D3 단계), 잔여세대 기본 자격(D2: `REMAIN-POST`·`REMAIN-OPTIONAL`·`REMAIN-ILLEGAL`, 06-1 §5 잔여세대 판단표), 미래 기준일 `evaluationBasis=PROJECTED_FUTURE`(`status=NEEDS_REVIEW`, `reason=FUTURE_REFERENCE_DATE` 또는 상위 사유 + `deferralCauses` 공존, `receiptRouteScheduleIds=[]`), 기혼 `ALONE` 배우자 통장 50% 가산, 배우자 명의 `LINEAL_ASCENDANT`↔`SPOUSE_LINEAL_ASCENDANT` 대칭 재해석·재혼 자녀 임의 간주 금지·분리세대 등본/동거 비재사용 적용. 가점은 확정 총점(`totalPoints`)과 부분 확인 점수(`partialConfirmedPoints`) 분리 | 06-1 대표 경계 사례 ①~⑩(변동 정보 없는 추정 판정과 표시, 확인일=공고일의 확인 판정, 공고 후 가입자의 무주택 사건일 재구성, 공고일 이후 처분의 보류·유주택 오판 금지, 2채 중 1채 처분 시 유주택 유지, 예치금 추정 안내·통장 가입일 이후 공고 `NOT_MET`, 공고일 이후 전입 세대원 제외, 공고일 이후 혼인의 미혼 판정, ⑩ 확인된 보유 주택이 처분 이력 미확인과 공존할 때 확인된 미충족 우선 또는 보류), 가족 판정(기본 입력은 #199 최소 가족 질문, 가상 계정에서 가족 수정·삭제 후 재분석, 세대원 1명 유주택 → 세대 무주택 `NOT_MET`, `householdMembersComplete` 미입력 → 보류, 자녀 2세 생일 당일·65세 생일 당일·동거 3년 당일 경계), 잔여세대(무순위 사후 같은 시·도 거주 `MET`, 다른 시·도 거주 및 지자체 조건 미확인 `UNKNOWN`, 불법행위 재공급 세대주 아님 `NOT_MET`·공고 시·군 불일치 `NOT_MET`, 잔여 특별공급 `UNSUPPORTED_SUPPLY`, 단기 해외 체류 여부 미확인 및 제56조·제58조 제한 여부 미확인은 해당 조건 보류, 검증된 무순위 일반 접수는 순위 없이 일정 연결), 미래 기준일 `FUTURE_REFERENCE_DATE` + 복수 `deferralCauses` + `receiptRouteScheduleIds=[]`, 64/84점·부분 가점, 기혼 `ALONE` 배우자 통장 가산, 구현 전 공식 법령·공고 기준 골든 정답 사례(`#206`) 선작성 |
| #195 추천 · personalization | `searchRecommendations` | 안전한 검색 범위·공고 필터 → 공고 단위 5상태·5종 혼합 사례(`analysisState`·`evaluationBasis`·`deferralCauses`·`candidateBases[].basisStatus`·`noticeLifecycleStatus`) 집계 + 생활환경 6상태(`livingEnvironmentStatus`) 평가 → 최종 정렬 → 페이지 | 명의·공급·주택형별 D1 추정 그룹 보존, 미입력 최신순, 5종 혼합 사례(충족+보류, 사용자부족+공고미확인, 일부미충족+일부미지원, 전체미지원, 공급빈공고), `PROJECTED_FUTURE` 확정 충족 제외, 모든 관련 명의·공급·주택형 확정 `NOT_MET`일 때만 제외, 미평가/쿼터 절단/경로 실패를 `NOT_MET`로 취급하지 않음 |
| #194 대시보드 · personalization | `getDashboard` | 공고/일정/관심/자격 모듈 경계의 공개 읽기만 조합. 기존 7개 항목 및 익명/회원 구분, 확정 후보(`candidateCount`)와 미래 예상 후보(`projectedCandidateCount`) 분리 | 익명에는 회원 데이터 누출 없음, 미래 예상 결과의 `candidateCount` 미혼입, 가점 산정 완료도 및 추정 그룹 보존, 조회 실패 시 가짜 예시 대체 금지, 정정 반영. 가점은 `EligibilityService.profileScore`(프로필 기준)만 사용하고 공고별 분석(`score`)과 섞지 않으며, 정보 부족 시 총점 `null`·추가 입력 안내 |
| #188 자금 · housing/application | `estimateFinances` | 공고 소속 주택형 조회 → `housing_model_payment_schedule` 중 **`announcement_revision = announcement.revision` 일치 행만** 공식 확정 적용(구 리비전 오반환 차단, 정정 계보 전후 비교, 사용자 가정 DB 미저장, `#203` 미검증 추출값 미적재, 완전 일정일 때만 `paymentScheduleMatchesPrice` 산출) + 적용일·정책·가정 분리 → [기능 정의서 3-4](04_MVP_기능정의서.md#3-4-자금-분석) 계산 | 분양가 4억·대출 2억·계약금 4천만·연율 6% 가정 계산, 계약금 분납·중도금 다회차·`입주지정기간`·금액만/날짜만 확인, **구 리비전 일정 반환 차단(`UNKNOWN`)**, 일부 회차만 확보 시 `paymentScheduleMatchesPrice=null`, 정정공고 계보 전후 납부 조건 비교, 보유 자산 부족액 후순위·원리금 심화 |
| #190 시설·도보 · location | `listNearbyFacilities`, `getWalkingRoute` | 공고 좌표(도로명·검증 좌표만, 읍면동 중심점 핀 금지)→시설 카테고리→범위 후보(FR-10 1,500m / FR-11 보수적 직선거리 근사 필터)→카카오 도보(`KAKAO_WALK`)→6상태(`evaluationState`) 반환. 약관 미허용 영구 캐시 비활성화 | 600/601초 경계, FR-10 1,001~1,500m 선택 시설 정상 조회, HTTP 200 `TOO_FAR_AWAY` → `ROUTE_FAILED`, 6상태(`MET`/`NOT_MET`/`LOCATION_UNCONFIRMED`/`ROUTE_FAILED`/`QUOTA_PARTIAL`/`NOT_EVALUATED`) 구분, 비도보 대체·추정 충족 금지. 시설별 도보시간/중요도 후순위·통근시간 심화 |
| #185 관심 · member/interest | `listMyInterests`, `saveMyInterest`, `removeMyInterest` | 회원+공고 고유키 및 소속 범위 → 상태·즐겨찾기 구분 → 멱등 저장·해제 | 반복 저장 한 행, 해제 후 신청 상태 유지, 다른 회원 알림에 영향 없음. 설계 검증 |
| #187 알림 · member/notification | `listMyNotifications`, `markMyNotificationRead`, `getMyNotificationSettings`, `replaceMyNotificationSettings` | 유형(6종 유지)과 채널 독립 관리. **신규 맞춤 알림(`NEW_MATCH`)은 희망 지역·`ACTIVE`·공식 근거·확정 분석(`CONFIRMED`, 미래 예상 제외)·수신 설정(이메일 소유 확인) 조건을 모두 만족하는 `ELIGIBLE` 및 검증된 추가 확인 후보(`USER_INPUT_NEEDED`)에만 발송**(`PROJECTED_FUTURE`·`NOTICE_RULE_CHECK_NEEDED`·`UNSUPPORTED`·`INELIGIBLE` 미발송). 즐겨찾기 일정·정정·취소는 자격과 독립. 정정 알림에 전후 확인된 `changeCategories` 5종·`changeSummary` 기록(추정 금지) | 다른 회원 ID 404, 읽음 반복, `PROJECTED_FUTURE`/`NOTICE_RULE_CHECK_NEEDED`/`UNSUPPORTED` 신규 맞춤 알림 0건, 중복 이벤트·다단계 정정 계보 중복 0건, 전후 미확인 시 `changeSummary=null`, 수신 중단·이메일 미확인, 발송 타임아웃. 프로필 변경 자격 변화 알림 후순위. **2026-12-17 결정**: 마감 3일 전·1일 전, 취소, 접수 시작일·마감일 변경 알림, 오탈자·설명 수정 제외, 스케줄러 재실행·중복 사건 0건 |

### 확장 프로필 구현 책임

- **#178**은 V3·Entity·Repository·공통 답변 모델·공통 입력 검증·개인정보 게이트, 상세 시작 파일과 단계별 가이드, 활성 PostgreSQL 및 API 계약 테스트를 제공합니다. DB 직접 경로에서 확장 필드 CRUD·이관 형태의 키와 관계 보존·삭제 CASCADE를 검증합니다. 개발 501 경로에서 인증·Origin·요청 검증과 개인정보 게이트를 검증하며, 실제 회원 프로필의 변경·이관 서비스 로직은 각 이슈 테스트에 인계합니다.
- **#183**은 회원 조회·교체·선호 API를 연결하고 revision 경쟁, v1/v2 병합·소유권·부부/공동 소유 상태 전이·확인일 무효화 및 실제 HTTP 종단 테스트를 담당합니다. 상태 의존 검증과 프로필 기록을 한 트랜잭션으로 처리합니다.
- **#184**는 동의·임시 입력 소유권·멱등성·revision·원자적 이관과 삭제를 담당합니다. #183과 동일한 프로필 저장 규칙을 재사용하고, 이관 트랜잭션과 충돌·재시도·실제 HTTP 종단을 검증합니다. 양쪽 작업자는 #178에서 합의한 공통 저장 계약과 테스트 대역을 사용해 병렬로 개발하고 실제 연동을 검증해 완료합니다.

## 3. 이관 판단표와 PostgreSQL 인수 조건 (#184)

[이관 응답 Fixture](../../fixtures/s07-profile-import.json)를 정상·오류 계약 테스트에 재사용합니다. 모든 행은 승인된 JWT·Origin·형식 검증 뒤 적용하며, 첫 수행의 쿠키 확인이 완료됐다는 전제입니다. `revision`은 숫자 0도 유효하며 생략 또는 null은 기대하는 기존 프로필이 없다는 뜻입니다. 기존 프로필에서 `overwriteExisting=false`는 버전이 어떻든 사용자 미동의가 우선입니다.

| 상황 | HTTP/응답 | 검증할 저장 상태 |
| --- | --- | --- |
| 없음·생략/null | 200 | 최초 저장, 선호 이동, 임시 입력 파기, 완료 기록 1, 최초 처리의 쿠키 만료 |
| 없음·숫자 버전, 또는 기존 상태를 확인하는 중 삭제됨 | 409 STATE_CONFLICT | 프로필 미생성, 임시 입력 보존 |
| 있음·덮어쓰기 미동의 | 409 PROFILE_EXISTS | 기존 값 그대로, 임시 입력 보존 |
| 있음·동의·현재 버전과 일치(0 포함) | 200 | 버전 한 번 증가, 새로운 프로필+선호, 이관 기록 1, 임시 입력 파기 |
| 있음·동의·누락/null/불일치 | 409 STATE_CONFLICT | 프로필·선호·임시 입력 보존, 완료 기록 없음 |
| 부정형·음수 revision, 동의 필드 이상, UUID 아닌 키 | 400 | 쓰기·쿠키 변경 없음 |
| 처음 처리하는 키 + 쿠키 없음/만료 | 404 GUEST_DRAFT_NOT_FOUND | 어떤 쓰기도 없음 |
| 성공 키 + 같은 회원·동일 본문, 재시도 시 쿠키 없음/새 초안 쿠키 | 200, 현재 프로필이며 Set-Cookie 생략 | 완료 기록·버전 증가 없음, 새 초안 보존 |
| 성공 키 + 다른 본문(0↔null 포함) | 409 STATE_CONFLICT | 완료 기록 유지, 임시/프로필 변경 없음 |
| 다른 회원 + 같은 키 | 해당 회원의 최초 요청 검증 | 타인의 성공 기록·프로필 읽지 않음 |
| 두 연결에서 같은 키와 본문 동시 요청 | 200 두 응답, 쓰기 1회 | 버전 1회, 완료 기록 1, 선호 1회. 재응답에 쿠키 헤더 없음 |
| 두 키·같은 쿠키, 또는 서로 다른 임시 입력으로 같은 프로필 버전 | 앞선 커밋만 기존 버전으로 적용. 이미 소비한 쿠키는 404, 유효한 다른 쿠키의 버전 충돌은 409 | 두 번째 실패로 남은 임시 입력을 파기하지 않음 |
| 첫 저장 경합 또는 프로필 PUT 선커밋 | 비교 시 기존 프로필이 보이면 위 유지/덮어쓰기 분기, CAS/INSERT 경합 자체는 409 | 이미 커밋된 승자 값과 남은 임시 입력 보존 |
| 선호 저장 또는 임시 행 파기 직전 DB 오류 | 전체 롤백 | 기존 프로필과 임시 입력 보존. 같은 키는 나중에 실제로 성공할 수 있음 |

트랜잭션 경합의 종료 조건은 DB가 확정합니다. 화면에서 409를 받으면 최신 프로필과 이전에 확인한 차이를 다시 조회·비교한 뒤 사용자가 재확인할 때 새 키와 새 revision을 보냅니다. 네트워크 오류로 성공 여부를 모르면 기존 키와 그대로인 본문을 사용합니다.

## 4. 운영 전 설계 검증과 경계

- **JWT/세션** · 알고리즘은 서버 구성에서 허용한 값만 사용하고, 서명·만료·issuer·audience 및 세션과 주체 일치를 검사합니다. 서명 자체로 계정 역할을 추정하지 않습니다. 환경별 설정과 만료·폐기 경계를 Fixture에서 검증합니다. [RFC 8725 §3](https://www.rfc-editor.org/rfc/rfc8725.html#section-3), [RFC 9700 §4.14](https://www.rfc-editor.org/rfc/rfc9700.html#section-4.14)
- **개인정보/탈퇴** · 이용 목적 종료 시 회원 데이터 파기와 법령상 별도 보존 범위를 구분합니다. 통신비밀보호법 시행령 제41조는 전기통신사업자의 통신사실확인자료 대상이며 모든 회원 데이터 3개월 의무의 근거가 아닙니다. 안전성 확보조치 기준 제8조의 개인정보처리시스템 취급자 접속기록도 일반 방문 이력·프로필과 구별합니다. 실제 운영 주체/시스템 적용 범위와 보존기간은 운영 승인 전에 확인합니다. [개인정보 보호법 제21조](https://www.law.go.kr/법령/개인정보보호법/제21조), [통신비밀보호법 시행령 제41조](https://www.law.go.kr/LSW/lsLinkCommonInfo.do?chrClsCd=010202&lspttninfSeq=121362), [안전성 확보조치 기준](https://www.law.go.kr/LSW/admRulInfoP.do?admRulSeq=2100000281400)
- **수집 및 복구** · 마지막 완전 수집과 동일한 범위의 페이지 집합을 검증한 경우에만 누락을 판정합니다. 네트워크 호출은 쓰기 트랜잭션 밖에서 수행합니다. 정정은 원천이 제시한 연결과 검증 지문으로, 취소는 공식 취소 사실로, 재등장은 동일 고유 원천 ID로 판정합니다. 동작 중 작업의 강제 종료를 자동 탐지하려면 만료 임대나 동등한 실행 소유권 증거가 필요합니다. 기존 V3 상태만 쓰는 경우 관리자가 작업 종료를 확인한 뒤 상태를 조건부로 실패 처리하고 다시 실행합니다. 자동 복구를 도입하려면 하트비트·만료·늦게 끝난 작업의 커밋 차단까지 같이 리뷰합니다.
- **다중 원천(청약홈·마이홈·LH 3종) 통합 수집 설계 (핵심 MVP 승인 · #178·#189)** · 2026-12-15 서울·경기 실측에서 마이홈 22건(117행) 중 21건(95.5%)이 LH `panId`를 포함하고, LH 3종(`lhLeaseNoticeInfo1`·`lhLeaseNoticeDtlInfo1`·`lhLeaseNoticeSplInfo1`) 보강 시 위치 텍스트 78.4%(도로명 주소 5.2%·동+건물명 66.0%·읍면동만 7.2%, **실제 공식 `houseSn` 복구율 0%**와 구분)·세대수 76.2% 복구 및 청약홈 중복 15건을 제외한 순신규 LH 주거 공고 39건(임대 32·자체 잔여/오피스텔 7)을 확보함에 따라 **LH 3종과 V3 `announcement.lh_pan_id`를 핵심 MVP에 포함**합니다(기존 OpenAPI `SyncRequest` 계약 유지). 사용자 조회 시 외부 API를 호출하지 않고 수집 단계에서 사전 정규화해 저장합니다.
  1. **3원천 중복 방지 및 기존 ID·즐겨찾기·알림·정정 이력 보존**:
     - `panId`가 같아도 지역·단지·주택형이 다를 수 있으므로 지역 단위(`SEOUL`/`GYEONGGI`)로 분리 저장합니다. 비주거 제외 필터는 `UPP_AIS_TP_CD IN ('05','06','13')`과 `AIS_TP_CD`(`가정어린이집` 제외)를 이중 적용합니다.
     - **후보 매칭과 동일 공고 확정 근거의 분리 (청약홈 ↔ LH 오통합 차단)**: `(region, notice_date, 정규화 지구·블록명)`은 **후보 탐색 기준**일 뿐 단독으로 동일 공고임을 확정하지 않습니다. 자동 통합은 다음 **확정 근거**를 모두 충족할 때만 수행합니다: **①** 명시적 원천 교차 키(`url`의 `panId` ↔ `lh_pan_id` 또는 동일 `(source, house_manage_no, notice_no)`), 또는 **②** 후보 매칭 + **추가 일치 조건 전부 충족**((a) 공급 유형·주택 구분 일치 — 예: 공공분양 vs 신혼희망타운 공공분양 vs 임대주택 혼용 금지, (b) 정정 여부 일치 — 원본 공고와 `[정정공고]`를 동일 공고로 병합하지 않고 정정 계보 `superseded_by_announcement_id`로 분리, (c) 사업주체(LH)·모집공고일·지구/블록 핵심 식별자 일치). 실측 LH 54건 중 청약홈 APT와 중복된 15건(원본 10·정정 5)은 이 확정 규칙으로 기존 청약홈 행에 `lh_pan_id`를 연결하거나 정정 계보로 처리합니다. **확정 근거가 부족하거나 충돌하는 불확실 후보는 절대 자동 통합하지 않고** 별도 행 또는 검토 경고(`UNVERIFIED_MATCH_CANDIDATE`)로 격리합니다.
     - **LH 선(先)수집 → 이후 마이홈·청약홈 후(後)등록 시 제자리 승격(ID 불변)**: LH가 먼저 `(LH, panId, region)` 행(예: `id=501`)을 만든 뒤 나중에 마이홈(`url`에 같은 `panId` 포함)이나 청약홈이 동일 공고(위 확정 근거 충족)를 등록하더라도 **기존 행을 삭제하거나 새 `id`를 발급하지 않습니다.** `INDEX(lh_pan_id, region)` 또는 확정 매칭으로 기존 행(`id=501`)을 찾아 **기존 `announcement.id`를 불변 유지**한 채 주 원천 키(`source`, `house_manage_no`, `notice_no`)·보강 필드를 제자리 갱신해 `member_interest`(즐겨찾기)·`notification`(알림)·`superseded_by_announcement_id`(정정 계보)를 단 1건도 유실하지 않습니다(갱신 시 `pg_advisory_xact_lock`으로 동일 공고 경합 직렬화).
  2. **유형별 주소·공급 추출**: LH `dsSbd.LGDN_ADR`(행복·국민·장기전세), `dsList01.DNG_HS_ADR`+`SGG_NM`(신혼·기숙사 매입 — 동+건물명 표기), `dsList01.SBD_LGO_ADR`(집주인임대 — 도로명 주소), `dsList02.DNG_HS_ADR`(청년매입)처럼 유형별 매퍼를 분리합니다. 도로명이 없는 동+건물명 표기는 카카오 키워드 검색(시도·시군구 일치 검증)으로 보조 지오코딩하고, 읍면동만 있는 행은 임의 좌표를 만들지 않고 지도 핀에서 제외합니다.
  3. **원천 우선순위·누락 보완·충돌 처리**: ① 공고 생명주기·정정 계보(`superseded_by_announcement_id`)는 마이홈(`beforePblancId`)·청약홈 우선 ② 임대보증금·월임대료는 양수 숫자를 제공하는 마이홈 우선(LH `"공고문 참조"`·0으로 덮어쓰지 않음) ③ 전용면적(`DDO_AR`)·금회공급 세대수·주택형 계층명(`HTY_NNA`)·동별 주소·세부 일정(`dsSplScdl`)·첨부 URL(`dsAhflInfo`)은 LH 유효값으로 결측 보완 ④ 유효값이 충돌하거나 정정 시점이 어긋나면 최신 `notice_date`/정정본 우선 + 충돌 필드에 `missing_fields(UNVERIFIED_MAPPING)` 기록 및 판정 보류.
  4. **증분 수집·상세 변경 감지·실패 재시도·주기적 재검증·장애 격리**: `MYHOME` 수집 요청 내부에서 ① 마이홈 목록 저장(트랜잭션) → ② LH 목록 조회 → ③ 아래 4가지 조건 중 하나에 해당하는 공고만 LH 상세·공급 호출(트랜잭션 밖, 초당 호출 상한·지수 백오프 최대 2회·타임아웃 5초): **(a)** 신규 공고 또는 목록 `notice_fingerprint`·`PAN_SS` 변경 **(b)** 목록은 불변이나 마지막 상세·공급 재검증 후 24시간이 경과한 접수 예정·접수 중 공고(상세·공급 응답 해시 비교로 상세 단독 변경 감지) **(c)** 이전 배치에서 LH 상세·공급 수집이 실패(`PARTIAL`/`FAILED`)해 미완료로 남은 공고 **(d)** 마감 후 7일 이내 공고의 최종 1회 재검증(7일 초과 마감 공고는 정정 발생 시에만 재조회) → ④ 공고별 원자 반영. LH API 장애(429/5xx/타임아웃) 시 마이홈 저장본은 롤백하지 않고 실패 공고만 재시도 대상으로 기록(`PARTIAL`)합니다. [마이홈 공공데이터 규격](https://www.data.go.kr/data/15108420/openapi.do), [LH 공고 서비스](https://www.data.go.kr/data/15058530/openapi.do), [청약홈 정규 데이터](https://www.data.go.kr/data/15098547/openapi.do)
- **알림 시점과 사건 키(2026-12-17 결정)** · 마감일은 접수 일정(`RECEIPT`·`PRIORITY_1`·`PRIORITY_2`·`SPECIAL_RECEIPT`)의 `ends_on`(없으면 `starts_on`)이며 KST 날짜로 D-3·D-1을 계산합니다. 사건 키는 `deadline:{마감일}:D3|D1`이라 같은 날 재실행해도 한 건이고, 같은 마감일의 여러 접수 일정은 합치며, 마감일이 바뀌면 새 마감일 기준으로 다시 알립니다. D-3이 지난 뒤 관심 등록하면 D-1만 보냅니다. 취소는 `canceled`, 정정은 기존 사건 키를 씁니다. `changeCategories`에 `SCHEDULE`이 있으면 알리고, 전후를 비교해 바뀐 항목이 없는 것으로 **확인된** 오탈자·설명 수정은 알림을 만들지 않습니다. 정정·취소 사건을 만드는 수집 경로(#189)가 있어야 알림이 동작합니다.
- **알림** · DB는 알림 유형별 고유 제약으로 인앱 중복을 막으며 발송 상태는 알림 ID에 연결합니다. 발송 직전 즐겨찾기·동의·확인 주소 및 공고 상태를 다시 검사합니다. 제공자가 요청을 받았는지 알 수 없는 타임아웃을 단순 성공 또는 확정 미발송으로 처리하지 않습니다. 제공자가 멱등 발송 키를 허용하면 변경되지 않는 알림 ID로 만든 발송 키를 재사용합니다. 확인 수단이 없는 제공자의 응답 유실 시 무조건 재전송하는 정책은 승인 전 적용하지 않습니다. 벤더 포트·서비스 비용, 접수 시작·당첨 발표 알림의 발송 시각 등 남은 미확정 운영값은 결정 표에 남깁니다.
- **추천** · 기존 상태·시설 수·평균 경로 시간·마감 순을 적용하고, 계산된 시간이 없는 그룹은 동률 비교용 0초 대신 시간 미확인으로 끝에 둡니다. 완전히 같은 순위일 때 공고 ID를 마지막 정렬 키로 사용합니다. 계산은 같은 범위의 후보 집합에 적용한 뒤 페이지를 자릅니다. 소유 사실 없음/미확인은 06-1 규칙을 적용합니다.
- **지도/경로** · 도보 경로 기본 공급자는 **카카오맵 REST 도보(`GET /v2/routing/walk`, `KAKAO_WALK`)** 로 확정했습니다(2026-12-15 실호출 및 이용정책 확인). 일 무료 쿼터는 개발자 계정 기준 첫 활성화 앱 1개에 **1,000건/일**(도보·대중교통·자전거 공통, 초과 시 비즈월렛 미연동이면 429 차단)입니다. 외부 서비스 이용조건상 허용되지 않는 응답 데이터의 영구 저장 및 캐싱은 **비활성화**합니다(카카오 명시적 허용 전까지 `walking_route_cache`에 쓰지 않음). 직선거리 사전 필터는 FR-11(도보 10분 판정)과 FR-10(사용자 선택 시설 조회)의 검색 조건에 맞게 분리해 유효한 후보를 제외하지 않으며, HTTP 200 내부 오류(`TOO_FAR_AWAY`)와 역할별 도메인 설정은 아래 §5를 따릅니다. [카카오맵 REST API](https://developers.kakao.com/docs/ko/kakaomap/rest-api), [카카오 사용 정책·쿼터](https://developers.kakao.com/docs/ko/getting-started/quota)
- **자금** · 확정된 가격·계약금은 해당 공고의 최신 유효 버전을 쓰고 예상 대출금은 승인된 LTV/한도/사용자 가정의 범위 내에서 계산합니다. 상품별 실제 승인, 월 상환표, 지역 규제 변경의 일반 기본값은 제공하지 않습니다. 실제 금융정책 값이 필요한 경우 공고 기준일의 공식 정책과 대상 조건을 확정한 뒤 `finance_policy`에 등록합니다.
- **빈 목록과 미입력·확장 프로필 수집 기반(#178 선반영 / 후속 분리)** · 프로필이 존재하는지, 세대원·당첨 기록이 0행인지, 관련 질문에 실제로 답했는지는 서로 다른 사실입니다. 0행만으로 세대가 비었거나 과거 당첨이 없다고 판정하지 않으며, **`householdMembersComplete=true` + `household=[]`** 일 때만 "추가 세대원 없음(0명)"으로 확정합니다. 기존 비회원 v1의 분석 결과·null 의미는 유지합니다. D3 기본 가족 판정은 #191·#192가 검증된 가족 입력으로 구현하고, #205는 정밀 규칙만 추가합니다.

## 5. 외부 API 실호출 결과 기반 정규화·오류 처리·인수 기준

2026-12-15 실호출에서 확인한 11개 원천 특이사항을 ERD 제약, 정규화 규칙, 오류 처리, 의사코드, Fixture 및 인수 테스트에 직접 연결합니다.

| 항목 | 실호출 관측 사실 | 정규화·데이터 제약·오류 처리 규칙 | 연결 ERD·API·인수 테스트 |
| --- | --- | --- | --- |
| 1. 마이홈 원천 식별자 중복 | `pblancId+houseSn` 14개 키 중복. `pblancId=21640`은 `houseSn=0`·`signguNm=""`·`fullAdres=""`인 3행이 `sumSuplyCo`만 다름 | `houseSn > 0`이고 지역·단지가 있으면 `model_key = "{houseSn}:{brtcCode}:{signguNorm}:{hsmpNorm}"`(충돌 시 결정적 해시 접미). `houseSn=0`·주소 공란 행은 `notice_complex_id=null`(`unassignedHousingModels`)로 두고 정렬된 원천 필드 해시(`unassigned:{brtcCode}:{sha256_12}:{seq}`)로 키 생성 + `missingFields(SOURCE_EMPTY)` 기록 | `HOUSING_MODEL UQ(announcement_id, model_key)` · #189 수집 단위·통합 테스트(`pblancId=21640` 표본) |
| 2. 지역별 다중 응답 | 전국 수시모집 전세임대 4건(`19631`, `19832`, `19833`, `19834`)이 서울특별시·경기도 포함 16개 시도로 반환됨 | `ANNOUNCEMENT.region`이 단일 enum(`SEOUL`/`GYEONGGI`)이므로 마이홈은 서울·경기 행만 필터링한 뒤 공고 키를 `(source='MYHOME', house_manage_no=pblancId, notice_no=region)`으로 분리 저장. 시도명(`전남광주통합특별시` 등 현행 명칭)은 명시 매핑표로 변환하고 서울·경기 외 행은 제외 | `ANNOUNCEMENT UQ(source, house_manage_no, notice_no)` · #189 전국 공고 서울/경기 분리 적재 테스트 |
| 3. 정정공고 계보·원본 유지 | 정정공고 16행(서울·경기 3쌍: `21665→21641`, `21662→21661`, `21656→21648`)이 `beforePblancId`로 원본을 가리키며 **원본도 `일반공고`로 계속 반환** | **V3 확정**: `announcement`에 `before_source_notice_no`·`superseded_by_announcement_id` 추가(V1·V2 불변). 복합 FK `(region, superseded_by_announcement_id) → announcement(region, id)`로 서울·경기 교차 연결 차단, `CHECK(superseded_by_announcement_id <> id)`로 자기 참조 차단, 쓰기 전 체인 탐색으로 다단계 순환 차단. 원본은 삭제·취소하지 않고 이력 보존하며 공개 목록·지도·추천·달력은 `superseded_by_announcement_id IS NULL`만 노출. 상세 규칙·의사코드·Fixture는 아래 "정정공고 계보 설계" 참조 | `ANNOUNCEMENT`(V3 ALTER)·`NOTIFICATION` · #178(V3 제약 테스트)·#189·#187 |
| 4. 실제 0원 vs 미확인 금액 | 마이홈 170/249행(주로 매입·전세임대)이 `rentGtn=0`, `mtRntchrg=0` 반환 | 매입·전세임대 또는 보증금·월세가 모두 0이고 원문 무료 임대 근거가 없으면 `0` → `null` 정규화 + `missingFields(housingModels[].topPriceWon, SOURCE_EMPTY)`. 청약홈 `LTTOT_TOP_AMOUNT`의 `null`/공란/`0`도 `null` 처리. 자금 계산(`estimateFinances`)은 `null`을 0으로 가정하지 않고 `NEEDS_REVIEW` 반환. 반면 회원 프로필의 `0`은 실제 0원 입력 | `HOUSING_MODEL.top_price_won`(nullable) · #189·#188 0원 미확인 분리 테스트 |
| 5. 경쟁률 문자열·미달 표현 | 청약홈 `CMPET_RATE`가 문자열(`"12.50"`, 미달 `"(△2)"`, `"-"`)로 반환 | 경쟁률은 MVP P1 참고값으로 현행 OpenAPI 미노출. 향후 수집 시 원문 `TEXT` 보존, 엄격 정규식(`^[0-9]+(\.[0-9]+)?$` / `^\(△([0-9]+)\)$`)으로 상태(`OVERSUBSCRIBED`/`UNDERSUBSCRIBED`/`UNKNOWN`) 분리 파싱, 비정형 문자열은 배치 실패 없이 격리 | P1 확장 규칙 · 단위 테스트(`(△2)`·`-`·소수점 표본) |
| 6. 접수일 누락 | 청약홈 `SPSPLY_RCEPT_BGNDE` 47/300건, `GNRL_RNK1_ETC_GG_RCPTDE` 261/300건 빈 문자열 | 해당 공급/지역 슬롯이 존재하는데 시작일이 비거나 `endsOn < startsOn`인 경우만 공개 일정 제외 + `missingFields(SOURCE_EMPTY)`. 특별공급 물량 0 또는 경기 별도 슬롯 미적용 공고의 빈 값은 정상 생략(`missingFields` 오탐 방지). `endsOn` 공란은 `null` 유지(당일 단정 금지) | `ANNOUNCEMENT_SCHEDULE` · `CheongyakHomeMapperTest`·`AnnouncementSyncTest` |
| 7. 주소 변환 실패 | 청약홈 `HSSPLY_ADRES` 20건 중 5건(`일원`, `외 N필지`, `블록` 등) 카카오 주소 검색 0건 | ① 원문은 `source_address`에 보존 ② 접미 표현 정규화 후 `/v2/local/search/address.json` 호출 ③ 0건이면 `{시군구} {단지명}`으로 `/v2/local/search/keyword.json` 보조 조회하되 **응답 행정구역이 공고 시도·시군구와 일치할 때만** 채택 ④ 실패/모호 시 `latitude=null, longitude=null`, `listAnnouncementMapPins` 제외 + `missingFields(UNVERIFIED_MAPPING)` 기록(시청 중심 등 임의 좌표 생성 금지) | `NOTICE_COMPLEX.latitude/longitude` · #193·#189 주소 정규화·실패 핀 제외 테스트 |
| 8. 주변 시설 검색 상한 | 카카오 로컬 `size≤15`, `radius≤20km`, `pageable_count≤45`(최대 3페이지), `버스정류장` 키워드 0건 | 기본 시설 DB(`facility`)는 라이선스를 확인한 공공 파일(서울 역·TAGO 버스·상권·HIRA·학교·어린이집·공원)로 적재해 45건 상한과 버스정류장 0건 해소. 카카오 로컬 보조 조회 시 `sort=distance`, `radius=1500`, `size=15`, `page≤3`(`is_end` 시 중단)만 호출하며 3페이지 끝이 1,200m 이하이고 `!is_end`면 상한 절단 표시. 카카오 로컬 응답은 약관 확인 전 `facility` 영구 적재 금지 | `FACILITY` · #190 45건 페이지 경계·버스정류장 공공 DB 테스트 |
| 9. 도보 경로 공급자 차이·사전 필터·캐시 | 같은 구간 카카오 693초 vs TMAP 601초(92초 차이, 카카오 표본 보행속도 673m/693초 ≈ 0.97m/s). 카카오 무료 1,000건/일(첫 앱), 영구 DB 저장 제한 | **`KAKAO_WALK` 단일 공급자** 고정(공급자 혼용 금지). **사전 필터의 성격을 근사 최적화로 명시**: ① FR-11(`searchRecommendations`, 도보 10분=600초 이내 판정)의 직선거리 `> 1,000m` 사전 제외는 일반 도보 속도 상한(6.0km/h ≈ 1.67m/s, 카카오 실측 3.5km/h 대비 보수적 여유)을 가정한 **근사 최적화**이며 모든 도로·보행로 특성에 대한 절대 보장이 아니므로, 설정값(`mycheongyak.walking.prefilter-straight-meters`, 기본 1,000m·필요 시 1,200m 상향 가능)으로 관리하고 구현 시 서울·경기 실표본 20쌍 이상에서 600초 이내 누락 0건을 실측 검증합니다 ② FR-10(`listNearbyFacilities` 반경 1,500m / `getWalkingRoute`)은 사용자가 직접 선택한 1,001~1,500m 시설도 사전 필터로 제외하지 않고 실제 도보 조회를 수행합니다 ③ 도보 평가 결과는 **6가지 상태(`MET` 충족 / `NOT_MET` 미충족 / `LOCATION_UNCONFIRMED` 좌표 미확보 / `ROUTE_FAILED` 경로 실패 / `QUOTA_PARTIAL` 한도 일부 평가 / `NOT_EVALUATED` 미평가)**로 구분해 미평가·실패 공고를 `NOT_MET`로 취급하지 않습니다 ④ 약관 미허용 영구 캐시 비활성화(`walking_route_cache` 운영 쓰기 OFF) | `WALKING_ROUTE_CACHE` · `getWalkingRoute`·`searchRecommendations` · #190·#195 600/601초·6상태 구분·1,200m 선택 시설 조회·쿼터 절단·실표본 누락 검증 테스트 |
| 10. HTTP 200 내부 오류 | 카카오 도보 장거리에서 **HTTP 200 + `status: TOO_FAR_AWAY` + 거리/시간 0**. 공공데이터포털 HTTP 200 + 오류 코드/XML | 카카오 파서는 `HTTP 200 && route != null && status 정상 && totalDistance > 0 && totalTime > 0`을 모두 검증(동일 좌표 `<5m`는 호출 전 분기). `TOO_FAR_AWAY`는 `AVAILABLE(0초)`가 아니라 `WalkingResult(status=NEEDS_REVIEW, distanceMeters=null, durationSeconds=null, withinTenMinutes=null)` 반환. 마이홈/공공데이터 파서는 `resultCode == "00"`·JSON 스키마 검증 실패 시 배치 `FAILED`/`PARTIAL`(기존 `ACTIVE` 보존) | `getWalkingRoute`·`requestAnnouncementSync` · #190 `TOO_FAR_AWAY` 회귀 테스트, #189 HTTP 200 오류 바디 격리 테스트 |
| 11. 역할별 도메인·출처 설정 | 카카오 JS 지도 SDK `http://localhost:8080` 렌더링 성공·`127.0.0.1` 차단, 카카오 로그인 콜백 미등록 시 `KOE006`, Resend 샌드박스 `onboarding@resend.dev` | 4개 설정을 불필요하게 하나의 값으로 강제하지 않고 **역할별로 독립 관리**: ① **Spring `SERVICE_ORIGIN`**: 브라우저 웹 앱 출처(CORS·Origin 검증, 로컬 `http://localhost:8080` 또는 Vite `http://localhost:5173`, 운영 프론트 출처) ② **카카오 웹 플랫폼 도메인**: JS 지도 SDK를 로드하는 브라우저 출처 화이트리스트(로컬 `http://localhost:8080`, 필요 시 `localhost:5173` 추가, 운영 프론트 출처) ③ **카카오 Redirect URI**: 인가 코드를 받는 백엔드 콜백 URL(로컬 `http://localhost:8080/api/v1/auth/kakao/callback`, 운영 API 도메인 기준 — 프론트 출처와 분리 가능) ④ **Resend 발신 도메인**: 이메일 `From` 주소의 SPF/DKIM 인증 도메인(예: `mail.<도메인>`, 웹·API 도메인과 독립 가능) | `LOCAL_SETUP.md`·`frontend/docs/integration.md`·`03_보안요구사항.md` · 브라우저 스모크·Origin 403·카카오 콜백 테스트 |

### 정정공고 계보 설계·의사코드·인수 테스트 (V3 · #178·#189·#187)

1. **다단계 계보 관리 (`A → B → C`)**: 정정공고가 수집될 때마다 직전 공고(`before_source_notice_no`)의 `superseded_by_announcement_id`를 새 정정공고 `id`로 연결해 단방향 체인을 유지합니다. 최종 최신 공고는 `superseded_by_announcement_id IS NULL`인 단말 노드(`C`)이며, 조회 시 필요하면 재귀 CTE(최대 깊이 20 + 방문 집합 검사)로 최신 공고를 해석합니다.
2. **서울·경기 분리 공고 일관성**: 다중 지역 공고는 `(MYHOME, pblancId, region)`으로 분리 저장되므로, 정정 연결도 반드시 **같은 `(source, region)`의 직전 공고**에만 수행합니다. DB 복합 FK `(region, superseded_by_announcement_id) REFERENCES announcement(region, id)`가 교차 지역 연결을 최종 차단합니다.
3. **자기 참조·동시 쓰기 순환 참조 방지(트랜잭션·잠금 정책)**: DB `CHECK (superseded_by_announcement_id IS NULL OR superseded_by_announcement_id <> id)`로 자기 참조를 막습니다. `READ COMMITTED` 동시 쓰기(`T1: A→B`와 `T2: B→A` 동시 커밋)로 인한 write-skew 순환을 차단하기 위해, 계보 연결 트랜잭션은 **① `SELECT pg_advisory_xact_lock(hashtext('announcement_lineage:' || :source || ':' || :region))`** 로 동일 `(source, region)`의 계보 쓰기를 직렬화하고 **② 대상 두 행(`prev.id`, `newNotice.id`)을 `ORDER BY id ASC FOR UPDATE`** 로 결정적 순서 잠금(교착 방지)한 뒤 **③ 잠금 획득 후 `reachesInChain(start=newNotice.id, target=prev.id, maxDepth=20)`** 을 재검사합니다. 순환이 감지되면 `CycleReferenceError`로 격리·롤백해 기존 행을 보존하며, 커밋 시 자문 잠금은 자동 해제됩니다.
4. **기존 공고 이력 보존 및 최신 공고 검색 노출**: 대체된 원본(`A`, `B`)은 삭제하거나 `CANCELED_CONFIRMED`로 바꾸지 않습니다. 공개 목록·지도 핀·추천·달력은 `source_status = 'ACTIVE' AND superseded_by_announcement_id IS NULL` 조건(V3 부분 인덱스 사용)으로 최신 공고만 노출하고, 구버전 ID의 상세 조회는 이력 보존과 함께 최신 공고 안내에 활용합니다.
5. **관심 공고·알림 중복 방지**: 원본(`A`) 또는 중간 정정본(`B`)을 즐겨찾기한 회원을 계보 역추적(최대 깊이 20)으로 찾고 회원별로 중복을 제거합니다. 정정 알림의 분류는 `CORRECTED`와 `superseded:{최신 공고 ID}` 또는 `revision:{공고 revision}`으로 표현합니다.
   - #189의 수집·대조 흐름은 공식 정정 기록 또는 추적 가능한 원천 자료를 통해 같은 사건과 대상 공고를 확정합니다. 같은 사건의 두 처리 경로와 재수집은 정규화된 근거 기관과 단일 사건 식별자를 재사용합니다. 공고 ID·revision·내용 지문·수집 시각이 같다는 사실만으로 두 후보를 합치지 않습니다. 근거가 부족한 후보는 수집 이력의 근거를 유지하며 확인할 때까지 알림 처리를 보류합니다.
   - #187은 `CorrectionNotificationStore.store`에 확정 근거를 전달합니다. 회원과 내부 사건 키의 부분 고유 인덱스에 충돌하면 재발송을 예약하지 않습니다. 먼저 저장된 개정 알림에서 동일 사건의 계보를 확인하면 같은 행의 계보 키를 적용합니다. 사건 키는 같고 대상 공고가 다르면 충돌을 반환해 대상을 재확인할 때까지 추가 알림·발송을 보류합니다. 발송 예약은 최초 삽입에서 돌려받은 알림 ID로 같은 트랜잭션에 기록하고 실제 전송은 커밋 후 처리합니다.
6. **정정공고 중복 수집 멱등성**: 동일 정정공고(`B`, `beforePblancId=A`)를 다시 수집했을 때 이미 `A.superseded_by_announcement_id == B.id`이고 `B.notice_fingerprint`가 같으면 `revision`·`updated_at`을 증가시키지 않고 `last_seen_at`만 갱신하며 알림을 재발송하지 않습니다.

```text
linkSupersededNotice(tx, newNotice, beforeSourceNoticeNo):
  if beforeSourceNoticeNo is blank: return NO_OP
  acquireAdvisoryXactLock("announcement_lineage:" + newNotice.source + ":" + newNotice.region)
  prev = findBySourceAndHouseManageNoAndNoticeNo(newNotice.source, beforeSourceNoticeNo, newNotice.region)
  if prev == null: record missing_lineage_warning; return UNLINKED   // 원본 미수집 시에도 신규 정정본은 정상 공개
  if prev.id == newNotice.id: reject SelfReferenceError
  lockRowsInOrderForUpdate(min(prev.id, newNotice.id), max(prev.id, newNotice.id))
  if prev.supersededByAnnouncementId == newNotice.id: return IDEMPOTENT_NO_OP
  if reachesInChain(start=newNotice.id, target=prev.id, maxDepth=20): reject CycleReferenceError
  prev.supersededByAnnouncementId = newNotice.id   // DB 복합 FK(region, superseded_by_announcement_id) 검증
  return LINKED

persistConfirmedCorrection(tx, candidate, confirmedIncident):
  if confirmedIncident is absent: return HELD_FOR_CONFIRMATION
  bookmarkedMembers = findDistinctBookmarkedMemberIds(candidate.affectedNotices)
  for memberId in bookmarkedMembers:
    result = correctionNotificationStore.store(memberId, confirmedIncident, candidate.notice)
    if result is Created(notificationId) and member opted in: reserveEmailDeliveryWithinTransaction(notificationId)
```

| 정정 계보 Fixture / 인수 사례 | 기대 결과 |
| --- | --- |
| 1단계 정정(`21641 → 21665`, 경기도) | `21641.superseded_by_announcement_id = 21665.id`, `21641.source_status`는 `ACTIVE` 유지. `listAnnouncements`에는 `21665`만 노출, `getAnnouncement(21641)`은 이력 조회 가능 |
| 다단계 2-hop 정정(`A → B → C`) | `A→B`, `B→C` 체인 형성. 공개 목록·지도·추천·달력에는 `C`만 노출. `A`와 `B`를 모두 즐겨찾기한 회원에게 `C` 정정 알림은 `event_key=superseded:{C.id}`로 **1건만** 생성 |
| 전국 공고 서울·경기 분리 정정(`19832`) | 서울 정정본은 서울 원본에, 경기 정정본은 경기 원본에 각각 연결. 서울 원본의 `superseded_by_announcement_id`에 경기 ID를 넣는 SQL은 V3 복합 FK 위반으로 실패 |
| 자기 참조(`A→A`), 2-hop 순환(`A→B`, 이후 `B→A`), **동시 2-세션 교차 연결(`T1: A→B` ∥ `T2: B→A`)** | `A→A`는 DB CHECK 위반 거부, `B→A` 및 동시 2-세션 경합은 `pg_advisory_xact_lock` 직렬화 후 체인 검사에서 후행 트랜잭션을 `CycleReferenceError`로 거부·롤백해 순환 0건 보장 |
| 한 사건에서 계보 연결·동일 공고 개정이 함께 발생하고 두 번 동시 처리 | 대상 회원별 `CORRECTED` 알림 1건, 키는 `superseded:{최신 공고 ID}`. 같은 사건의 `revision:{공고 revision}` 행은 0건. 별도의 후속 인플레이스 개정은 자기 revision 키로 한 건 생성 |
| 공고·revision이 같은 별개의 뒤늦은 계보 연결 | 확정 사건 근거가 다르면 개정 알림과 계보 알림을 각각 보존. 분류 키가 같은 별개 계보 사건도 각각 저장 |
| 두 처리 경로의 사건 동일 여부가 미확인 | 알림·메일 발송 예약 0건. 추후 동일 사건으로 확인되면 공통 사건 키로 한 건만 기록 |
| 동일 정정공고 2회 중복 수집 | 2차 수집은 `IDEMPOTENT_NO_OP`로 `revision`·`updated_at` 불변, `last_seen_at`만 갱신, 추가 알림 0건 |
| 3원천 통합·오통합 방지·선(先)LH 후(後)마이홈·청약홈 ID 보존 | ① 확정 근거를 충족한 청약홈·LH 중복 공고만 기존 청약홈 행에 `lh_pan_id` 보강(중복 행 0건) ② **서로 다른 공급 유형 오통합 방지**: 같은 지구·같은 공고일의 `안산신길2 B-1 공공분양`과 `안산신길2 A-6 신혼희망타운`(또는 같은 날 공고된 공공분양 vs 행복주택)을 하나로 통합하지 않음 ③ **원본 vs 정정공고 오통합 방지**: `의정부법조타운 S1` 원본(12/04)과 `[정정공고]`(12/14)를 동일 공고로 덮어쓰지 않고 정정 계보/이력으로 분리 ④ **불확실 후보 자동 통합 차단**: 지구·블록명만 유사하고 확정 근거가 부족한 후보는 자동 통합하지 않고 `UNVERIFIED_MATCH_CANDIDATE` 격리 ⑤ LH로 먼저 저장된 행(`id=501`, 즐겨찾기·알림·정정 계보 연결 상태)에 확정 근거로 일치하는 마이홈·청약홈 공고가 후속 등록돼도 **`id=501` 불변 유지**·즐겨찾기/알림/정정 이력 100% 보존 ⑥ 목록 불변+상세 단독 변경·이전 LH 실패 재시도·24시간 재검증·LH 503 장애 격리(`PARTIAL`) 확인 |
| 첨부문서 형식 정책·저장소·용량 예약 복구 (`#203` 후순위 인수 기준) | ① 동일 `SHA-256` 파일 다중 공고 연결 시 `attachment_blob` 1행만 저장; 동일 내용 HWPX·PDF는 **HWPX만 저장·분석**(`PDF`는 `SKIPPED_DUPLICATE_FORMAT`), 보완 정보가 포함된 파일만 별도 처리; HWP 5.x는 `SKIPPED_UNSUPPORTED_FORMAT` 보류, 이미지 PDF는 0자 감지 후 `NEEDS_REVIEW` ② 8GB 경고, 9.5GB 경계 동시 2건 업로드 시 조건부 원자 예약으로 1건만 성공·1건 `SKIPPED_QUOTA_LIMIT`(우회 0건) ③ **실패·강제 종료·만료 예약·고아 파일 복구**: (a) R2 업로드 예외 시 즉시 `FAILED`+`reserved_bytes` 멱등 해제 (b) `PENDING` 상태 강제 종료 후 `reservation_expires_at` 만료 시 5분 복구 배치가 `HeadObject` 조회 — 미존재면 `FAILED`+예약 회수, 존재·크기 일치면 `STORED`+`reserved→used` 정합 복구, 크기 불일치면 `DeleteObject`+`FAILED`+예약 해제 (c) `FAILED`/`DELETED` 잔존 고아 파일 GC 삭제 및 일 1회 원장 대사 보정 ④ R2 장애·용량 초과 시에도 핵심 공고 수집 및 기존 청약 분석 정상 200 동작 |
| 추가 경계 사례 | #209는 서울과 경기 실제 임의공급 공고를 확보해 공고별 검증 근거로 정상 판정하고, 동일 유형에서 근거를 제거하면 보류함을 확인합니다. #203 없이 기존 규칙 카탈로그에 검증된 근거를 등록하며, 무주택을 요구하지 않은 공고에 주택 보유만으로 탈락을 부여하지 않습니다. 전체·일반·특별 접수 날짜가 같아도 슬롯 분리, 날짜 정정 시 일정 ID 유지, 일반 슬롯 누락/미검증이면 개인 경로 없음. #192는 공고일 전에 취득한 예외 미해당 주택과 공고일 이후 처분 주택이 공존하면 확인된 무주택 미충족, 확인된 주택이 예외이거나 미확인이면 처분 이력 보류. #187·#195·#199는 추정 근거의 문구와 후보 건수 유지 검증. |
| 확장 프로필·납부 일정·개인정보 게이트 백엔드 기반 (#178 저장·공통 검증 인수 및 #183·#184 연결 회귀) | ① 기존 7개 API 및 구버전 프로필 JSON(`clientSchemaVersion` 생략/1) 하위 호환: 최상위·배우자 내부 생략 확장 필드 보존, DB에 v2 중첩 세대원·당첨 데이터 존재 시 `memberKey` 없는 구버전 요청은 `409 STATE_CONFLICT` 반환 및 **기존 데이터·관계 100% 완전 보존** ② 중복·타 회원·삭제된 `memberKey` 참조 DTO 400·복합 FK 차단 ③ 전수 혼인·명의 모순 조합(`SINGLE`/`DIVORCED`/`WIDOWED`+`SPOUSE`/`FIANCE`, `PRE_MARRIED`+`SPOUSE`, `MARRIED`+`FIANCE`) DTO 400 + DB CHECK 거부 ④ 혼인 종료·`spouseResetConfirmed=true` 시 배우자 단독 행·단독 당첨/보유주택 파기 + **본인·배우자 공동 소유(`JOINT_APPLICANT_SPOUSE`) `ownership_needs_reconfirmation=true` 보존**, 일반 수정·생략·구버전 요청의 임의 해제·삭제 차단 및 `homeKey`+`reconfirmationResolution`(4종) 명시 처리 검증 ⑤ `factConfirmationDates` 4종+기준연도 2종 전체 확인 시에만 갱신·미래 400·명시적 `null` 그룹에 `factAsOfDate` fallback 미적용, `announcement.recruitment_type`·`remaining_supply_kind` CHECK(잔여세대이면 세부 구분 필수, 아니면 NULL), `DISPOSED` 원자 처리(2채 중 1채 처분 후 `owns_home` 유지·수량 1 감소·중간 실패 전체 롤백) ⑥ `housing_model_payment_schedule`(`UQ(announcement_id, housing_model_id, installment_order)`·복합 FK·`data_origin` 사용자 가정 차단·금액/날짜 CONFIRMED CHECK·구 리비전 확정 반환 차단) 실제 PostgreSQL 제약·CRUD ⑦ **개인정보 수집 활성화 게이트(`mycheongyak.privacy.sensitive-profile-collection-enabled=false`, `family-profile-collection-enabled=false`)**: 비활성화 상태에서 비회원 임시 입력·회원 프로필·이관 API 직접 호출 우회 입력 400 차단(테스트 프로필에서만 가상 데이터 저장·검증 테스트) ⑧ 비회원→회원 이관 전후 안정 키(`memberKey`/`homeKey`) 및 보유 주택 귀속 유지, 회원 탈퇴 전 테이블 0행 `CASCADE`, 기존 비회원 v1 `EligibilityEvaluator` 회귀 유지 |

```text
parseKakaoWalkingRoute(httpStatus, body, straightMeters):
  if straightMeters < 5: return WalkingResult(AVAILABLE, 0, 0, true)
  if httpStatus == 429 or httpStatus >= 500: throw ExternalTransientError (getWalkingRoute → 503 / search → NEEDS_REVIEW)
  if httpStatus != 200 or body.status != "OK" (e.g. "TOO_FAR_AWAY"):
    return WalkingResult(NEEDS_REVIEW, null, null, null)
  dist = body.route?.properties?.totalDistance; time = body.route?.properties?.totalTime
  if dist == null or time == null or dist <= 0 or time <= 0:
    return WalkingResult(NEEDS_REVIEW, null, null, null)
  return WalkingResult(AVAILABLE, dist, time, time <= 600)
```
