# 마이청약 백엔드 AI 에이전트 공통 지침

이 저장소에서 작업하는 모든 AI 에이전트(Codex, Claude Code, Antigravity 등)의 단일 공통 기준입니다. 상세 절차는 공식 문서를 참조합니다.

- 협업·브랜치·PR·주석: [docs/GUIDE.md](docs/GUIDE.md)
- 코드 구조·테스트·새 API·DB·개인 에이전트 설정: [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md)
- 설계·명세 안내: [산출물/README.md](산출물/README.md) · 담당별 시작점: [docs/TEAM_PREPARATION.md](docs/TEAM_PREPARATION.md)
- 프론트엔드 화면·디자인 토큰·접근성 기준: [frontend/docs/design.md](frontend/docs/design.md)

## 1. 작업 전 확인 및 기준 원천

- 작업 전 기존 코드, 담당 GitHub Issue, 변경 범위, 미커밋 작업(`git status`)을 확인합니다.
- 개발 진행 상태, API 목록, 세부 의존성·런타임 버전은 이 문서에 고정하지 않고 실제 코드, `build.gradle`, `gradle/wrapper/gradle-wrapper.properties`, `compose.yaml`, GitHub Issues, `산출물/02_설계문서/`를 기준으로 확인합니다.
- **정보별 기준 문서**: 같은 내용을 여러 곳에 반복하지 않고 아래 원본을 가리킵니다. 제출·발표 일정은 [산출물 안내](산출물/README.md), 기능 요구사항·인수 기준은 MVP 기능 정의서, API 계약은 OpenAPI, 데이터 구조는 ERD, 청약 규칙은 청약 규칙 문서, 보안 정책은 보안 요구사항, 실행 환경은 [LOCAL_SETUP](docs/LOCAL_SETUP.md), 협업 규칙은 [GUIDE](docs/GUIDE.md), 코드 이해는 [LEARNING_GUIDE](docs/LEARNING_GUIDE.md), 테스트·품질·CI/CD는 [CI_CD](docs/CI_CD.md), 담당자·작업 상태는 GitHub Issues·Projects, 기술 버전은 빌드·설정 파일입니다.
- **불일치 대응**: 설계 문서·OpenAPI·코드가 어긋나면 임의로 추측해 수정하지 않고, 승인 문서(`산출물/02_설계문서/`)와 실제 구현을 대조해 불일치를 보고하고 담당자 확인 후 반영합니다.
- 기술 조사와 라이브러리 사용법은 공식 문서와 프로젝트의 실제 사용 버전을 기준으로 확인합니다.

## 2. 아키텍처·구현·협업 원칙

