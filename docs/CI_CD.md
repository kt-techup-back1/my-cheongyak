# CI/CD 운영 기준

## 결정 (2026-12-06)

- 코드 품질: SonarQube Cloud. 코드 스타일: Checkstyle.
- 커버리지: 전체 프로덕션 Java 코드의 LINE 기준 70% 이상을 첫 백엔드 PR부터 강제한다. 단위/통합 테스트 실행 데이터를 합산한다. 임의 제외로 수치를 부풀리지 않는다.
- 병합 정책: 보안·빌드·단위/통합 테스트 및 커버리지·Checkstyle 통과 필수. 팀 리뷰 1명 등 기존 협업 규칙은 유지한다. Sonar 추가 품질 결과는 초기에는 리뷰 참고(보안 발견은 해결).
- 배포: 서버/레지스트리 선정 전 CD 보류.

## 현재 적용

- PR 및 보호 브랜치 push: actionlint, Gitleaks(변경 커밋; 수동 실행 시 전체 도달 가능한 이력), PR Dependency Review(신규 High/Critical 취약 의존성).
- GitHub Secret Scanning, Push Protection, Dependency Graph, Dependabot 보안 업데이트, CodeQL 기본 설정. CodeQL 언어는 소스 초기화 이후 Java 포함 여부 재검증.
- Dependabot Actions 주간 업데이트, 최대 3개 PR, 자동 병합 없음.
- 외부 Actions는 전체 커밋 SHA 고정, CLI 바이너리는 HTTPS 전용 다운로드·리디렉션과 SHA-256 검증, 토큰 최소 권한, PR에 운영 비밀정보 미주입.
- 비밀정보 발견 시 공개 로그에 원문을 남기지 말고 키 폐기/교체. 테스트에는 가상 데이터만 사용한다.

## 백엔드 초기화 PR에서 연결 (실행 전제)

현재 develop에는 Gradle/Java 소스가 없다. 재사용 워크플로를 준비했으며, 초기화 PR에서 아래 호출 워크플로를 추가한다. 루트 단일 Gradle 프로젝트 기준이며 실제 경로가 달라지면 함께 수정한다. 준비된 워크플로는 직접 호출 전에는 실행되지 않으며 가짜 성공 체크를 생성하지 않는다.

```yaml
name: Backend CI
on:
  pull_request:
    branches: [develop, main]
  push:
    branches: [develop, main]
permissions:
  contents: read
jobs:
  backend:
    uses: ./.github/workflows/backend-ci.yml
    secrets:
      SONAR_TOKEN: ${{ secrets.SONAR_TOKEN }}
```

- Java 21, 검증된 Gradle Wrapper와 Checkstyle 설정(팀 컨벤션)을 루트에 추가한다.
- Gradle에 `test`, `integrationTest`, `jacocoTestReport`, `jacocoTestCoverageVerification`, Checkstyle을 연결한다. JaCoCo XML을 활성화하고 두 테스트 실행 데이터와 production class를 합산한다. LINE/COVEREDRATIO 최소 0.70. 검증 작업은 실제 테스트/리포트 작업에 의존한다.
- 기본 단위 테스트 JUnit5/Mockito, 통합 테스트 Testcontainers/PostgreSQL/Flyway. 운영/공용 Supabase 연결 금지. 컨테이너 기동 실패와 테스트 0건/전부 skip은 실패한다.
- 재사용 CI가 실제 테스트 XML과 aggregate JaCoCo XML의 LINE 수치까지 독립적으로 검사한다. Gradle 기본 보고서 경로와 동일하게 설정한다.
- 문서·OpenAPI만 변경하는 PR은 저장소 검사와 계약 예제로 검증한다. 첫 백엔드·스켈레톤 PR부터 대표 상세 200/400/404, 개발 계약 501, 격리 PostgreSQL에서 Flyway와 실제 조회를 실행하며 전체 프로덕션 LINE 70%를 적용한다. 테스트 태스크별 JaCoCo 실행 데이터가 각각 존재하고 집계 리포트에 둘 다 입력됐음을 확인한다. 한쪽을 제거하면 검증이 실패하는 경우를 인수에 포함한다.
- 최초 호출 PR에서 실제 성공 및 의도된 실패(0건, 70% 미달, 실패 테스트)를 검증하고 GitHub Actions의 실제 체크 이름을 develop/main 필수 체크로 추가한다. 현재 미존재 체크를 등록해 병합을 막지는 않는다.
- Gradle resolved dependency graph 제출, Dependabot Gradle 추가, 기존 의존성 취약점 검사. Java CodeQL 적용 검증.
- Postman/Newman E2E는 API와 테스트 서버 준비 후 연결한다. Dockerfile 작성 시 Trivy 검사 추가. k6는 별도 실행.

