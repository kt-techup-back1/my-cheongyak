# 마이청약 백엔드 학습 가이드

Java·Spring 기초는 배웠지만 실제 프로젝트 경험이 적은 팀원이, 이 문서와 코드 주석만으로 스캐폴딩을 이해하고 자기 기능을 구현하도록 돕는 안내서입니다.

- 실행 방법과 실행 오류 해결은 [개발 환경 설정](LOCAL_SETUP.md), 담당 작업·계약·표본 기대값은 [팀 준비 문서](TEAM_PREPARATION.md), 브랜치·커밋·PR 규칙은 [협업 가이드](GUIDE.md), CI 정책은 [CI/CD 운영 기준](CI_CD.md)에 있습니다. 이 문서는 그 내용을 반복하지 않고 **왜 그렇게 되어 있는지와 코드가 실제로 어떻게 움직이는지**를 설명합니다.
- 규칙의 근거는 `산출물/02_설계문서/`의 승인 문서(ERD, 03 보안 요구사항, 06 청약 규칙, OpenAPI)입니다. 이 문서와 승인 문서가 다르면 승인 문서가 우선이며, 차이를 발견하면 Issue로 알려 주세요.
- 첫 통합 API 7개(공고 목록·상세, 비회원 임시 답변, 자격 분석)는 실제로 동작합니다. 청약홈 수집 결과의 저장·개정·누락·공식 취소 처리도 구현됐지만 정기 실행은 기본으로 꺼져 있습니다. API의 미구현 목록은 첫 통합 OpenAPI의 `x-scaffolding-contract.notImplemented.operationIds`가 기준이며, API가 아닌 수집은 여기에 포함되지 않습니다.

## 목차