- **아키텍처**: Java·Spring Boot·PostgreSQL·Flyway·JPA 기반 모듈형 모놀리스(`kr.co.mycheongyak`: `common`, `housing`, `member`(`guest`·`answer`·`account`·`profile`·`interest`·`notification`), `eligibility`, `location`, `personalization`, `integration`(`cheongyakhome`·`myhome`·`sync`·`kakao`·`mail`)). 패키지 책임과 허용 의존 방향은 [아키텍처 2절](산출물/02_설계문서/05_시스템아키텍처_기술스택.md)이 기준입니다.
- **계층 규칙**: `web → application → persistence` 단방향만 허용하며, 다른 도메인은 `application`(Service)으로만 호출합니다(`ArchitectureTest` 강제). 모든 Service에 interface를 기계적으로 만들지 않습니다.
- **인증 정보 수신**: 회원은 Controller에서 `@AuthenticationPrincipal AuthenticatedMember`로만 받습니다. 커스텀 인증 어노테이션·ArgumentResolver를 만들지 않고, 요청 본문·쿼리·경로의 회원 ID를 신뢰하지 않습니다([보안 요구사항](산출물/02_설계문서/03_보안요구사항.md) "인증 정보 수신").
- **DB·영속성 전담**: ERD·Flyway·Entity·Repository·쿼리·인덱스·제약은 김한욱이 전담합니다. 다른 작업자(AI 에이전트 포함)는 `db/migration/`·`**/persistence/**`를 직접 바꾸지 않고 [변경 요청 절차](docs/GUIDE.md#db와-영속성-변경-요청)를 따릅니다. 김한욱의 요청으로 하는 작업은 예외입니다.
- **코드 품질**: 정확성·보안·데이터 정합성을 전제로 가독성과 단순성을 우선합니다. 같은 업무 규칙은 한 곳에서 관리하고, 실제 문제를 해결하는 데 필요한 추상화만 사용합니다. 구현체가 하나여도 다른 도메인에 필요한 메서드만 공개할 목적이라면 인터페이스를 검토합니다. 잘못된 호출과 데이터는 접근 제한자·타입·검증·DB 제약·자동 테스트로 가능한 한 일찍 차단합니다. 성능 변경은 측정 근거를 남깁니다.
- **후속 개선**: 12/16 중간 발표 이후 [코드 안전장치 개선 계획](docs/POST_MIDTERM_CODE_SAFETY.md)에 따라 실제 코드와 테스트에서 문제를 찾고, 위험도와 수정 비용을 비교한 뒤 필요한 변경만 이슈 단위로 적용합니다. 현재 기능 개발을 중단하거나 일괄 리팩터링하지 않습니다.
- **프론트엔드**: 화면(`frontend/**`)은 김한욱이 전담하는 보조 산출물입니다. 팀원에게 Node.js·npm·React 작업을 요구하지 않으며, Spring Boot 실행만으로 화면이 제공되어야 합니다. 화면 도구(Storybook·MSW·애니메이션·PWA)를 위해 서버 API·DB·Service를 추가하지 않고, 서버의 인증·검증·업무 규칙을 화면으로 옮기지 않습니다. 책임 경계는 [아키텍처 2절](산출물/02_설계문서/05_시스템아키텍처_기술스택.md#프론트엔드백엔드-책임-경계-2026-12-15-추가-결정), 스택·빌드는 같은 문서 4절, 안전장치는 [코드 안전장치 계획 9절](docs/POST_MIDTERM_CODE_SAFETY.md#9-프론트엔드-안전장치와-감사-2026-12-15-추가-결정)을 따릅니다. 화면 오류나 필요한 기능은 GitHub Issue로 요청합니다.
- **외부 데이터·도메인 규칙**: 외부 API 실패·타임아웃·누락 데이터를 전제로 방어적으로 처리하며, 공식 문서나 원천 데이터로 확인되지 않은 청약 비즈니스 규칙·데이터를 임의로 생성하지 않습니다.
- **주석**: 모든 코드에 과도한 교육용 주석을 강제하지 않고, 핵심 설계 의도·비즈니스 규칙·제약 위주로 간결하게 작성합니다. 상세 규칙과 금지 형식은 [협업 가이드 10절](docs/GUIDE.md#10-주석과-문서-작성-규칙)을 따릅니다.
- **이슈 기준**: 작업 범위·담당자·상태의 기준은 GitHub 이슈입니다. 발표는 마일스톤, 팀원별 담당 영역은 상위 이슈, 독립적으로 구현·테스트·PR·병합할 수 있는 작업은 하위 이슈로 관리합니다. TODO 개수나 번호에 맞춰 나누지 않습니다.
- **합의 기록**: 팀원과 정한 범위·계약·수치·주기 등은 해당 구현 이슈의 코멘트에 남깁니다. 작업 전 이슈 본문과 코멘트의 합의를 확인하고, 코드·문서와 다르면 임의로 고르지 않고 불일치를 보고합니다. 대화에서 합의가 나오면 코멘트 초안을 사용자에게 보여 주고 확인 후 올립니다. 형식은 [협업 가이드 11절](docs/GUIDE.md#11-이슈와-todo-운영)을 따릅니다.
- **TODO 연결**: 실제 구현 위치에 TODO를 두고, 구현 이슈를 만들거나 담당이 바뀌면 관련 TODO를 확인합니다. 기존 구현 안내를 보존하고 실제 이슈 번호·담당자로 `TODO(담당자 실명, #이슈번호): 작업 내용` 표시를 갱신합니다. 미배정은 `TODO: 작업 내용`으로 유지하고, 구현·검증한 TODO는 같은 PR에서 제거합니다. Guided Scaffolding에서는 팀원이 핵심 로직과 기능 테스트를 작성합니다. 세부 절차는 [협업 가이드 11절](docs/GUIDE.md#11-이슈와-todo-운영)을 따릅니다.
- **테스트 스켈레톤**: 미구현 테스트 스켈레톤을 만들 때는 별도 요청이 없어도 메서드마다 Given·When·Then 주석을 포함합니다. 근거 문서·fixture에 있는 값만 구체적으로 쓰고, 정답 코드는 쓰지 않으며, 사유와 이슈 번호를 적은 `@Disabled`와 `fail()`을 유지합니다. 형식은 [협업 가이드 10절](docs/GUIDE.md#10-주석과-문서-작성-규칙)을 따릅니다.
- **학습 vs 구현 요청**: 팀원이 학습·개념 이해·힌트를 요청하면 정답 코드를 대신 완성하지 않고 원리와 방향을 안내합니다. 반대로 팀원이 명시적으로 구현을 요청하면 범위에 맞춰 구현하되, 팀원이 이해하고 직접 설명할 수 있도록 변경 이유와 동작 원리를 함께 설명합니다.

## 3. 테스트·검증·문서 동기화

- **검증 명령**: 단위·아키텍처 테스트 `./gradlew test`(Windows `.\gradlew.bat test`), 전체 검증(Docker 필요) `./gradlew clean check assemble`, 리포트 확인 `python .github/scripts/verify-backend-reports.py`.
- **기준 약화 금지**: 테스트 통과를 위해 검증 조건, 보안 정책, Checkstyle, ArchUnit, JaCoCo 커버리지 기준 등 필수 품질·CI 게이트를 임의로 약화하거나 우회하지 않습니다.
- **동시 최신화**: 기능이나 API 계약을 변경하면 OpenAPI와 테스트를 같은 PR에서 함께 최신화합니다. 설계 문서·ERD·README 등 그 밖의 공식 문서는 김한욱이 작성·수정하며, 팀원 PR에서는 고치지 않습니다. 대신 문서에 반영해야 할 변경(동작·오류 조건·저장 방식 등)과 문서가 구현과 다른 점을 PR 본문에 적습니다. 김한욱은 설계 문서와 ERD를 병합 직후에, 진행 현황 요약을 주 1회 반영합니다.
- 실제로 실행해 확인한 결과만 통과로 보고하며, 실행하지 못한 항목과 제약은 명시합니다.

## 4. Git·PR·보안·공용 DB 제한

- 기본 통합 브랜치는 `develop`, 발표용은 `main`입니다. 보호 브랜치 직접 push, 강제 푸시(`--force`), PR 임의 승인·병합을 금지합니다.
- 브랜치 형식(`타입/도메인/이슈번호-작업명`), 한국어 `타입: 요약` 커밋·PR 제목, PR 본문 `Closes #이슈번호` 연결을 준수합니다.
- CODEOWNERS 대상(`.github/**`, 빌드 파일, `**/security/**`, `**/db/migration/**`, `**/persistence/**`, 인증 `**/member/account/**`·`**/common/ratelimit/**`·`**/integration/kakao/**`, 화면 `frontend/**`)은 요청 없이 수정하지 않습니다. 의존성 변경 시 `./gradlew dependencies --write-locks`로 `gradle.lockfile`을 함께 갱신합니다.
- 이미 적용된 Flyway 마이그레이션은 주석 포함 수정하지 않으며, 새 버전은 순차 정수로 사전 합의합니다. 새 API는 `common/security/ApiSecurity.java` 등록과 허용·거부 통합 테스트를 함께 작성합니다.
- 공용 Supabase(`shared-dev`)·운영 환경을 임의로 변경하지 않으며, 비밀값·개인정보를 코드·로그·주석·테스트·문서에 넣지 않습니다.
- **AI 에이전트 권한** (2026-12-15 결정)

  | 구분 | 작업 |
  | --- | --- |
  | 자동 허용 | 읽기·분석, 이슈로 확정된 범위의 코드 수정, 테스트 작성·실행, 범위 안의 버그 수정·리팩터링, 로컬 커밋 |
  | 사전 승인 | 새 설계·API 계약 변경, 범위 밖 의존성 추가, 원격 푸시, PR 생성·병합, 브랜치 보호·권한 설정 변경 |
  | 금지 | 공용 DB 접근·변경, 품질 게이트 약화·무단 우회, 강제 푸시, 사용자의 미커밋 변경 손실, 인증 정보·개인정보 노출 |

  여러 에이전트가 같은 파일이나 같은 브랜치를 동시에 수정하지 않습니다. 구현과 독립 감사를 다른 에이전트가 맡을 때는 감사 쪽이 코드를 직접 고치지 않고 지적 사항을 넘깁니다.

## 5. 공식 산출물·개인 자료·개인 지침

- 팀 공식 산출물은 `산출물/`, `docs/`, `fixtures/`에 관리합니다. 개인 AI 리뷰(`.local/reviews/`), 조사(`.local/research/`), 임시 작업(`.local/scratch/`)은 `.local/`(Git 제외)에 보관하며, 개인 AI 보고서 원문을 공식 산출물에 그대로 포함하지 않습니다.
- 프로젝트의 설계 계약·보안·테스트·Git 정책은 이 `AGENTS.md`와 공식 문서를 우선합니다. 개인 지침이 없는 팀원은 별도 설정 없이 `AGENTS.md`만으로 작업합니다.
- 개인 프로젝트 지침(`.local/AGENTS.md`) 연결 및 에이전트별(Claude Code·Antigravity·Codex)·Git worktree 설정 절차는 [학습 가이드 15절](docs/LEARNING_GUIDE.md#15-ai-에이전트-개인-지침-및-로컬-자료-설정)을 참고합니다.