## SonarQube Cloud 연결 절차

1. 조직 및 프로젝트 등록 확인 완료 (2026-12-06). 조직 키: kt-techup-back1, 프로젝트 키: kt-techup-back1_my-cheongyak.
2. GitHub Actions 방식으로 분석한다. SonarQube Cloud 프로젝트 설정에서 중복 자동 분석이 꺼져 있는지 확인한다.
3. SONAR_TOKEN 등록 및 일회성 API 인증 확인 완료. 별도 인증 확인 작업은 제거하고 실제 분석 단계에서만 사용한다. 사용자 지정 유효기간 60일(예상 만료 2027-02-04). 만료 전 교체하고 토큰 원문은 파일/채팅/로그에 넣지 않는다.
4. 백엔드 초기화 시 Gradle Sonar 플러그인(org.sonarqube, 현재 후보 7.6.0.18749)을 실제 Wrapper와 호환성 확인 후 고정한다. 재사용 CI의 sonar 단계는 컴파일/테스트/커버리지 검증 후 실행되며 JaCoCo XML 및 JUnit 결과 경로와 프로젝트 키를 전달한다. fork PR 및 Dependabot 실행에서는 토큰 분석을 제외한다. pull_request_target로 PR 코드를 실행하지 않는다.
5. 실제 Java 분석 결과와 Quality Gate를 확인한다. Quality Gate 자체는 현재 참고용이며 분석 실행 오류는 CI 실패로 처리한다. Sonar를 필수 체크로 확대할 경우 누락된 secret이나 외부 서비스 장애 때의 운영 절차도 합의한다.

## CD

Docker 이미지 빌드/검사, GHCR 게시, 환경별 승인, Health Check 및 롤백은 배포 환경 확정 후 추가한다. PR에서 실제 배포하지 않는다.
## Repository-only Sonar analysis

Before Gradle initialization, repository-sonar.yml uses the official SHA-pinned SonarScanner action to analyze .github and waits for the real Quality Gate. Automatic Analysis stays disabled. The temporary scanner stops when root Gradle files appear; the initialization PR must remove this temporary workflow and activate the Gradle caller in the same change. It is not a required branch check and does not expose tokens to fork or Dependabot PRs.

## 공통 설정 소유권 및 Actions 보안 감사

- .github, 빌드/Wrapper, Checkstyle, 컨테이너, security 패키지, DB 마이그레이션 및 CI 운영 문서는 저장소 관리자 두 명을 CODEOWNERS로 지정한다. 도메인별 소유권은 담당자 확정 후 추가한다.
- 대상 브랜치에 CODEOWNERS가 병합되면 자동 리뷰 요청이 적용된다. 승인 필수 설정은 기존 팀 협업 정책과 함께 확인한다.
- zizmor는 GitHub Actions의 위험한 표현식, 권한, 캐시 및 공급망 구성을 검사한다. 공식 Action과 검사 도구 버전을 고정하고 오프라인 검사 및 중간 이상 심각도 정책을 적용한다. 결과는 PR 검사에 표시한다. 코드 스캔 쓰기 권한을 추가하지 않는다.
- 실제 검사 통과 이후 필수 체크 추가 여부를 확인한다. Scorecard는 전체 공급망 성숙도 진단용으로 별도 검토하며 당장 중복 검사 게이트로 추가하지 않는다.
- 백엔드 초기화 후 Gradle 의존성 검사, Java CodeQL, Checkstyle/JaCoCo 및 테스트를 활성화하고 Dockerfile 도입 후 이미지 스캔, 배포 결정 후 SBOM/서명/헬스체크를 검토한다.
- Dependabot normal version updates use a 7-day cooldown to avoid adopting freshly released dependencies immediately. Security updates are not delayed by cooldown.