1. [폴더 구조](#1-폴더-구조)
2. [앱이 시작되는 과정과 의존성 주입](#2-앱이-시작되는-과정과-의존성-주입)
3. [요청이 DB를 거쳐 응답이 되기까지](#3-요청이-db를-거쳐-응답이-되기까지)
4. [공고 수집 흐름](#4-공고-수집-흐름)
5. [비회원 입력 → 자격 분석 흐름](#5-비회원-입력--자격-분석-흐름)
6. [도메인 규칙 한눈에 보기](#6-도메인-규칙-한눈에-보기)
7. [테스트 작성과 실행](#7-테스트-작성과-실행)
8. [새 API 체크리스트와 404 문제 해결](#8-새-api-체크리스트와-404-문제-해결)
9. [DB 스키마 변경과 Flyway](#9-db-스키마-변경과-flyway)
10. [새 기능을 만들 때 건드리는 파일](#10-새-기능을-만들-때-건드리는-파일)
11. [PR → CI → 병합](#11-pr--ci--병합)
12. [설정 파일 지도와 변경 권한](#12-설정-파일-지도와-변경-권한)
13. [자주 겪는 오류](#13-자주-겪는-오류)
14. [용어집](#14-용어집)
15. [AI 에이전트 개인 지침 및 로컬 자료 설정](#15-ai-에이전트-개인-지침-및-로컬-자료-설정)

## 1. 폴더 구조

```text
src/main/java/kr/co/mycheongyak/
├─ MyCheongyakApplication.java   앱 시작점
├─ common/                        모든 도메인이 함께 쓰는 기반(공통 담당)
│  ├─ ApiException, ApiInput      오류 표현, 입력 검증 도우미
│  ├─ dev/                        개발 프로필 상수, Swagger 문서 가공
│  ├─ security/                   보안 설정(ApiSecurity), 개인 경로 필터
│  └─ web/                        오류 응답 형식, /error 처리, 예외 → 응답 변환
├─ housing/                       공고 도메인
│  ├─ web/                        Controller (HTTP 입출력)
│  ├─ application/                Service (업무 규칙, 트랜잭션)
│  └─ persistence/                Entity, Repository (DB 매핑)
├─ member/guest/                  비회원 임시 입력 도메인
├─ eligibility/                   자격 분석 도메인
└─ integration/cheongyakhome/     외부(청약홈) 연동 – 조회·변환·수집 실행
src/main/resources/
├─ application.yml                설정
├─ db/migration/V1__…, V2__…      Flyway 스키마 이력 (수정 금지)
└─ reference/residence-codes.properties  행정구역 코드표
src/test/java                     단위 테스트 (DB 없이)
src/integrationTest/java          통합 테스트 (Testcontainers PostgreSQL)
fixtures/                         공용 표본: munrae.sql, local-samples.sql, s03.json, s06.json
```

각 도메인은 `web → application → persistence` 세 층으로 나뉩니다. 식당에 비유하면 web은 주문을 받는 홀 직원, application은 조리 규칙을 아는 주방장, persistence는 창고 관리자입니다. 홀 직원이 창고에 직접 들어가지 않듯, Controller는 Repository를 직접 부르지 않습니다. 이 규칙은 `ArchitectureTest`가 자동으로 검사합니다.

```mermaid
flowchart LR
    subgraph eligibility
        EW[web] --> EA[application] --> ED[domain]
    end
    subgraph member.guest
        GW[web] --> GA[application] --> GP[persistence]
    end
    subgraph housing
        HW[web] --> HA[application] --> HP[persistence]
    end
    subgraph integration
        IC[cheongyakhome]
    end
    EA -->|Service만 호출| GA
    EA -->|Service만 호출| HA
    IC -->|AnnouncementImportService| HA
```

다른 도메인의 데이터가 필요하면 그 도메인의 **Service 메서드**를 부릅니다(예: 자격 분석 → `AnnouncementQueryService.requireEligibilitySource`). 다른 도메인의 Entity·Repository를 쓰면 상대 테이블 구조가 바뀔 때 내 기능도 함께 깨지기 때문입니다.

## 2. 앱이 시작되는 과정과 의존성 주입

```mermaid
sequenceDiagram
    participant M as main()
    participant S as Spring
    participant F as Flyway
    participant H as Hibernate
    M->>S: SpringApplication.run
    S->>S: kr.co.mycheongyak 아래 @Component·@Service·@RestController 스캔
    S->>S: 활성 프로필 확인 (@Profile 조건에 맞는 Bean만 생성)
    S->>F: (local·테스트) V1, V2 마이그레이션 적용
    S->>H: Entity와 실제 테이블 비교 (ddl-auto: validate)
    S->>S: 생성자 주입으로 Bean 연결, 보안 필터 체인 구성
    S-->>M: 웹 서버 시작 (기본 8080)
```

**의존성 주입(DI)이 필요한 이유** · Controller가 `new AnnouncementQueryService(new ...Repository())`처럼 직접 만들면, 테스트에서 가짜 Repository로 바꿀 방법이 없고 객체 생성 순서도 직접 관리해야 합니다. Spring은 시작할 때 필요한 객체(Bean)를 한 번 만들어 두고, 생성자의 매개변수 타입을 보고 알맞은 Bean을 넣어 줍니다. 이 프로젝트는 모든 곳에서 **생성자 주입**을 씁니다. 필드를 `final`로 둘 수 있고, 테스트에서는 `new AnnouncementQueryService(mock(AnnouncementRepository.class))`처럼 가짜를 직접 넣을 수 있습니다(`AnnouncementQueryServiceTest` 참고).

**프로필** · 같은 코드를 상황별로 다르게 띄우는 스위치입니다. 정확한 의미는 `ScaffoldingProfiles.java` 주석에 표로 정리되어 있습니다. 요약하면 `local`·`shared-dev`·`development`·`test`에서만 미구현 API(501)와 아직 공개하지 않은 회원·관리자 경로가 켜지고, `demo`가 섞이거나 프로필이 없으면 더 엄격하게 동작합니다. 비회원 임시 답변·자격 분석은 `GUEST_API_ENABLED` 설정으로 열며 개발·`demo`는 기본 켜짐, 운영은 기본 꺼짐입니다. 추천·자격 요약·가점·시설·도보 경로도 같은 설정을 따르지만 개발·`demo`에서만 열립니다. 구현이 끝난 가입·로그인·재발급·로그아웃은 개발·`demo`에서 열리고, 운영은 `SIGN_IN_ENABLED=true`를 설정해야 열립니다. 단, 개발용 `gradlew bootRun`은 프로필을 지정하지 않으면 `local`로 실행합니다(`build.gradle`).

**DB 설정 검사** · DB에 연결하기 전에 `common/config/DatabaseSettingsCheck`가 접속 주소·계정의 흔한 실수를 확인하고, 문제가 있으면 원인과 해결 방법을 알려 주며 시작을 멈춥니다.

## 3. 요청이 DB를 거쳐 응답이 되기까지

실제로 동작하는 대표 예제인 공고 상세 조회입니다. 새 API는 이 흐름을 그대로 본떠 만듭니다.

```mermaid
sequenceDiagram
    autonumber
    participant B as 브라우저
    participant SF as 보안 필터(ApiSecurity)
    participant C as AnnouncementController
    participant Q as AnnouncementQueryService
    participant R as AnnouncementRepository
    participant DB as PostgreSQL
    B->>SF: GET /api/v1/announcements/1024
    SF->>SF: 등록된 경로인가? (미등록이면 404)
    SF->>C: 통과
    C->>C: ApiInput.id("1024") 형식 검사 (틀리면 400)
    C->>Q: getAnnouncement(1024)
    Q->>Q: @Transactional(readOnly) 시작
    Q->>R: findById(1024)
    R->>DB: SELECT … FROM announcement WHERE id = ?
    DB-->>R: 행
    Q->>DB: 공급·단지·주택형·일정 지연 로딩 (같은 트랜잭션)
    Q-->>C: AnnouncementDetail (Entity가 아닌 응답용 record)
    C-->>B: 200 JSON (Jackson이 record를 JSON으로 변환)
```

오류는 어디서 나든 `ApiException` → `ApiExceptionHandler` → `{"code": "...", "message": "..."}` 한 가지 형식으로 나갑니다. 예외 메시지·SQL·스택은 응답에 절대 넣지 않습니다(`databaseFailureDoesNotLeakInternalDetails` 테스트가 확인).

**Entity를 그대로 응답하지 않는 이유** · Entity는 DB 구조, 응답 DTO(`AnnouncementDetail`)는 API 계약입니다. 둘을 분리해야 테이블 열을 추가해도 API가 의도치 않게 바뀌지 않고, 트랜잭션이 끝난 뒤 지연 로딩이 터지는 문제도 피합니다. 1차 감사에서 상세 조회의 `@Transactional`을 지우는 변형(M7)을 넣자 지연 로딩 실패로 500이 났고, 통합 테스트가 이를 잡았습니다.

## 4. 공고 수집 흐름

> 조회(`CheongyakHomeClient`)·변환(`CheongyakHomeMapper`)·완전성 판정(`AnnouncementSyncJob`)·저장(`AnnouncementImportService`)이 구현됐습니다. 정기 실행은 기본으로 꺼져 있습니다(`my-cheongyak.cheongyakhome.sync-enabled`). 정기 실행은 공식 취소 근거를 넘기지 않으므로, 취소 확정은 검토한 근거를 `AnnouncementSyncJob.sync`에 직접 전달할 때만 일어납니다(첫 통합에는 이를 호출하는 API가 없습니다).

```mermaid
flowchart LR
    A[CheongyakHomeClient<br/>외부 API 호출] --> B[CheongyakHomeMapper<br/>우리 형식으로 변환·검증]
    B --> C[AnnouncementSyncJob<br/>범위·완전성 묶기]
    C -->|AnnouncementBatch| D[AnnouncementImportService.apply<br/>공고 단위 트랜잭션]
    D --> E[(PostgreSQL)]
```

상태 전이(S06 기대값, `fixtures/s06.json`):

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: 최초 수집 (revision 1)
    ACTIVE --> ACTIVE: 같은 내용 반복·부분 실패·중복·범위 밖 (revision 유지)
    ACTIVE --> MISSING_UNCONFIRMED: 범위 내 완전 수집에서 누락 (revision 증가)
    MISSING_UNCONFIRMED --> ACTIVE: 재등장 (revision 증가)
    ACTIVE --> ACTIVE: 날짜 정정 (revision 증가, 일정 ID 유지)
    ACTIVE --> CANCELED_CONFIRMED: 공고 전체 공식 취소 + 근거 (revision 증가)
    MISSING_UNCONFIRMED --> CANCELED_CONFIRMED: 공고 전체 공식 취소 + 근거 (revision 증가)
    CANCELED_CONFIRMED --> CANCELED_CONFIRMED: 취소 후 단순 재등장 (상태 유지)
```

핵심은 **확실할 때만 상태를 바꾼다**는 것입니다. 응답이 일부만 왔는데 "없어졌다"고 처리하면 멀쩡한 공고가 사라집니다. 특정 공급만 취소된 경우에도 공고 전체는 ACTIVE로 남습니다.

## 5. 비회원 입력 → 자격 분석 흐름

자격 분석 API가 열린 환경에서는 요청마다 최신 비회원 초안과 공고 개정을 읽고, 회원과 같은 분석(`MemberEligibilityService`)으로 판정합니다. 공식 취소 또는 출처 미확인 공고는 평가 없이 사유와 빈 조건 목록을 반환합니다.

```mermaid
sequenceDiagram
    participant B as 브라우저
    participant G as GuestDraftController
    participant GS as GuestDraftService
    participant E as EligibilityService
    participant M as MemberEligibilityService
    B->>G: POST /api/v1/guest/draft (답변 JSON)
    G->>G: 본문 검증 (GuestAnswersRequest → Validator, 틀리면 400)
    G->>GS: 저장 (토큰 해시, 만료 = 지금 + 168시간)
    GS-->>B: 201 + 쿠키
    B->>E: POST …/supplies/2050/eligibility (쿠키, EligibilityController 경유)
    E->>GS: requireActiveAnswers(쿠키) – 없거나 만료면 404
    E->>M: analyzeSupply(비회원 답변, 공고, 공급, 주택형, 명의) – 회원과 같은 분석
    M->>M: 공고 조합 확인(없으면 404) → 취소·출처 확인 → 조건별 판정
    M-->>E: 분석 결과
    E-->>B: 200 (조건별 MET / NOT_MET / NOT_ANSWERED / UNKNOWN, 종합 MET / NOT_MET / NEEDS_REVIEW)
```

개인 경로(초안, 자격 분석)는 Controller에 닿기 전에 `PersonalRequestFilter`가 응답 캐시 금지(no-store), 쓰기 요청의 정확한 Origin 확인(아니면 403), CSRF 처리를 먼저 합니다. 그래서 Controller 코드에는 보안 검사를 다시 넣지 않습니다.

## 6. 도메인 규칙 한눈에 보기

| 개념 | 의미와 주의점 | 자세한 위치 |
| --- | --- | --- |
| 공고 → 단지 → 주택형, 공고 → 공급 | 한 공고에 단지·공급(일반·특별)이 여러 개. 주택형은 단지에 속하지만 소속이 불명확하면 `notice_complex_id`가 null이며 추정하지 않음 | `AnnouncementDetail`, ERD |
| 일반공급 / 특별공급 | 공급 세부 유형(`GENERAL`, `NEWLYWED` 등)에서 파생. 한 공고에 같은 유형은 하나 | `NoticeSupply`, 06 청약 규칙 |
| 기준일 | 자격 판단 날짜는 **공식 공고일**. 예: S03 공고일 2026-11-13 | `EligibilitySource`, S03 |
| MET / NOT_MET / NOT_ANSWERED / UNKNOWN | 충족 / 미충족 / 사용자가 답하지 않음(키 생략 또는 null) / 판단 불가(근거 부족) | `ConditionCheck`, 06 청약 규칙 151행 |
| null / 0 / 미답변 / 누락 | 세대 수 0은 "0세대 확인", null은 "모름". 원천에서 받지 못한 필드는 `missingFields`에 기록 | `NoticeQuantity`, `AnnouncementDetail` |
| 원천 데이터 vs 서비스 데이터 | 원천 키(`house_manage_no`, `notice_no`)와 원문 URL은 근거, ID·revision은 우리 서비스가 부여 | V2 마이그레이션, ERD |
| revision | 공고 내용·상태가 의미 있게 바뀔 때만 증가. 자격 결과에 어떤 버전으로 판단했는지 기록 | `AnnouncementImportService` |
| 비회원 초안 소유·만료 | 쿠키 토큰의 해시로 소유 확인, 최초 저장 후 168시간 만료, 교체해도 연장 없음 | `GuestDraftService`, 03 보안 요구사항 |
| 잘못된 판정 방지 | 미입력은 NOT_ANSWERED, 근거가 부족하면 UNKNOWN. 근거 없이 NOT_MET으로 단정하지 않음 | `MemberEligibilityService`, `EligibilityResult` |

## 7. 테스트 작성과 실행

```powershell
.\gradlew.bat test                                  # 단위 테스트 + ArchUnit (Docker 불필요)
.\gradlew.bat test --tests '*NoticeLinksTest'       # 테스트 하나만
.\gradlew.bat integrationTest                       # 통합 테스트 (Docker 필요)
.\gradlew.bat clean check assemble                  # PR 전 전체 검사
```

**Given / When / Then** · 모든 테스트는 "준비(Given) → 실행(When) → 확인(Then)" 세 부분으로 읽습니다. 예를 들어 `AnnouncementQueryServiceTest`는 "Repository가 빈 결과를 주도록 준비 → `getAnnouncement(42)` 호출 → RESOURCE_NOT_FOUND 확인"입니다.

| 부분 | 무엇을 쓰나 | 자주 하는 실수 |
| --- | --- | --- |
| Given | 입력값, fixture·DB 행, 고정 시계, Mock이 돌려줄 값 | 다른 테스트가 넣은 데이터에 기대기 |
| When | 확인하려는 메서드나 API 호출. 한 번에 하나의 행동 | 준비 호출과 확인 대상을 섞기 |
| Then | 반환값, 상태 코드와 오류 `code`, 예외, DB 상태, 호출되지 않아야 할 대상 | 예외가 없다는 것만 보고 통과시키기 |

**스켈레톤 채우는 순서** · 담당 테스트에는 메서드마다 `// Given:` `// When:` `// Then:` 주석이 있습니다. 클래스 상단의 "공통 준비"도 함께 읽습니다.

1. 지금 구현하는 TODO 번호의 메서드 하나를 고릅니다.
2. 주석 순서대로 코드를 씁니다. "합의 필요"라고 적힌 값은 추측하지 말고 담당자와 정한 뒤 주석도 고칩니다.
3. `fail()`과 `@Disabled`를 지우고 그 테스트만 실행합니다. 구현 전에는 미구현 상태나 기대값 불일치로 실패해야 정상입니다.
4. 구현해서 통과하면 [협업 가이드 11절](GUIDE.md#todo-작성과-관리)의 "테스트를 완성했을 때"대로 정리합니다.

| 종류 | 도구 | 언제 쓰나 | 예시 |
| --- | --- | --- | --- |
| 단위 | JUnit 5, AssertJ | 분기·경계값 로직 | `ApiInputTest`, `GuestAnswersValidatorTest` |
| 단위 + Mock | Mockito | 다른 계층을 가짜로 바꿔 내 로직만 | `AnnouncementQueryServiceTest` |
| 구조 | ArchUnit | 패키지 의존 규칙 | `ArchitectureTest` |
| 통합 | Spring Boot Test, Testcontainers | 실제 HTTP·보안·SQL·제약 | `FirstIntegrationTest` |
| 마이그레이션 | Flyway API, Testcontainers | 기존 데이터 보존 | `AnnouncementMigrationTest` |

**경계값을 고르는 법** · 규칙이 바뀌는 바로 그 지점과 그 양옆을 고릅니다. 예치금 기준이 3,000,000원이면 3,000,000원과 2,999,999원, 크기 상한이 1024바이트면 1024와 1025입니다. 테스트 이름에는 "무엇을 확인하는지"를 영어 문장으로 씁니다(`rejectsInvalidPublicIds`).

**커버리지가 높아도 안전하지 않은 이유(Mutation 이야기)** · 1차 감사 때 줄 커버리지는 90%였지만, 코드를 일부러 망가뜨리는 변형(Mutation) 8개 중 6개가 테스트를 통과해 버렸습니다. 코드를 "실행"만 하고 결과를 제대로 "확인"하지 않았기 때문입니다. 이후 확인(assert)을 보강해 지금은 8개 모두 잡힙니다.

| 변형 | 내용 | 지금 잡는 테스트 |
| --- | --- | --- |
| M1 | 링크 호스트 검사 무력화 | `NoticeLinksTest`, `FirstIntegrationTest` |
| M2 | 취소 URL을 상태와 무관하게 노출 | `FirstIntegrationTest` |
| M3 | 단지 미배정 주택형을 항상 빈 배열로 | `FirstIntegrationTest` (JSON 전체 비교) |
| M4 | 누락 필드의 field/cause 뒤바꿈 | `FirstIntegrationTest` (JSON 전체 비교) |
| M5 | 모든 프로필에서 개발 경로 개방 | `ScaffoldingProfileIntegrationTest` |
| M6 | 공급 정렬을 DESC로 | `FirstIntegrationTest` |
| M7 | 상세 조회 트랜잭션 제거 | `FirstIntegrationTest` (500) |
| M8 | Origin `"null"` 허용 | `PersonalRequestFilterTest` |

내 테스트를 점검하는 간단한 방법: 구현 코드의 조건 하나(`<`를 `<=`로 등)를 잠깐 바꿔 보고 테스트가 실패하는지 확인한 뒤 되돌립니다. 실패하지 않으면 확인이 부족한 것입니다.

**통합 테스트가 실패할 때** · Docker가 켜져 있는지 → 실패 메시지의 기대값·실제값 → 응답 본문의 `code` → 관련 Controller·`ApiSecurity`·마이그레이션 순서로 봅니다. 기대값을 고쳐서 통과시키는 것은 마지막 수단이며, 계약(OpenAPI)과 담당자 합의가 먼저입니다.

## 8. 새 API 체크리스트와 404 문제 해결

### 왜 등록하지 않으면 404가 나나요?

`ApiSecurity`는 **명시적으로 허용한 경로만 통과**시키고 나머지는 모두 거부합니다(deny-by-default). 새 Controller를 만들어도 `ApiSecurity`에 경로를 등록하지 않으면 요청은 Controller에 도달하기 전에 거부됩니다. 이때 존재하지 않는 경로와 똑같이 404를 돌려주는데, 공격자에게 "이 경로는 있지만 막혀 있다"는 정보를 주지 않기 위해서입니다. 그래서 개발자 입장에서는 "Controller를 분명히 만들었는데 404"처럼 보입니다. 반대로 등록은 했지만 현재 프로필에서 막히는 경로(개발 프로필 밖의 개인 경로, `demo` 프로필의 공고 목록 등)는 403입니다.

```mermaid
flowchart TD
    R[요청] --> A{ApiSecurity에<br/>허용 규칙이 있나?}
    A -- 없음 --> N[404 RESOURCE_NOT_FOUND<br/>Controller까지 가지 않음]
    A -- 있음 --> P{@Profile 조건에 맞아<br/>Controller Bean이 있나?}
    P -- 없음 --> N2[404 매핑 없음]
    P -- 있음 --> C[Controller 실행]
```

### 새 API 체크리스트

1. **계약 먼저** · OpenAPI(첫 통합 7개는 `openapi-first-integration.yaml`, 나머지는 `openapi.yaml`)에 경로·메서드·응답이 정의되어 있는지 확인합니다. 없으면 구현 전에 계약을 먼저 합의합니다.
2. **Controller** · 담당 도메인의 `web` 패키지에 만들고, 같은 도메인의 Service만 부릅니다. 로그인한 회원은 `@AuthenticationPrincipal AuthenticatedMember member`로만 받고 Service에는 `member.memberId()`를 넘깁니다. 요청 본문·쿼리·경로에서 회원 ID를 받지 않습니다([보안 요구사항](../산출물/02_설계문서/03_보안요구사항.md) "인증 정보 수신").
3. **보안 등록** · `common/security/ApiSecurity.java`의 `authorizeHttpRequests`에 새 경로(필요하면 HTTP 메서드까지)를 허용 규칙으로 추가합니다. 공개 조회인지, 개인 데이터인지(개인이면 `personal` 묶음과 같은 Origin·CSRF·no-store 처리 대상), 개발 프로필 한정인지를 PR에 적습니다. `security/` 변경은 CODEOWNERS 리뷰 대상이며, **기존 정책 자체(개인 경로의 Origin·CSRF·no-store, 미등록 경로 거부)는 바꾸지 않습니다.** POST·PUT·DELETE 같은 쓰기 API는 CSRF 처리 방식도 공통 담당과 정한 뒤 등록합니다.
4. **통합 테스트** · 허용되어야 하는 요청(예: 200)과 거부되어야 하는 요청(잘못된 입력 400, 다른 프로필에서 403·404, 개인 경로면 잘못된 Origin 403)을 모두 씁니다. `FirstIntegrationTest`와 `ScaffoldingProfileIntegrationTest`의 방식을 따르고, 승인 예시와 실제 응답을 비교하는 테스트와 중복 저장 같은 제약 위반 처리는 [10절 공통 구현 규칙](#공통-구현-규칙)대로 포함합니다.
5. **문서** · 501을 없앴다면 해당 계약 파일의 `x-scaffolding-contract.notImplemented.operationIds`에서 해당 operationId를 빼고 `DevelopmentDocsControllerTest`의 기대 목록을 함께 갱신합니다. 시연(demo)에서도 보여 줄 API라면 `x-scaffolding-contract.demo.operationIds`에 operationId를 더하고 `ApiSecurity`가 demo에서도 그 경로를 열게 합니다. 구현이 끝나도 이 목록에 넣기 전에는 시연 Swagger에 나오지 않으며, 문서와 실제 접근 범위가 다르면 `ScaffoldingProfileIntegrationTest`가 실패합니다.
6. **실행 확인** · `.\gradlew.bat check` 후 로컬 실행해 실제 응답을 한 번 확인합니다.

### 404가 날 때 확인 순서

1. **URL** · 경로 철자, 끝의 `/`(`/api/v1/announcements/1024/`는 다른 경로라 404), `/api/v1` 접두사, 경로 변수 이름을 확인합니다.
2. **Controller 매핑** · `@GetMapping`·`@PostMapping`의 경로와 HTTP 메서드가 요청과 같은지, 클래스의 `@RequestMapping` 접두사와 합쳐진 최종 경로를 확인합니다.
3. **프로필** · Controller에 `@Profile(ScaffoldingProfiles.DEVELOPMENT)`가 있으면 `local`·`test` 등으로 실행했는지 확인합니다. 시작 로그의 활성 프로필 줄(`… profile is active: "local"`)을 봅니다.
4. **보안 설정** · `ApiSecurity`에 그 경로와 메서드가 허용되어 있는지 확인합니다. 위 3개가 맞는데 404라면 대부분 여기입니다.
5. **패키지 위치** · Controller가 `kr.co.mycheongyak` 아래에 있어야 Spring이 찾습니다.

## 9. DB 스키마 변경과 Flyway

### Flyway가 하는 일

DB 테이블 구조 변경을 `V번호__설명.sql` 파일로 기록하고, DB에 아직 적용되지 않은 파일만 번호 순서대로 실행합니다. 적용 이력은 DB의 `flyway_schema_history` 테이블에 파일 내용의 체크섬과 함께 남습니다. 모두가 같은 파일을 같은 순서로 적용하므로 팀원 PC·테스트·공용 DB의 구조가 같아집니다.

현재 마이그레이션:

- `V1__first_integration.sql` · 공고, 단지, 주택형, 공급, 주택형별 수량, 일정, 수집 배치, 비회원 초안 테이블. 수량 상태와 세대 수의 일치(CHECK), 일정 종료일 ≥ 시작일, 같은 공고 안에서만 연결되는 복합 FK를 DB가 직접 지킵니다.
- `V2__protect_announcement_source_evidence.sql` · 원천 키의 공백 금지, 그리고 `CANCELED_CONFIRMED`이면 원천 키가 일치하는 완전한 취소 근거(JSON)를 요구하는 제약. 규칙을 어기는 기존 행이 있으면 V2 전체가 실패하고 아무것도 바뀌지 않습니다(`AnnouncementMigrationTest`).
- `V4__profile_replace_persistence_support.sql` · 프로필 전체 교체용 영속성 지원(#246). 세대원 `owns_home_previously` 이름 통일과 세대원·보유 주택 정렬 UNIQUE의 `DEFERRABLE INITIALLY IMMEDIATE` 전환(`ProfileReplaceMigrationTest`).

### 누가 바꾸나요? (2026-12-15 결정)

ERD, Flyway 마이그레이션, JPA Entity·연관관계, Repository·쿼리(파생 쿼리·JPQL·Native), 인덱스·제약은 **김한욱이 전담**합니다. 팀원은 만들어진 Repository와 다른 도메인의 `application` 공개 메서드로 비즈니스 로직을 구현합니다. 한 사람이 맡는 이유는 테이블·제약·쿼리가 모든 기능에 걸쳐 있어 여러 사람이 동시에 바꾸면 번호 충돌, 제약 불일치, 같은 데이터를 다르게 읽는 쿼리가 생기기 때문입니다.

- 전체 MVP 신규 테이블은 `V3`(#178)에서 한 번에 만듭니다. 테이블 정의는 [ERD 6절](../산출물/02_설계문서/02_ERD_스키마정의서.md)입니다.
- 새 쿼리·Entity·컬럼·제약이 필요하면 [협업 가이드 "DB와 영속성 변경 요청"](GUIDE.md#db와-영속성-변경-요청)에 따라 요청합니다. 기다리는 동안에는 Service 단위 테스트에서 Repository를 Mock으로 대신해 로직을 먼저 만들 수 있습니다.
- `persistence/` 패키지와 `db/migration/`은 CODEOWNERS 리뷰 대상입니다.

### 규칙

1. **이미 공유된 파일(V1, V2)은 절대 수정하지 않습니다.** 주석 한 줄만 바꿔도 체크섬이 달라져, 이미 적용한 모든 DB에서 앱 시작 시 검증이 실패합니다. 고칠 내용이 있으면 새 버전 파일로 추가합니다.
2. **번호는 순차 정수만 씁니다:** `V3__…`, `V4__…`, `V5__…`. 날짜형(`V20261209_1__…`)은 섞지 않습니다.
3. **번호는 미리 예약합니다.** 스키마 변경이 필요하면 PR 전에 스키마 담당(김한욱)에게 다음 번호를 받습니다. 같은 번호를 두 사람이 쓰면 나중에 병합된 쪽이 충돌합니다.
4. **로컬 → 통합 테스트 → 병합 → 공용 적용** 순서를 지킵니다.

### 번호 방식을 섞으면 왜 깨지나요?

Flyway는 버전을 숫자로 비교합니다. `V20261209_1`은 20261209.1로 읽혀 `V3`보다 훨씬 큽니다.

```mermaid
sequenceDiagram
    participant DB as 공용 DB
    Note over DB: V1, V2 적용됨
    DB->>DB: 팀원 A의 V20261209_1 적용 (최신 버전 = 20261209.1)
    Note over DB: 팀원 B의 V3 병합
    DB--xDB: V3가 20261209.1보다 작음 → "이미 지난 버전인데 적용 안 됨"<br/>기본 설정에서 검증 실패, 앱 시작 불가
```

이 상태를 고치려면 순서 무시 옵션을 켜거나 이력을 수동으로 손봐야 하는데, 둘 다 공용 DB에서 위험합니다. 그래서 처음부터 한 가지 방식만 씁니다.

### 스키마 변경 절차

아래는 스키마 담당(김한욱)이 따르는 절차입니다. 팀원은 1번의 요청까지만 합니다.

1. 변경 요청 이슈에서 다음 번호(V3 다음은 V4)와 변경 내용을 확정합니다. ERD 문서 변경이 필요하면 같은 PR에 넣거나 병합 직후에 반영합니다.
2. `src/main/resources/db/migration/V4__짧은_설명.sql`을 추가합니다. 기존 데이터가 있다고 가정하고, 제약 추가가 기존 행 때문에 실패할 수 있는지 생각합니다.
3. Entity를 수정합니다(`ddl-auto: validate`가 테이블과 맞는지 검사).
4. 로컬: `docker compose up -d --wait db` 후 `local` 프로필로 실행해 시작 로그에서 V3 적용을 확인합니다. 로컬 DB를 처음부터 다시 만들려면 `docker compose down -v`(내 PC 데이터만 삭제).
5. `.\gradlew.bat integrationTest`로 Testcontainers의 새 DB에 V1부터 새 버전까지 순서대로 적용되는지 확인합니다. 기존 데이터를 바꾸는 변경이면 `AnnouncementMigrationTest` 방식의 테스트를 추가합니다.
6. PR을 올립니다. `db/migration/` 변경은 CODEOWNERS 리뷰 대상입니다.
7. `develop`에 병합된 뒤 **스키마 담당 1인이** 공용 `shared-dev` Supabase에 적용합니다. 팀원은 공용 DB에 직접 적용하지 않습니다(`shared-dev`는 Flyway 자동 적용이 꺼져 있음).
   - 적용은 관리자 계정(`postgres`)으로만 합니다. 접속 정보는 개발용 `.env.shared-dev`와 분리해 `.env.shared-admin`(Git 제외, 내 PC에만)에 두고 한 번만 지정합니다.
     `./gradlew bootRun --args="--spring.profiles.active=shared-dev --spring.flyway.enabled=true --spring.config.import=optional:file:.env.shared-admin[.properties]"`
     (Windows는 `.\gradlew.bat`). 앱이 쓰는 Flyway 설정과 마이그레이션 파일을 그대로 쓰려고 `bootRun`을 씁니다. 다만 웹 서버도 `postgres` 권한으로 함께 뜹니다(접속은 `127.0.0.1`만). 로그에서 `Successfully applied`나 `up to date`를 확인하면 바로 `Ctrl+C`로 끄고, 실행 중에는 Swagger·API를 열지 않습니다. 웹 서버 없이 띄우는 `--spring.main.web-application-type=none`은 `ApiSecurity`가 `HttpSecurity` 빈을 요구해 기동에 실패하므로 쓰지 않습니다(2026-12-11 확인).
   - 새 테이블은 `scripts/prod/01-grants.sql`의 운영 목록에 필요한 DML과 함께 추가합니다(빠지면 `integrationTest`가 실패합니다). 개발 계정(`my_cheongyak_dev`)은 `postgres`가 만드는 테이블의 조회·추가·수정·삭제 권한을 자동으로 받으므로 목록에 추가하거나 `01-grants.sql`을 다시 실행할 필요가 없습니다.
   - 적용 뒤 `scripts/shared-dev/02-verify-admin.sql`로 권한을 점검합니다(읽기 전용). 개인 계정으로 접속해 `03-verify-as-dev.sql`을 실행하면 허용·거부 동작을 직접 확인할 수 있습니다(변경은 모두 `ROLLBACK`).
   - 개인 계정의 비밀번호는 평문 대신 SCRAM 검증값으로 설정합니다. 서버가 DDL을 로그에 남기므로 `ALTER ROLE … PASSWORD '평문'`을 쓰지 않습니다.

## 10. 새 기능을 만들 때 건드리는 파일

처음에는 기존 Controller → Service → Repository 흐름을 따라가고, 같은 정책을 여러 곳에서 구현할 때 공통 코드를 확인합니다.
값의 종류가 확정되었으면 타입으로, 저장 시 반드시 지켜야 하는 조건은 DB 제약으로 보호합니다.
호출 경계를 바꾸거나 제약을 추가했다면 잘못된 입력이나 의존성이 실제로 거절되는 테스트를 함께 확인합니다.

| 단계 | 파일 | 확인 |
| --- | --- | --- |
| 계약 확인 | OpenAPI, 06 청약 규칙, ERD, `TEAM_PREPARATION.md` 작업 표 | 입력·출력·실패 코드 |
| 테스트 먼저 | `src/test/...`(단위), `src/integrationTest/...`(통합) | Given/When/Then 기대값 |
| DB | 제공된 `persistence/` Repository 사용. 새 쿼리·컬럼은 김한욱에게 요청 | 9절 "누가 바꾸나요?" |
| 업무 로직 | `application/` Service | 다른 도메인은 Service로만 |
| HTTP | `web/` Controller | 입력은 `ApiInput`, 오류는 `ApiException` |
| 보안 | `common/security/ApiSecurity.java` | 8절 체크리스트 |
| 문서 | Javadoc. 그 밖의 문서는 PR 본문의 "문서에 반영할 점"에 적기(김한욱이 반영) | 코드와 주석 일치 |

### 공통 구현 규칙

담당자마다 같은 상황을 다르게 구현하지 않도록 정한 두 가지 규칙입니다. 기능 PR을 올리기 전에 읽습니다.

#### 1. DB 제약 위반은 Service가 계약 오류로 바꿉니다

`UNIQUE` 같은 제약은 "같은 요청이 동시에 두 번 들어오는" 경우까지 막는 마지막 방어선입니다. 먼저 조회해서 있으면 거절하는 검사만으로는 두 요청이 동시에 통과하므로, 최종 판정은 DB 제약이 합니다. 그런데 제약 위반 예외를 아무도 잡지 않으면 `DataIntegrityViolationException`이 그대로 올라가 500이 되고, 사용자 잘못인 중복이 서버 오류로 보입니다.

| 위반 | 의미 | 처리 | 응답 |
| --- | --- | --- | --- |
| `UNIQUE` | 사용자 요청이 만든 중복(이미 있음) | Service가 예외를 잡아 `ApiException`으로 변환 | 409. 계약에 전용 코드가 있으면 그 코드(`GUEST_DRAFT_EXISTS`, `PROFILE_EXISTS`). 없으면 임의 코드를 쓰지 말고 계약에 먼저 추가합니다(아래 마지막 항목) |
| `UNIQUE` | 수집 배치를 다시 실행해 생긴 중복 | 오류가 아닙니다. `ON CONFLICT DO NOTHING`·`DO UPDATE`로 정상 흐름에서 처리하고 건수만 기록 | HTTP 응답 없음 |
| `FK`·`CHECK`·`NOT NULL` | 입력 검증과 존재 확인을 통과했는데 도달한 것이므로 서버 결함 | 변환하지 않고 그대로 올립니다 | 500. 존재하지 않는 대상은 제약 전에 Service가 확인해 404로 응답 |

계층별 역할은 다음과 같습니다.

- **persistence(Repository)**: 변환하지 않습니다. `ON CONFLICT DO NOTHING`을 쓰면 영향 행 수(0이면 충돌)만 돌려줍니다.
- **application(Service)**: 제약이 어떤 업무 규칙인지 아는 유일한 계층이므로 여기서만 잡습니다. 저장 호출 하나만 `try`로 감싸고, 제약이 둘 이상이면 제약 이름으로 구분합니다. 영향 행 수 0이 무엇을 뜻하는지(예: 토큰 해시 충돌인지, 이미 있는 초안인지) 주석으로 적고 그 뜻에 맞는 코드를 씁니다.
- **web(Controller)**: 잡지 않습니다. `ApiExceptionHandler`가 `ApiException`만 응답으로 바꿉니다.
- PostgreSQL은 문장 오류가 나면 같은 트랜잭션을 더 쓸 수 없습니다. 잡은 뒤에는 같은 트랜잭션에서 다른 조회를 하지 말고 바로 `ApiException`을 던져 롤백합니다.
- 응답 메시지는 계약 문구 그대로 쓰고, 제약 이름·SQL·입력값을 응답과 로그에 넣지 않습니다(서버 오류 로그는 `ApiErrorController`가 요청 메서드·경로, 근본 원인 타입, SQLState, 이 앱의 호출 위치만 남깁니다. 예외 메시지를 싣는 Tomcat·Hibernate 로그는 `application.yml`에서 꺼 두고 `local`만 켭니다. #76·#104).
- 새 오류 코드는 OpenAPI `Error.code` 열거형에 있는 것만 `ApiException`의 정적 메서드로 추가하고, 공통 기반 담당자 리뷰를 받습니다.

테스트는 통합 테스트에서 실제 DB로 중복을 만들어 상태 코드와 `code`를 확인합니다. Mock이 예외를 던지게 하는 단위 테스트만으로는 실제 제약이 그 예외를 일으키는지 알 수 없습니다.

#### 2. API를 완성하는 PR은 승인 예시와 실제 응답을 비교합니다

501을 실제 구현으로 바꾸는 PR, 그리고 기존 API의 응답 모양(필드·상태 코드·오류 코드)이 바뀌는 수정 PR은 `src/integrationTest`에 아래 비교를 포함합니다. 응답에 영향이 없는 내부 수정에는 적용하지 않습니다. 자동 검사는 없으므로 리뷰어가 PR에서 확인합니다. 줄 커버리지가 높아도 응답 모양이 틀리는 결함이 있었기 때문입니다(7절의 Mutation M3·M4는 JSON 전체 비교로만 잡힙니다).

- **무엇을**: 성공 응답, 그리고 OpenAPI에 예시가 있는 대표 오류 응답 1개 이상.
- **어떻게**: OpenAPI의 `example`을 읽어 실제 응답과 JSON 전체를 비교합니다. 필드 몇 개만 골라 확인하지 않습니다. `FirstIntegrationTest`의 `s01ReturnsTheApprovedExampleThroughPostgres`처럼 YAML 트리를 JSON으로 한 번 왕복시켜 숫자 표현을 맞춥니다. 오류 응답은 상태 코드, `code`, 계약 문구를 확인합니다.
- **예시가 없으면**: 구현보다 먼저 OpenAPI에 승인 예시를 추가합니다(8절 체크리스트 1번).
- **값이 매번 달라지면**(발급 시각, 토큰, 쿠키): 고정 시계·고정 입력으로 고정할 수 있으면 고정해서 전체를 비교합니다. 고정할 수 없는 필드만 형식을 검증하고 PR 본문에 이유를 적습니다.
- **예시와 실제가 다르면**: 테스트 기대값을 고치기 전에 계약과 구현 중 무엇이 맞는지 담당자와 먼저 정합니다(7절 마지막 문단).
- 이 비교를 생략하려면 PR 본문의 "어떻게 확인했나요?"에 이유를 적고 리뷰어 동의를 받습니다.

## 11. PR → CI → 병합

```mermaid
flowchart LR
    A[feature 브랜치 작업] --> B[.\gradlew.bat check]
    B --> C[PR to develop]
    C --> D[changes: 바뀐 파일 분류]
    D --> E[검사들<br/>Workflow lint · Secret scan · Dependency review<br/>OpenAPI validation · backend]
    E --> F[Repository CI summary]
    F --> G[리뷰 승인 · 대화 해결 · CODEOWNERS 승인]
    G --> H[Squash and merge]
```

- 필수 검사는 [CI/CD 운영 기준](CI_CD.md#저장소-보호-정책-2026-12-08-갱신)에 나열되어 있습니다. 백엔드 결과는 `Repository CI summary` 하나로 모아 판정합니다.
- **문서만 바뀐 PR**(README.md, SECURITY.md, `docs/`·`산출물/` 아래 `.md`)은 백엔드 빌드를 건너뜁니다. 처음 보는 경로나 판단이 애매하면 항상 전체 검사를 합니다. summary는 "건너뛴 것이 정당한지"까지 확인하므로 문서 PR도 통과하고, 코드 PR에서 백엔드가 빠지면 실패합니다.
- **의존성 잠금** · `build.gradle`의 의존성을 바꾸면 `.\gradlew.bat dependencies --write-locks`로 `gradle.lockfile`을 갱신해 함께 커밋합니다. 잠금 모드가 STRICT라 갱신하지 않으면 빌드가 실패합니다.
- **ArchUnit** · 계층 규칙 위반은 `test` 단계에서 바로 실패합니다. 규칙을 끄지 말고 호출 경로를 고칩니다.
- PR 제목·본문 형식, 리뷰 순서는 [협업 가이드 6절](GUIDE.md#6-pr과-코드-리뷰)을 따릅니다.

## 12. 설정 파일 지도와 변경 권한

| 파일 | 역할 | 팀원이 바꿔도 되나 |
| --- | --- | --- |
| `build.gradle`, `gradle.lockfile` | 의존성, 테스트·커버리지 작업 | 의존성 추가는 PR로 가능, CODEOWNERS 승인 필요 |
| `src/main/resources/application.yml` | DB·JPA·보안 관련 공통 설정 | 공통 담당과 합의 후. 개인 실험은 실행 인자·환경변수로 |
| `compose.yaml` | 로컬 PostgreSQL | CODEOWNERS 승인 필요 |
| `.env.example` | `shared-dev` 접속 변수의 예시 | `application.yml`의 변수와 함께 변경(테스트가 검사). 실제 값은 `.env.shared-dev`에만 |
| `.run/*.run.xml` | IntelliJ 공유 실행 구성 | 개인 설정은 별도 구성을 만들어 사용 |
| `db/migration/*.sql`, `**/persistence/**` | 스키마 이력, Entity·Repository·쿼리 | 김한욱 전담. 팀원은 변경 요청 이슈로 요청, CODEOWNERS 승인 |
| `common/security/**` | 보안 정책 | 새 경로 등록만, 정책 변경 금지, CODEOWNERS 승인 |
| `member/account/**`, `common/ratelimit/**`, `integration/kakao/**` | 인증·요청량 제한·카카오 연동 | 기능 구현은 PR로 가능, CODEOWNERS 승인 필요 |
| `config/checkstyle/checkstyle.xml` | 코드 모양 규칙 | CODEOWNERS 승인 필요 |
| `.github/**` | CI, Dependabot, CODEOWNERS | 수정하지 말고 Issue로 요청 |
| `frontend/**` | 화면(React 전환 예정) | 김한욱 전담. 수정하지 말고 Issue로 요청([협업 가이드 "화면 요청"](GUIDE.md#화면프론트엔드-요청)) |
| 자기 도메인의 `web`·`application`, 테스트 | 기능 구현 | 자유롭게(리뷰 1명 승인) |
| `fixtures/` | 공용 표본 | 기대값 변경은 관련 담당자 합의 후 |

로컬 DB(`local`, Docker, 15432 포트)는 내 PC 전용이라 마음껏 초기화해도 됩니다. 공용 DB(`shared-dev`, Supabase)는 모두가 함께 쓰므로 스키마를 직접 바꾸거나 데이터를 지우지 않습니다.

## 13. 자주 겪는 오류

| 증상 | 흔한 원인 | 해결 |
| --- | --- | --- |
| 새 API가 404 | `ApiSecurity` 미등록, 프로필 불일치 | 8절 확인 순서 |
| 개인 API POST가 403 `REQUEST_ORIGIN_REJECTED` | Origin 헤더 없음·불일치(끝의 `/` 포함) | 브라우저 출처와 `SERVICE_ORIGIN`을 정확히 일치. 테스트는 `Origin: http://localhost:8080` |
| 400 `INVALID_REQUEST` | 허용되지 않은 쿼리 키, ID 형식, JSON 중복 키·크기 초과 | `ApiInput`, `GuestAnswersRequest` 주석의 규칙 확인 |
| 501 `NOT_IMPLEMENTED` | 개발용 미구현 API 응답(현재 첫 통합 7개 API에는 미구현 항목 없음) | 새 API 스캐폴딩 단계라면 담당 TODO 구현 |
| 앱 시작 시 `Schema-validation: missing column` | Entity와 테이블 불일치 | 마이그레이션 추가 또는 Entity 수정 |
| 앱 시작 시 Flyway checksum mismatch | 적용된 V 파일을 수정함 | 수정을 되돌리고 새 V 파일로 추가 |
| `LazyInitializationException` 또는 상세 조회 500 | 트랜잭션 밖에서 연관 데이터 접근 | Service 메서드에 `@Transactional`, 응답 DTO 변환을 트랜잭션 안에서 |
| 통합 테스트 시작 실패 | Docker 꺼짐, Linux 컨테이너 모드 아님 | `docker info` 확인 |
| 빌드 시 의존성 잠금(lock state) 오류 | 의존성 변경 후 잠금 파일 미갱신 | `dependencies --write-locks` |
| Checkstyle 실패 | 탭, 미사용 import, `*` import, 중괄호 없는 if | `build/reports/checkstyle` 위치 확인 |
| local 실행 시 DB 연결 실패 | DB 컨테이너가 안 떴거나 15432 포트 충돌 | `docker compose ps`, 다른 PostgreSQL 종료 |
| `DB 접속 설정이 잘못되었습니다` | 프로필 미지정, `.env.shared-dev` 누락, `jdbc:`가 아닌 주소 | 화면의 Action과 [개발 환경 설정](LOCAL_SETUP.md#6-실행이-안-될-때) |

## 14. 용어집

| 용어 | 뜻 |
| --- | --- |
| Bean | Spring이 만들어 관리하는 객체 |
| DI(의존성 주입) | 필요한 객체를 직접 만들지 않고 Spring이 생성자로 넣어 주는 방식 |
| Entity | DB 테이블 한 행을 표현하는 JPA 클래스 |
| DTO / record | 계층 사이나 API 응답으로 데이터를 옮기는 불변 객체 |
| 트랜잭션 | 여러 DB 작업을 하나로 묶어 모두 성공하거나 모두 취소 |
| 지연 로딩 | 연관 데이터를 실제로 읽는 순간에 조회하는 방식 |
| N+1 문제 | 목록 N건마다 추가 쿼리가 1번씩 더 나가는 성능 문제 |
| Flyway | DB 스키마 변경 이력 관리 도구 |
| Testcontainers | 테스트 중 Docker로 실제 DB를 띄우는 라이브러리 |
| Mock | 테스트용 가짜 객체 |
| Fixture | 테스트에 쓰는 준비된 데이터 |
| CSRF | 다른 사이트가 사용자의 브라우저로 몰래 요청을 보내는 공격 |
| Origin | 요청을 보낸 웹 페이지의 출처(scheme + host + port) |
| no-store | 브라우저·프록시가 응답을 저장하지 말라는 캐시 지시 |
| Contract-First | API 계약(OpenAPI)을 먼저 정하고 코드를 맞추는 방식 |
| Mutation 테스트 | 코드를 일부러 망가뜨려 테스트가 잡는지 보는 방법 |
| CODEOWNERS | 특정 경로 변경 시 승인이 필요한 관리자 목록 |

## 15. AI 에이전트 개인 지침 및 로컬 자료 설정

팀 공통 AI 지침은 루트의 `AGENTS.md`(Claude Code는 `CLAUDE.md`의 `@AGENTS.md`로 참조)입니다. 개인 지침이 필요 없는 팀원은 별도 설정 없이 그대로 작업하면 됩니다.

### 메인 클론 루트 확인 (Git worktree 사용 시)

Git worktree 내부의 `.local/`은 워크트리를 삭제하면 함께 사라집니다. 장기 보존할 개인 리뷰·조사 자료와 개인 프로젝트 지침(`.local/AGENTS.md`)은 **메인 클론 루트**의 `.local/`에 보관합니다.

`git rev-parse --git-common-dir`는 메인 클론 루트에서 상대 경로(`.git`)를 반환하므로, 모든 위치와 운영체제(Windows·macOS·Linux)에서 일관되게 메인 클론 절대 경로를 얻으려면 아래 명령을 사용합니다.

```bash
# 모든 Git 버전·OS 공통: 첫 번째 'worktree <경로>' 줄이 메인 클론 루트
git worktree list --porcelain

# Git 2.31 이상: 반환된 .git 경로의 상위 디렉터리가 메인 클론 루트
git rev-parse --path-format=absolute --git-common-dir
```

### 에이전트별 개인 지침(`.local/AGENTS.md`) 연결 방법

일반 말투·도구 선호는 각자의 전역 지침(`~/.claude/CLAUDE.md`, `~/.codex/AGENTS.md`, `~/.gemini/config/`)에서 관리하고, 이 프로젝트에만 필요한 개인 규칙은 `<메인클론>/.local/AGENTS.md`(Git 제외)에 작성합니다. 팀 공통 `AGENTS.md`와 충돌하면 항상 팀 공통 지침이 우선합니다.

- **Claude Code**: 메인 클론 루트에 `CLAUDE.local.md`(Git 제외)를 만들고 `@.local/AGENTS.md`를 적으면 `CLAUDE.md`(`@AGENTS.md`)와 함께 자동 로드됩니다. 다른 경로의 워크트리에서 외부 절대 경로를 `@import`할 때는 대화형 세션의 외부 파일 승인 후 적용됩니다.
- **Antigravity**: 각 워크트리의 `.agents/rules/local-personal.md`(Git 제외)에 `trigger: always_on` frontmatter와 ``@[personal-rules](<메인클론>/.local/AGENTS.md)`` include를 작성하면 `AGENTS.md`와 함께 자동 로드됩니다.
- **Codex**: 디렉터리당 최대 1개 파일만 로드하며 `AGENTS.override.md`가 있으면 `AGENTS.md`를 대체하므로 개인 지침으로 `AGENTS.override.md`를 단독 생성하지 않습니다. `AGENTS.md`를 유지한 채 필요 시 작업 시작 시점에 `<메인클론>/.local/AGENTS.md`를 함께 참고하도록 지시합니다.

`.local/`, `CLAUDE.local.md`, `AGENTS.override.md`, `.claude/settings.local.json`, `/.agents/rules/local-*.md`는 팀 공용 `.gitignore`에 등록되어 GitHub에 업로드되지 않습니다. 팀 공용 문서나 지침에 개인 PC의 절대 경로를 넣지 않습니다.
