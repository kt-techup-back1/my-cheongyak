# CI/CD 운영 기준

## 현재 단계

- 기존 PR 협업 검사는 유지한다. develop/main 병합은 기존 팀 리뷰 규칙을 따른다.
- PR 및 보호 브랜치 push: actionlint로 Actions 문법 및 스크립트 검사, Gitleaks CLI로 변경 커밋의 비밀정보 검사(수동 실행은 전체 도달 가능한 이력 검사).
- PR: GitHub Dependency Review로 신규 High/Critical 취약 의존성 검사. GitHub dependency graph에서 확인되는 의존성만 대상이다.
- Dependabot: GitHub Actions 버전 업데이트 주 1회, 최대 3개 PR, 자동 병합 없음.
- GitHub Secret Scanning 및 Push Protection과 병행한다. 실제 키가 탐지되면 공개 로그에 값을 적지 말고 키를 먼저 폐기/교체한다.
- 외부 Actions는 전체 커밋 SHA 고정, CLI 바이너리는 릴리스 SHA-256 검증, 기본 토큰 읽기 전용, PR에 운영 비밀정보 주입 금지.
- 현재 워크플로에는 Java 소스가 없는 상태에서 성공한 것처럼 보이는 빌드/테스트 작업을 넣지 않는다.

## 백엔드 초기화와 함께 적용할 검증

| 검증 | 적용 조건 및 목표 |
|---|---|
| Gradle Wrapper / JDK | 실제 프로젝트에서 확정된 버전과 경로 기준; Wrapper 검증 |
| 단위 테스트 | test, JUnit5 + Mockito, DB 없이 실행 |
| 통합 테스트 | integrationTest, Testcontainers + PostgreSQL + Flyway; 실패 및 테스트 0건이면 실패 |
| JaCoCo | 실제 테스트 결과로 보고서 생성; OT 목표 커버리지 70%, 적용 범위와 차단 시점은 팀 합의 |
| 코드 스타일 / 품질 | 기존 코딩 컨벤션과 충돌하지 않는 도구 선정, 신규 코드 중심 검사 |
| CodeQL | Java 보안 정적 분석, GitHub Code Scanning 연계 |
| 의존성 | Gradle 실제 resolved graph 제출, Dependabot Gradle 등록, 취약점 검사 |
| Postman E2E | 테스트 전용 DB 및 가상 데이터, 결과 보고서 보관 |
| Docker / Trivy | Dockerfile 도입 후 이미지 빌드와 취약점 검사, High/Critical 차단 정책 합의 |
| CD | 배포 서버·레지스트리·환경 승인 후 설정; PR에서는 배포하지 않음 |

필수 검사 추가는 실제 PR 실행이 통과한 뒤 팀과 협의하여 develop/main에 적용한다. 검사 실패를 무시하는 설정이나 테스트 없는 녹색 체크를 만들지 않는다.