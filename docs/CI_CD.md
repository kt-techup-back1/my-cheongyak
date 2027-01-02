# CI/CD 운영 기준

## 결정 (2026-12-06)

- 코드 품질: SonarQube Cloud. 코드 스타일: Checkstyle.
- 커버리지: 전체 프로덕션 Java 코드의 LINE 기준 70% 이상을 첫 백엔드 PR부터 강제한다. 단위/통합 테스트 실행 데이터를 합산해 판정한다(강사·멘토 확인, 이슈 #72). 단위·통합 리포트는 합산과 별도로 생성해 참고용으로 남긴다. 제외는 테스트 대상이 아닌 패키지에만 허용하며, 제외하려면 대상과 이유를 이슈에 기록한다. 임의 제외로 수치를 부풀리지 않는다. SonarQube Cloud Quality Gate의 **신규 코드 커버리지 80%**는 전체 70% 하한과 대상이 달라(새로 쓰는 코드 기준) 유지한다. 이 값은 저장소 파일이 아니라 SonarQube Cloud 웹의 Quality Gate 설정에 있으며, 정당한 PR이 80% 때문에만 반복해서 막히면 그때 조정한다(이슈 #72).
- 병합 정책: 보안·빌드·단위/통합 테스트 및 커버리지·Checkstyle 통과 필수. 팀 리뷰 1명 등 기존 협업 규칙은 유지한다. SonarQube Cloud Quality Gate(신규 코드 커버리지 80% 포함)는 필수 검사에 포함한다(아래 "SonarQube Cloud 및 시크릿 정책" 참고).
- 배포: 맥미니(ARM64)와 GHCR(2026-12-24 결정, #213). 이미지 게시부터 맥미니 배포까지 자동이다(#374, 아래 "CD").

## 현재 적용

- PR 및 보호 브랜치 push: actionlint, Gitleaks(변경 커밋; 수동 실행 시 전체 도달 가능한 이력), PR Dependency Review(신규 High/Critical 취약 의존성).
- GitHub Secret Scanning, Push Protection, Dependency Graph, Dependabot 보안 업데이트, CodeQL 기본 설정(Java 포함, 2026-12-09 확인).
- Dependabot Actions·Gradle·npm(`frontend`) 주간 업데이트, 생태계별 최대 2~3개 PR, 자동 병합 없음.
- 외부 Actions는 전체 커밋 SHA 고정, CLI 바이너리는 HTTPS 전용 다운로드·리디렉션과 SHA-256 검증, 토큰 최소 권한, PR에 운영 비밀정보 미주입.
- 비밀정보 발견 시 공개 로그에 원문을 남기지 말고 키 폐기/교체. 테스트에는 가상 데이터만 사용한다.

## 백엔드 빌드 및 검증

[저장소 보안 및 품질 검사](../.github/workflows/repository-checks.yml)가 PR과 보호 브랜치 push에서 변경 경로(`.github/scripts/ci-changes.py`, `--no-renames`)를 판별하고 [백엔드 워크플로](../.github/workflows/backend-ci.yml)를 호출한다.

- **조건부 실행 원칙**: `README.md`, `SECURITY.md`, `docs/**/*.md`, `산출물/**/*.md`만 변경한 경우에만 `backend` 작업을 생략한다. 코드·빌드 설정·lockfile·테스트·마이그레이션·OpenAPI·워크플로·신규/미지 경로·빈 diff·비교 실패 시에는 백엔드 전체 검사를 실행한다.
- **요약 게이트(`Repository CI summary`)**: `.github/scripts/ci-summary.py`가 `changes`, `workflow-lint`, `secret-scan`, `dependency-review`, `openapi-lint`, `backend`, `frontend`, `gradle-dependency-submission` 결과를 전수 검증한다. 실패·취소·누락·비정상 생략을 모두 실패로 처리하며, 변경 분류에 맞는 `backend`·`frontend` 생략만 통과로 인정한다.
- **빌드·캐시·잠금**: Java 21, 저장소의 Gradle Wrapper(버전은 `gradle/wrapper/gradle-wrapper.properties`가 기준), Checkstyle, `dependencyLocking` (`lockAllConfigurations()`, `LockMode.STRICT`, `gradle.lockfile`, CODEOWNERS 보호)을 적용한다. 의존성을 변경한 경우 `./gradlew dependencies --write-locks`로 lockfile을 갱신해 리뷰를 받는다. `gradle/actions/setup-gradle`의 `cache-provider: basic`을 사용하며 PR에서는 `cache-read-only: true`로 캐시 오염을 차단하고 기본 브랜치 push에서만 캐시를 기록한다. 빌드 명령은 `--no-build-cache clean check assemble`로 매번 전체 테스트와 커버리지를 새로 계산한다.
- **테스트·아키텍처·커버리지**: 단위 테스트(`test`, JUnit5/Mockito + ArchUnit 계층 규칙)와 DB 통합 테스트(`integrationTest`, Testcontainers `postgres:17.12-alpine` + 적용된 Flyway 마이그레이션 전체)를 실행한다. 운영/공용 Supabase 연결 금지, 컨테이너 기동 실패·테스트 0건·전부 skip·JaCoCo 실행 파일 누락 시 실패한다. 두 테스트 실행 데이터를 합산해 전체 프로덕션 LINE 70% 이상을 강제하며(`jacocoTestReport`, `jacocoTestCoverageVerification`) `.github/scripts/verify-backend-reports.py`가 JUnit XML과 합산 JaCoCo XML을 독립 재검증한다. 합산 리포트와 별도로 단위(`jacocoUnitTestReport`)·통합(`jacocoIntegrationTestReport`) 리포트를 `build/reports/jacoco/{unit,integration}/`에 생성하며 합격 판정에는 쓰지 않는다.
- **비활성 테스트 표시 (2026-12-15 결정, #178에서 구현 예정)**: 스켈레톤 단계의 `@Disabled` 테스트는 미구현 기능에만 쓰고 사유와 이슈 번호를 적는다. CI 요약은 통과 수와 별도로 비활성 테스트 개수와 목록(클래스·메서드·사유)을 표시하고, 비활성 테스트를 통과 실적으로 세지 않는다. 기존에 활성이던 테스트가 비활성으로 바뀌면 실패로 처리한다. 상세 기준은 [코드 안전장치 개선 계획 8절](POST_MIDTERM_CODE_SAFETY.md#8-전체-mvp-스켈레톤의-안전장치와-테스트-2026-12-15-결정-같은-날-추가-결정-반영)을 따른다.
- **SonarQube Cloud 및 시크릿 정책**: 동일 저장소 PR 및 push에서 `org.sonarqube` 7.6.0.18749로 분석하며 `-Dsonar.qualitygate.wait=true -Dsonar.qualitygate.timeout=300`으로 분석 성공과 Quality Gate 통과를 모두 검증한다. fork PR 및 Dependabot PR에서는 `SONAR_TOKEN`이 없으므로 Sonar 단계만 생략하고 빌드·테스트·Checkstyle·JaCoCo·ArchUnit은 그대로 실행한다. 신뢰되지 않은 코드를 높은 권한으로 실행하는 `pull_request_target`은 사용하지 않는다.
- **의존성 제출 및 Dependabot**: 기본 브랜치 `develop` push에서 백엔드 영향 변경이 있으면 `gradle/actions/dependency-submission`이 resolved dependency graph를 제출한다(`contents: write`는 해당 작업에만 부여). Dependabot Gradle은 주간 확인·7일 cooldown(새로 배포된 버전을 곧바로 도입하지 않기 위한 대기이며, 보안 업데이트에는 적용하지 않는다)을 적용하며, Spring Boot 4.1 BOM과 충돌하는 `org.springdoc:*` minor/major 갱신은 Boot 업그레이드와 함께 검토하도록 ignore 규칙을 둔다.

## SonarQube Cloud 연결 절차

1. 조직 및 프로젝트 등록 확인 완료 (2026-12-06). 조직 키: kt-techup-back1, 프로젝트 키: kt-techup-back1_my-cheongyak.
2. GitHub Actions 방식으로 분석한다. SonarQube Cloud 프로젝트 설정에서 중복 자동 분석이 꺼져 있는지 확인한다.
3. SONAR_TOKEN 등록 및 일회성 API 인증 확인 완료. 별도 인증 확인 작업은 제거하고 실제 분석 단계에서만 사용한다. 사용자 지정 유효기간 60일(예상 만료 2027-02-04). 만료 전 교체하고 토큰 원문은 파일/채팅/로그에 넣지 않는다.
4. 분석 방식·제외 조건은 위 "백엔드 빌드 및 검증"의 SonarQube Cloud 항목을 따른다. 재사용 CI의 Sonar 단계는 컴파일·테스트·커버리지 검증 후 실행되며 JaCoCo XML 및 JUnit 결과 경로와 프로젝트 키를 전달한다.
5. 분석 실행 오류·토큰 누락(동일 저장소 PR)·Quality Gate 실패는 모두 백엔드 CI 실패로 처리한다. 외부 서비스 장애 시에는 `ci-maintainers` 비상 우회 절차를 따른다.

## CD

백엔드 CI가 Gradle 검증 후 단일 서비스 Docker 이미지를 빌드한다. 이미지에는 화면을 담은 Spring Boot JAR과 Java 런타임이 들어간다. 화면 빌드는 `bootJar`에 연결된 Gradle 작업(`gradle/frontend.gradle`)이 맡고 Docker는 같은 `bootJar`를 실행한다. [실행 방법](../frontend/README.md#빌드와-배포)과 [아키텍처 4절 "화면 빌드·실행 통합"](../산출물/02_설계문서/05_시스템아키텍처_기술스택.md#화면-빌드실행-통합-2026-12-15-추가-결정-설계안)을 참고한다.

`develop` push에서 `Repository CI summary`까지 성공하면 `Publish ARM64 image` 작업이 이미지를 만들어 `ghcr.io/kt-techup-back1/my-cheongyak:<커밋 SHA>`로 올린다(2026-12-25, #374). PR·포크·수동 실행과 문서만 바뀐 push에서는 올리지 않는다.

- **권한** · `packages: write`와 출처 증명용 `id-token: write`·`attestations: write`는 이 작업에만 준다. 토큰은 빌드가 끝난 뒤에만 쓴다.
- **출처 증명** · `actions/attest`로 게시한 digest를 증명한다. 맥미니는 `gh attestation verify`로 저장소·`develop`·워크플로·GitHub 러너를 확인한 digest만 배포한다. 같은 커밋을 다시 실행하면 태그의 내용이 바뀔 수 있지만 배포는 digest로 한다.
- **동시 실행** · push 검사는 커밋마다 따로 끝까지 실행한다. 새 push가 이전 검사를 취소하면, 코드 병합 직후 문서만 병합됐을 때 그 코드의 이미지가 만들어지지 않기 때문이다.
- **비용** · `ubuntu-24.04-arm`은 공개 저장소에서 무료인 표준 러너이고, 공개 패키지와 Container registry도 현재 무료다(2026-12-25 GitHub 문서 확인). 저장소를 비공개로 바꾸면 다시 확인한다.
- **이미지 내용 검사** · [verify-image.sh](../deploy/verify-image.sh)가 PR의 이미지와 게시할 이미지에서 OpenAPI 계약·화면·표본·마이그레이션이 있는지, 비밀값 파일이 없는지, Flyway 버전이 같은지 확인한다.
- **배포** · 맥미니를 runner로 등록하지 않는다. 맥미니가 5분마다 새 이미지를 확인한다. 배포·멈춤·상태 확인·롤백·복원은 [맥미니 배포와 롤백](DEPLOYMENT.md)을 따른다.

## 공통 설정 소유권 및 Actions 보안 감사

- .github, 빌드/Wrapper, Checkstyle, 컨테이너, security 패키지, DB 마이그레이션, 영속성(`persistence`) 패키지, 인증(`member/account`)·요청량 제한(`common/ratelimit`)·카카오 연동(`integration/kakao`) 패키지, 화면(`frontend`), ERD·보안 요구사항 및 CI 운영 문서는 저장소 관리자 두 명을 CODEOWNERS로 지정한다. `develop` 규칙이 코드 소유자 승인을 요구하므로 한 관리자가 작성한 PR은 다른 관리자가 승인한다. 도메인별 소유권은 담당자 확정 후 추가한다.
- CODEOWNERS는 `develop`에서 소유자 승인 필수로 적용 중이며, `main` 반영은 아래 "저장소 보호 정책"을 따른다.
- zizmor는 GitHub Actions의 위험한 표현식, 권한, 캐시 및 공급망 구성을 검사한다. 공식 Action과 검사 도구 버전을 고정하고 오프라인 검사 및 중간 이상 심각도 정책을 적용한다. 결과는 PR 검사에 표시한다. 코드 스캔 쓰기 권한을 추가하지 않는다.
- `Actions security audit`는 `develop` 필수 검사로 등록돼 있다(아래 "저장소 보호 정책"). Scorecard는 전체 공급망 성숙도 진단용으로 별도 운영하며 중복 검사 게이트로 추가하지 않는다.

## 공급망 보안 정기 진단

- OpenSSF Scorecard CLI는 공식 릴리스의 HTTPS 다운로드 및 SHA-256 검증 후 실행한다. 매주 금요일 18:00 KST 및 수동 실행으로 기본 브랜치의 저장소 보안 성숙도를 진단한다. 워크플로 변경 PR에서도 연결을 검증한다.
- 결과 JSON은 Actions artifact로 14일 보관한다. 별도 PAT, OIDC 쓰기 권한, 외부 결과 공개, 점수 기준의 병합 차단은 사용하지 않는다. 읽기 전용 토큰에서 확인 불가능한 항목은 미확인으로 해석한다.
- 점수는 보안 취약점의 유무를 뜻하지 않으며, 미구현 릴리스·테스트 관련 항목 때문에 초기 점수가 낮을 수 있다.

## Spring Boot 초기화 이후 도입·검증 현황 (2026-12-09 갱신)

- [x] **Gradle Dependency Locking**: `build.gradle`에 `lockAllConfigurations()` + `LockMode.STRICT` 적용, `gradle.lockfile` 생성 및 CODEOWNERS 보호.
- [x] **Gradle 빌드·의존성 캐싱**: `setup-gradle` `cache-provider: basic`, PR `cache-read-only: true`, `--no-build-cache`로 테스트 재실행 보장.
- [x] **Checkstyle**: 팀 코딩 컨벤션(탭 금지, 개행, 와일드카드·미사용 import 금지, 중괄호, 한 줄 한 문장) 적용.
- [x] **JaCoCo**: 단위·통합 테스트 합산 LINE 70% 이상 및 실행 데이터 양측 존재·독립 검증 스크립트 강제. 단위·통합 리포트는 따로 생성(참고용).
- [x] **ArchUnit**: `ArchitectureTest`로 `application`의 `web`/Servlet/Spring Web 의존 금지, `web` 및 타 도메인의 `persistence` 직접 접근 금지, 최상위 도메인 순환 의존 금지를 `test` 및 CI에서 자동 검증.
- [x] **SonarQube Cloud Java 분석 및 Quality Gate**: Gradle 플러그인 분석 + `sonar.qualitygate.wait=true` 적용, fork/Dependabot 안전 제외.
- [x] **조건부 백엔드 실행 및 요약 게이트**: `ci-changes.py` + `ci-summary.py`로 문서 전용 변경만 백엔드 생략 허용, 실패·취소·누락·비정상 생략 차단.
- [x] **필수 병합 검사 연결**: `develop` Ruleset에 기존 8개 필수 검사 + `Repository CI summary` + `OpenAPI validation` 적용(실제 PR 성공 확인 후 등록).
- [x] **Gradle Dependency Submission**: PR #43 병합 이후 `develop` push에서 `Submit Gradle dependencies` 작업 성공을 확인했다(2026-12-09, Actions 실행 기록). Dependabot Gradle 갱신 PR은 #44·#45로 동작을 확인했다.
- [x] **Java CodeQL**: 기본 설정 언어에 `java-kotlin`이 포함된 것을 확인했다(2026-12-09, 저장소 설정 API). 분석 결과 알림은 GitHub Security 탭에서 확인한다.
- [ ] **Gradle Dependency Verification (보류)**: 미검증 체크섬 일괄 승인 금지 원칙에 따라 자동 생성하지 않았다. PGP 신뢰 키 감사와 Dependabot 공존 절차를 마련한 뒤 후속 도입한다.
- [ ] **OSV-Scanner (보류)**: PR Dependency Review와 기본 브랜치 Dependency Submission(GHSA/CVE/OSV 연동)과 탐지 범위가 중복된다. 병합 후 Dependency Graph 기반 취약점 탐지에 공백이 확인될 때 추가한다.
- [ ] **Postman E2E**: 첫 통합 7개 API의 컬렉션과 12/14 실행 결과는 [테스트 결과](../산출물/03_테스트결과/README.md)에 있다. 회원 기능 등 후속 범위는 별도 검증 결과를 남긴다.
- [x] **Docker 이미지 빌드**: 백엔드 CI에서 Spring Boot 단일 서비스 이미지를 빌드한다.
- [ ] **GHCR 게시·배포·롤백**: `develop` push에서 `linux/arm64` 이미지 게시·출처 증명(`actions/attest`)과 맥미니 자동 배포 다회 성공, 실제 서버 수동 롤백 1회 성공(외부 공개 전), 격리 배포 시험(`deploy/test-deploy.sh --real-app` 85/85 통과), 공개 서비스 읽기 전용 점검까지 확인했다(2026-12-26, [배포 검증 결과](../산출물/03_테스트결과/배포_자동화_운영_검증_결과.md)). 운영자의 실제 재부팅 복구 검증이 남아 있으며, 외부 공개 뒤 롤백 연습은 권장 사항이다(#213).
- [ ] **컨테이너 보안 검사 (향후 도입)**: Hadolint, Trivy, SBOM, 이미지 서명을 단계적으로 도입한다.

## 저장소 보호 정책 (2026-12-08 갱신)

- `develop` Ruleset은 기존 필수 검사 8개(`브랜치 이름 검사`, `이슈 연결 검사`, `PR 제목 검사`, `PR 본문 검사`, `Workflow lint`, `Secret scan`, `Dependency review`, `Actions security audit`)를 유지하고, `Repository CI summary`(백엔드 빌드·테스트·커버리지·Sonar·문서 생략 적정성 검증)와 `OpenAPI validation`을 필수 검사로 추가해 총 10개로 운영한다.
- `backend / Build, test and coverage`를 직접 필수로 걸면 문서 전용 PR에서 조건부 생략 시 병합이 차단되므로, 모든 하위 작업의 성공과 정당한 생략을 엄격하게 판정하는 `Repository CI summary`를 필수 게이트로 사용한다.
- develop에서 CODEOWNERS 대상 변경은 지정된 관리자 중 작성자가 아닌 소유자 승인을 받아야 한다. 일반 변경은 기존 팀원 1명 승인 정책을 유지한다.
- GitHub Actions는 저장소 수준에서 전체 길이 commit SHA 고정을 강제한다. 신규 Action 도입 및 Dependabot 갱신 후 실제 실행을 검증한다.
- 비공개 취약점 신고 기능을 활성화하고 SECURITY.md에 신고 방법을 명시한다.
- Dependabot PR 한국어화 워크플로(`dependabot-ko`)는 `pull_request_target` 실행이 시작 단계에서 계속 실패해 제거했다(2026-12-09, #79). Dependabot PR은 원문 제목·본문 그대로 검토한다.
- main에 CODEOWNERS 및 zizmor 워크플로가 반영된 뒤 main의 소유자 승인 및 필수 검사 정책을 동일하게 적용한다. 선행 설정으로 발표용 PR을 막지 않는다.
- 보호 브랜치 main/develop의 강제 push 및 삭제는 별도 Ruleset에서 모든 사용자에게 금지한다. PR 승인·필수 검사 우회는 ci-maintainers 팀(현재 1wxxk 단독)의 PR-only 권한으로 제한하고 비상 상황에만 사용한다. 관리자 전체 우회는 제거했으며 다른 조직 관리자가 규칙 자체를 수정할 권한은 별개다. 기존 필수 검사와 리뷰 1명 승인, CODEOWNERS(develop), 대화 해결 요구를 유지한다. Sonar와 백엔드 빌드·테스트 결과는 `Repository CI summary`가 필수 게이트로 판정한다.

## CI 실행 최적화 및 OpenAPI 검사

- 일반 CI는 workflow/ref별 Concurrency로 오래된 실행을 취소한다. 저장소 검사의 push 실행은 취소하지 않는다(위 "CD"). 자동 분류는 이벤트 유실 방지를 위해 제외하고, backend-ci 재사용 워크플로의 Concurrency는 호출부에서만 설정한다.
- PR은 base SHA와 merge commit, push는 before SHA와 HEAD의 변경 경로를 비교한다. 변경 경로에 따라 백엔드 작업(문서 전용이면 생략)과 Actionlint·zizmor(CI 설정 변경이 없으면 생략)의 불필요한 단계를 건너뛴다. 수동 실행, 비교 실패 또는 불명확한 이벤트는 전체 검사한다. 필수 체크 이름은 유지하며 Secret scan과 Dependency review는 기존대로 실행한다.
- Redocly CLI는 .github/tools/openapi에 정확한 버전과 npm lockfile을 두고, npm ci --ignore-scripts로 설치한다. 두 OpenAPI 명세를 minimal 규칙으로 검증하며 오류는 실패, 경고는 리뷰 참고로 처리한다. 필수 병합 검사는 위 저장소 보호 정책을 따른다.
- 2026-12-15 PR #196의 `33df1ed` 기준 경고는 15건이다. 전체 계약은 태그 설명 9건·카카오 302 응답 2건, 첫 통합 계약은 태그 설명 3건·미사용 응답 정의 1건이다.
- #178 이후 계약 검증은 [코드 안전장치 8절](POST_MIDTERM_CODE_SAFETY.md#8-전체-mvp-스켈레톤의-안전장치와-테스트-2026-12-15-결정-같은-날-추가-결정-반영)의 기능별 활성 테스트 및 대표 위반 검출 기준을 따른다. 명세 lint 자체는 Spring 매핑·응답 또는 업무 조건을 실행하지 않는다.
- CI 요약은 GitHub Actions Job Summary에서 확인한다. 주요 백엔드 JUnit XML, JaCoCo 및 Checkstyle 결과는 60일 보존한다. Scorecard 보존 기간은 기존 14일을 유지한다.

## 프론트엔드 검사 (2026-12-15 추가 결정, 2026-12-23 #198에서 구현)

[화면 워크플로](../.github/workflows/frontend-ci.yml)를 `repository-checks.yml`이 호출한다. 기준은 [코드 안전장치 계획 9절](POST_MIDTERM_CODE_SAFETY.md#9-프론트엔드-안전장치와-감사-2026-12-15-추가-결정)이다.

- **변경 분류** · `ci-changes.py`의 `frontend` 분류는 백엔드 코드만 바뀐 PR과 문서만 바뀐 PR에서 화면 검사를 생략한다. 백엔드 코드는 `src/test`, `src/integrationTest`, `src/main/resources/db`, `config/checkstyle`, 그리고 보안·인증(`security`, `member/account`, `common/ratelimit`)과 화면 제공(`common/web`, `common/dev`)을 뺀 `src/main/java`다. `frontend/**`, `openapi.yaml`, 빌드 설정, 워크플로, 분류하지 못한 경로는 화면 검사를 실행한다.
- **검사 내용** · `checks` 작업은 `npm run check`(형식·타입 재생성과 검사·프로덕션 빌드·ESLint·의존 방향·Vitest)와 전환 전 화면의 단위 테스트를, `e2e` 작업은 화면을 담은 JAR을 일회용 DB로 띄워 Playwright 시나리오와 axe-core를 실행한다. Mock 모드는 따로 실행하며 API 연동 근거로 쓰지 않는다.
- **필수 체크** · `Repository CI summary`가 화면 결과를 함께 판정한다. 실패·취소와 분류 결과에 맞지 않는 생략은 실패로 처리한다. 필수 체크 이름과 기준은 그대로다.
- **백엔드 CI 영향** · `assemble`의 `bootJar`가 화면 빌드를 포함한다. `test`·`integrationTest`에는 연결하지 않는다. 개발 PC(Apple Silicon)에서는 패키지가 설치된 상태의 화면 빌드가 약 4초였다. 비교 기준인 연결 전 백엔드 작업은 8분 10초(PR #303, 2026-12-23)이며, Actions에서 늘어난 시간은 첫 실행 뒤 여기에 기록한다(미측정).
- **중복 빌드** · Gradle 검사, Docker 이미지, `e2e`가 각각 `bootJar`를 실행한다. 별도 npm 단계는 두지 않으며, 측정한 시간이 크면 캐시를 검토한다.
- **의존성** · Node 버전(`frontend/.node-version`)과 SHA-256(`gradle/frontend.gradle`), `package-lock.json`을 고정하고 Dependabot npm을 주간으로 확인한다. Node 버전을 올릴 때는 버전과 SHA-256을 함께 바꾼다. 화면 결과물과 생성 타입은 커밋하지 않는다.
- **Lighthouse·시각 회귀 (미구현)** · 주요 화면 기준선을 저장하고 PR에서 비교한다. 측정 환경 차이로 흔들리는 수치는 기준과 허용 범위를 측정 후 정한다.

## KT 선택 과업 완료 기준

기존 필수 검사와 중간 발표 범위는 유지합니다. 다음은 후속 통합 검증 계획이며 현재 완료된 결과가 아닙니다.

- k6: 격리된 테스트 서버에서 목록·상세·복합 검색의 고정 요청 조합으로 부하를 가합니다. 목표 수치(데이터 규모·동시 사용자·유지 시간·p95·오류율)는 [서비스 기획서 11절](../산출물/02_설계문서/01_서비스기획서.md)이 기준이며 팀 검토 후 확정합니다. 워밍업과 측정 구간을 분리하고 동일 데이터·환경·시나리오로 개선 전후 p95, 요청/초, 오류율, 변경 근거를 기록합니다. 운영 서버에 무단 부하를 가하지 않습니다.
- Docker·GitHub Actions: Gradle 빌드·단위/통합 테스트 및 커버리지 검증 → Docker 이미지 빌드·검사 → 승인된 테스트/배포 환경에 이미지 배포 → Health Check 및 대표 API 스모크 테스트 순으로 검증합니다. 실패 시 기존 정상 이미지로 복구할 절차를 검증하고 실행 로그를 증거로 남깁니다.

## 개발 보드 상태 자동화

이슈 상태를 세 단계로 자동 전환합니다. 로직은 [project_status.py](../.github/scripts/project_status.py), 트리거는 [project-status.yml](../.github/workflows/project-status.yml)이며 완료 처리(PR 병합·이슈 종료)는 기존 Projects 기본 워크플로가 담당합니다. 브랜치 이름 규칙은 PR 검사와 같고 브랜치 이름에서 이슈 번호를 찾습니다.

| 시점 | 전환 | 조건 |
| --- | --- | --- |
| 작업 브랜치 최초 생성 | 보드 작업 예정 → 진행 중 | 열린 이슈가 '작업 예정'일 때만 |
| PR 생성·재오픈·Draft 해제 | 보드 작업 예정·진행 중 → 리뷰 대기 | Draft로 연 PR은 제외, 같은 저장소 PR만 |
| PR을 Draft로 되돌림 또는 변경 요청 리뷰 | 보드 리뷰 대기 → 진행 중 | '리뷰 대기'일 때만 |
| 선행 이슈 종료 | 이슈 상태 Backlog → Todo | 이 이슈의 선행 이슈(Blocked by)가 모두 닫혔고 상태가 Backlog일 때만 |
| 선행 이슈 재오픈, 선행 이슈 신규 추가 | 이슈 상태 Todo → Backlog | 열린 선행 이슈가 있고 이슈 상태가 Todo일 때만 |

마지막 두 행은 보드 Status가 아니라 GitHub 이슈 자체의 상태(Issue status)를 바꿉니다. 선행 이슈 추가·제거는 웹훅 이벤트가 없어 30분마다 열린 이슈 전체를 점검하므로 반영이 최대 30분 늦을 수 있습니다. 보드를 진행 중·리뷰 대기로 옮길 때 이슈 상태도 각각 In progress·In review로 함께 바꾸므로, 이슈 상태가 Todo이면 시작 전 이슈로 보고 되돌립니다(보드 조회와 PAT가 필요 없고 `GITHUB_TOKEN`의 `issues: write`만 씁니다). 이 규칙 도입 전에 이미 진행 중이던 이슈는 이슈 상태를 한 번 수동으로 맞춰야 합니다. Blocked by가 100개를 넘거나 상태가 Backlog가 아니면 건드리지 않습니다. 선행 이슈가 '계획 없음'으로 닫혀도 닫힌 것으로 봅니다. 기존 상태를 되돌리거나 건너뛰는 전환은 하지 않습니다.

- **수동 점검**: Actions에서 '개발 보드 상태 자동화'를 `dry_run`(기본 켜짐)으로 실행하면 열린 전체 이슈 중 Backlog와 Todo 사이에서 바뀔 이슈를 변경 없이 보여 줍니다. `dry_run`을 끄면 실제로 반영합니다.
- **인증**: 보드 변경(진행 중·리뷰 대기)에는 조직 Projects 쓰기 권한과 이 저장소의 Issues 읽기 권한을 가진 전용 fine-grained PAT를 발급해 저장소 Actions secret `PROJECT_STATUS_TOKEN`에 등록합니다. 이슈 상태 전환(Backlog ↔ Todo, 진행 중·리뷰 대기 반영)은 PAT 없이 워크플로 `GITHUB_TOKEN`의 `issues: write` 권한을 씁니다. 가능하면 만료 기간을 짧게 설정하고, 개인 관리자 토큰이나 기존 CLI 로그인 토큰을 복사하지 않습니다. 토큰이 없으면 작업이 경고와 함께 건너뛰어집니다. 기본 `GITHUB_TOKEN`으로는 조직의 한국어 Projects 상태를 직접 변경할 수 없습니다.
- **검증**: 등록 및 PR 병합 후 새 테스트 이슈와 유효한 원격 작업 브랜치로 확인합니다. 종료된 이슈와 이미 목표 상태를 지난 이슈는 변경하지 않습니다.
- **주의**: 보드 상태 옵션을 삭제 후 재생성하면 ID가 바뀔 수 있으므로 `project_status.py` 상단의 ID를 갱신합니다. 이슈 상태(Issue status)는 GitHub 공개 미리보기 기능이라 API가 바뀔 수 있습니다.
