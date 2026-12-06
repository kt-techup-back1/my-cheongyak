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
