# 마이청약 백엔드 AI 에이전트 공통 지침

이 문서는 마이청약 백엔드 저장소에서 작업하는 모든 AI 에이전트(Codex, Claude Code, Antigravity 등)의 단일 공통 기준입니다. 상세 문서를 복제하지 않으므로, 필요할 때 공식 문서를 직접 참조하세요.

- 협업·브랜치·PR·주석 상세: [docs/GUIDE.md](docs/GUIDE.md)
- 코드 구조·요청 흐름·테스트·새 API·DB 절차: [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md)
- 설계·명세 안내 및 읽기 순서: [산출물/README.md](산출물/README.md)
- 담당자별 시작 파일·TODO·인수 기준: [docs/TEAM_PREPARATION.md](docs/TEAM_PREPARATION.md)

## 1. 프로젝트 목적과 범위

- **서비스**: 공공 청약·주거 데이터를 활용한 개인 맞춤형 청약 및 주거환경 탐색 백엔드(`my-cheongyak`).
- **현재 기준**: 첫 통합 스켈레톤(7개 API 중 공고 상세 연동, 나머지 6개 501 가드) 완료 상태. 이후 첫 통합 기능 완성 → 전체 MVP 42개 API·선택 과업으로 확장합니다.
- **계약 기준**: `산출물/02_설계문서/`의 승인 문서(`openapi-first-integration.yaml`, `openapi.yaml`, `02_ERD_스키마정의서.md`, `03_보안요구사항.md`, `06_청약규칙.md`). 문서에 없는 비즈니스 규칙을 임의로 만들지 않습니다.

## 2. 기술 스택·아키텍처·패키지 책임

- **스택**: Java 21, Spring Boot 4.1.3, Gradle 9.9.3(의존성 잠금 `STRICT`), PostgreSQL 17.12, Flyway, Spring Data JPA, springdoc 3.1.1, Testcontainers.
- **아키텍처**: 모듈형 모놀리스(`kr.co.mycheongyak`).
  - `common`: 공통 예외·입력 검증(`common`), 개발 검증(`common.dev`), 보안·Origin·CSRF(`common.security`), 오류 응답(`common.web`)
  - `housing`: 청약 공고 조회·수집(`web`, `application`, `persistence`)
  - `member.guest`: 비회원 임시 입력(`web`, `application`)
  - `eligibility`: 자격 분석(`web` 등)
  - `integration.cheongyakhome`: 외부 청약홈 연동 어댑터
- **계층 규칙**: `web → application → persistence` 단방향만 허용합니다. 다른 도메인은 반드시 `application`(Service)으로만 호출합니다(`ArchitectureTest` 강제).

## 3. 코딩·주석·학습 원칙