## 공급망 보안 정기 진단

- OpenSSF Scorecard CLI는 공식 릴리스의 HTTPS 다운로드 및 SHA-256 검증 후 실행한다. 매주 금요일 18:00 KST 및 수동 실행으로 기본 브랜치의 저장소 보안 성숙도를 진단한다. 워크플로 변경 PR에서도 연결을 검증한다.
- 결과 JSON은 Actions artifact로 14일 보관한다. 별도 PAT, OIDC 쓰기 권한, 외부 결과 공개, 점수 기준의 병합 차단은 사용하지 않는다. 읽기 전용 토큰에서 확인 불가능한 항목은 미확인으로 해석한다.
- 점수는 보안 취약점의 유무를 뜻하지 않으며, 미구현 릴리스·테스트 관련 항목 때문에 초기 점수가 낮을 수 있다.

## Spring Boot 초기화 이후 후속 체크리스트

- [ ] Gradle Dependency Locking: 실제 resolved dependencies의 lockfile 생성 및 리뷰, Dependabot 갱신 시 함께 검증.
- [ ] Gradle Dependency Verification: 신뢰할 수 있는 저장소·artifact를 검증하고 verification-metadata.xml 생성/리뷰. 임의 checksum 승인 금지.
- [ ] Gradle Dependency Submission + Dependabot Gradle: 실제 프로젝트의 의존성 그래프 제출 후 취약점 조회 및 PR 검사 검증.
- [ ] Checkstyle: 팀 코딩 컨벤션과 일치하는 규칙 설정.
- [ ] JaCoCo: 단위·통합 테스트 합산 LINE 70% 이상 및 실제 보고서 검증.
- [ ] ArchUnit: 실제 패키지 구조에 맞춰 계층/도메인 의존성 규칙 테스트. 초기 스캐폴딩과 허용 의존성을 확인한 후 적용.
- [ ] Java CodeQL 및 Sonar: 실제 빌드 기반 분석, 기존 repository-only Sonar 제거, Quality Gate 결과 확인.
- [ ] OSV-Scanner: resolved dependency graph 기반 기존 취약점 검사와 비교하여 탐지 공백이 있을 때 추가.
- [ ] Postman E2E 및 OWASP ZAP: 테스트 전용 실행 서버 준비 후 검토. 운영 서버 자동 공격 금지.
- [ ] Docker/Trivy 및 SBOM: Dockerfile과 배포 환경 준비 후 적용. Cosign 및 release automation은 실제 릴리스 정책 결정 후 검토.

위 초기화 의존 항목은 현재 실행하지 않는다. 빈 검사나 성공으로 위장하는 placeholder를 추가하지 않으며, 실제 성공/실패 테스트를 확인한 뒤 필수 체크를 등록한다.
## 저장소 보호 정책 (2026-12-06)