- **코딩·주석**: Checkstyle 규칙(`config/checkstyle/checkstyle.xml`)과 [협업 가이드 10절](docs/GUIDE.md#10-주석과-문서-작성-규칙)을 따릅니다.
  - 한국어로 "왜 필요한가 → 기존 문제 → 해결 방법 → 동작 원리" 순서를 유지하고, 개념 설명은 대표 코드와 [학습 가이드](docs/LEARNING_GUIDE.md)를 참조합니다.
  - 코드와 주석을 항상 동기화하며, 미구현 기능을 구현된 것처럼 쓰지 않습니다. Java 주석에 `*` 두 개 뒤 `/` 조합, `\u` 조합, 코드형 의사 코드를 쓰지 않습니다.
- **학습·협업 원칙**: 비전공자 팀원도 AI의 도움을 받아 구현하면서 코드와 설계를 이해하고 직접 설명할 수 있어야 합니다.
  - 팀원이 학습·구현을 요청할 때는 변경 이유와 동작 원리를 쉽게 설명하고, 팀원 담당 TODO의 정답 코드를 임의로 대신 완성하지 않습니다.
  - 요청받지 않은 범위의 리팩터링과 불필요한 의존성 추가를 하지 않습니다.

## 4. 테스트 및 작업 완료 기준

- **단위·아키텍처 테스트**: `./gradlew test`(Windows `.\gradlew.bat test`) — Docker 없이 단위 테스트와 `ArchitectureTest` 실행.
- **통합·전체 검증**: `./gradlew clean check assemble` — 단위·통합 테스트(Testcontainers PostgreSQL 17.12, Docker 필요), Checkstyle, JaCoCo 합산 LINE 커버리지 70% 이상 검증. 필요 시 `python .github/scripts/verify-backend-reports.py`로 리포트를 확인합니다.
- **완료 보고 기준**: 실제로 실행해 확인한 테스트·빌드·링크 검증 결과만 통과로 보고합니다. 실행하지 못한 항목과 제약은 숨기지 않고 명시합니다.

## 5. Git·Issue·PR·CI 정책

- **브랜치**: 기본 통합 브랜치는 `develop`, 발표용은 `main`입니다. `develop`·`main` 직접 push, 이력 재작성(`--force`), PR 임의 승인·병합을 금지합니다.
- **형식**: 작업 브랜치는 `타입/도메인/이슈번호-작업명`(예: `feature/notice/12-collect`, `chore/common/46-cleanup`), 커밋·PR 제목은 `타입: 요약` 한국어 형식을 따릅니다. PR 본문에 `Closes #이슈번호`를 한 줄로 적어야 `이슈 연결 검사`를 통과합니다.
- **CODEOWNERS·잠금**: `.github/**`, 빌드 파일, `**/security/**`, `**/db/migration/**`는 CODEOWNERS 대상이므로 요청 없이 수정하지 않습니다. 의존성 변경 시 `./gradlew dependencies --write-locks`로 `gradle.lockfile`을 함께 갱신합니다.

## 6. 보안 및 공용 DB 제한

- **Flyway**: 이미 적용된 `V1`, `V2` 마이그레이션은 주석 포함 일절 수정하지 않습니다. 새 마이그레이션은 `V3`, `V4`처럼 순차 정수만 쓰며 스키마 담당과 사전 합의합니다.
- **보안 엔드포인트**: 새 API는 `common/security/ApiSecurity.java` 등록과 허용·거부 통합 테스트를 함께 작성하며, 기존 보안 정책·필수 CI 검사를 약화하지 않습니다.
- **환경·비밀값**: 공용 Supabase(`shared-dev`)와 운영 환경을 임의로 변경하지 않습니다. 비밀번호·API 키·토큰·개인정보를 코드·로그·주석·테스트 데이터·문서에 넣지 않습니다.

## 7. 공식 산출물과 개인 작업 자료 구분

- **팀 공식 산출물(Git 추적)**: `산출물/`, `docs/`, `fixtures/`
- **개인 작업 자료(로컬 전용, Git 제외)**: `.local/reviews/`(AI 코드 리뷰·감사·검증 보고서), `.local/research/`(개인 조사·실험), `.local/scratch/`(임시 계획서·스크립트·중간 결과)
- 중요한 AI 검증 보고서는 OS 임시 폴더에만 방치하지 말고 `.local/`에 보존합니다.
- **Git worktree 주의**: 워크트리 내부 `.local/`은 워크트리 삭제 시 함께 사라지므로, 장기 보존할 자료는 메인 클론 루트(`git rev-parse --git-common-dir`의 상위 디렉터리)의 `.local/`에 저장합니다.
- 개인 AI 보고서 원문을 공식 산출물에 그대로 포함하지 않습니다. 팀 공유가 필요한 결정·개선 결과·테스트 근거만 공식 문서(`docs/`, `산출물/`)나 GitHub Issue·PR에 정리합니다.

## 8. 팀원 개인 지침과의 관계

- 프로젝트의 설계 계약·보안·테스트·Git 정책은 이 `AGENTS.md`와 공식 문서를 우선합니다.
- 말투, 출력 선호, 로컬 도구 설정 같은 일반 개인 규칙은 각자의 전역 지침(`~/.codex/`, `~/.claude/`, `~/.gemini/config/`)에서 관리합니다.
- 이 프로젝트에만 적용할 개인 지침이 필요하면 메인 클론 루트(`git rev-parse --git-common-dir`의 상위 디렉터리)의 `.local/AGENTS.md`(Git 제외)에 작성해 워크트리 간 공유·보존합니다. 개인 지침이 없는 팀원은 별도 설정 없이 이 `AGENTS.md`만으로 작업합니다.
  - **Claude Code**: 메인 클론 루트의 `CLAUDE.local.md`(Git 제외)에서 `@.local/AGENTS.md`를 import해 `CLAUDE.md`(`@AGENTS.md`)와 함께 로드합니다. 별도 경로의 워크트리에서 외부 절대 경로를 `@import`할 때는 대화형 세션의 외부 파일 승인 후 적용됩니다.
  - **Antigravity**: 각 워크트리의 `.agents/rules/local-personal.md`(Git 제외)에 `trigger: always_on` frontmatter와 `@[personal-rules](<메인클론>/.local/AGENTS.md)` include를 작성해 `AGENTS.md`와 함께 로드합니다.
  - **Codex**: 디렉터리당 1개 파일만 로드하며 `AGENTS.override.md`는 `AGENTS.md`를 대체하므로 개인 지침으로 `AGENTS.override.md`를 두지 않습니다. 메인 클론 루트에 `.local/AGENTS.md`가 존재하면 작업 시작 시 추가로 읽어 참고하되, 팀 공통 `AGENTS.md`와 충돌하면 `AGENTS.md`를 우선합니다.
- 팀 공용 지침이나 공식 문서에 특정 PC의 절대 경로, 개인 환경 설정, 특정 AI 모델·도구 강제를 넣지 않습니다.