- develop의 기존 필수 검사 7개를 유지하고 Actions security audit(zizmor)를 추가하여 총 8개 필수 검사로 운영한다.
- develop에서 CODEOWNERS 대상 변경은 지정된 관리자 중 작성자가 아닌 소유자 승인을 받아야 한다. 일반 변경은 기존 팀원 1명 승인 정책을 유지한다.
- GitHub Actions는 저장소 수준에서 전체 길이 commit SHA 고정을 강제한다. 신규 Action 도입 및 Dependabot 갱신 후 실제 실행을 검증한다.
- 비공개 취약점 신고 기능을 활성화하고 SECURITY.md에 신고 방법을 명시한다.
- main에 CODEOWNERS 및 zizmor 워크플로가 반영된 뒤 main의 소유자 승인 및 필수 검사 정책을 동일하게 적용한다. 선행 설정으로 발표용 PR을 막지 않는다.
- 보호 브랜치 main/develop의 강제 push 및 삭제는 별도 Ruleset에서 모든 사용자에게 금지한다. PR 승인·필수 검사 우회는 ci-maintainers 팀(현재 1wxxk 단독)의 PR-only 권한으로 제한하고 비상 상황에만 사용한다. 관리자 전체 우회는 제거했으며 다른 조직 관리자가 규칙 자체를 수정할 권한은 별개다. 기존 필수 검사와 리뷰 1명 승인, CODEOWNERS(develop), 대화 해결 요구를 유지한다. Sonar 및 Java 빌드 검사 필수화는 초기화 후 실제 실행 검증을 거쳐 결정한다.
## CI 실행 최적화 및 OpenAPI 검사

- 일반 CI는 workflow/ref별 Concurrency로 오래된 실행을 취소한다. 자동 분류는 이벤트 유실 방지를 위해 제외하고, backend-ci 재사용 워크플로의 Concurrency는 초기화 PR의 호출부에서만 설정한다.
- PR은 base SHA와 merge commit, push는 before SHA와 HEAD의 변경 경로를 비교한다. 문서만 변경하면 Actionlint, zizmor 및 초기화 전 Sonar 분석의 불필요한 단계를 생략한다. 수동 실행, 비교 실패 또는 불명확한 이벤트는 전체 검사한다. 필수 체크 이름은 유지하며 Secret scan과 Dependency review는 기존대로 실행한다.
- Redocly CLI는 .github/tools/openapi에 정확한 버전과 npm lockfile을 두고, npm ci --ignore-scripts로 설치한다. 두 OpenAPI 명세를 minimal 규칙으로 검증하며 오류는 실패, 경고는 리뷰 참고로 처리한다. 신규 명세 검사는 실제 PR 성공 후 병합 조건 등록을 검토한다.
- CI 요약은 GitHub Actions Job Summary에서 확인한다. 주요 백엔드 JUnit XML, JaCoCo 및 Checkstyle 결과는 60일 보존한다. Scorecard 보존 기간은 기존 14일을 유지한다.
- 초기화 이후 Gradle 캐싱, Java 테스트 필수 체크, Dependency Submission, Java CodeQL, Gradle Sonar, API 계약 및 E2E 테스트를 실제 실행으로 검증한다. 배포 단계에 Docker Buildx, Hadolint, Trivy, GHCR, 헬스 체크 및 롤백을 검토한다.

## KT 선택 과업 완료 기준

기존 필수 검사와 중간 발표 범위는 유지합니다. 다음은 후속 통합 검증 계획이며 현재 완료된 결과가 아닙니다.

- k6: 격리된 테스트 서버와 가상 공고 1만 건을 준비하고 목록·상세·복합 검색의 고정 요청 조합으로 동시 가상 사용자 20명, 3분 유지 부하를 우선 제안합니다. 워밍업과 측정 구간을 분리하고 동일 데이터·환경·시나리오로 개선 전후 p95, 요청/초, 오류율, 변경 근거를 기록합니다. 목표 p95 500ms 이하·오류율 1% 미만은 팀 검토 후 확정합니다. 운영 서버에 무단 부하를 가하지 않습니다.
- Docker·GitHub Actions: Gradle 빌드·단위/통합 테스트 및 커버리지 검증 → Docker 이미지 빌드·검사 → 승인된 테스트/배포 환경에 이미지 배포 → Health Check 및 대표 API 스모크 테스트 순으로 검증합니다. 실패 시 기존 정상 이미지로 복구할 절차를 검증하고 실행 로그를 증거로 남깁니다. 서버·레지스트리 선정 전 CD 보류 결정을 유지합니다.
