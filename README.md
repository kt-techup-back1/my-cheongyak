# my-cheongyak

마이청약(주택 청약 서비스) 백엔드입니다. KT cloud TECH UP 백엔드 3기 1조 기본 프로젝트 레포입니다.

- 요구사항·설계와 작업별 읽는 순서: [산출물 README](산출물/README.md)
- 협업 규칙과 시작 방법: [docs/GUIDE.md](docs/GUIDE.md)
- 코드 구조·요청 흐름·테스트·새 API·DB 변경 절차(비전공자용 학습 안내): [docs/LEARNING_GUIDE.md](docs/LEARNING_GUIDE.md)
- 기본 브랜치: `develop` (기능 PR은 여기로), 발표용: `main`

## 로컬 실행

JDK 21과 Docker의 Linux 컨테이너 모드가 필요합니다. 저장소의 Gradle Wrapper 9.8.2로 Spring Boot 4.1.3을 빌드합니다. 팀 공용 Supabase와 같은 PostgreSQL 17.12를 사용하며 로컬 DB는 루프백의 15432 포트에 연결합니다. Swagger UI는 springdoc 3.1.1로 제공합니다.

```powershell
java -version
docker info
docker compose up -d --wait db
.\gradlew.bat bootRun --args="--spring.profiles.active=local"
```

WSL·macOS·Linux에서는 `./gradlew`와 `curl`을 사용합니다. 서버가 뜨면 별도 터미널에서 문래 Fixture를 로딩합니다. 로컬 프로필의 시작 로그에서 Flyway V1·V2 마이그레이션 적용을 확인할 수 있습니다. Fixture 로딩을 반복해도 같은 데이터가 추가되지 않습니다.

```powershell
docker compose cp fixtures/munrae.sql db:/tmp/mycheongyak-munrae.sql
docker compose exec -T db psql -v ON_ERROR_STOP=1 -U mycheongyak -d mycheongyak -f /tmp/mycheongyak-munrae.sql
curl.exe http://localhost:8080/api/v1/announcements/1024
```

- [API 검증 화면](http://localhost:8080/dev/verify)에서 200·400·404와 비회원 생성 501을 호출합니다. 화면은 공개 상세 응답과 허용한 오류 코드만 표시합니다.
- [Swagger](http://localhost:8080/swagger-ui.html)는 승인된 첫 통합 명세와 개발 전용 501을 표시합니다. 요청은 같은 출처의 검증 화면과 터미널에서 실행합니다.
- 공고번호 `2026000560`은 해링턴 플레이스 문래의 원천 번호입니다. API 상세 ID는 `1024`, 일반공급 ID는 `2050`, 84A ID는 `3101`입니다.
- 종료할 때 서버 터미널에서 Ctrl+C를 누르고 `docker compose down`으로 DB 컨테이너를 정리합니다.

`shared-dev` 프로필에는 `DATABASE_URL`(JDBC URL), `DATABASE_USERNAME`, `DATABASE_PASSWORD`, `SERVICE_ORIGIN`(브라우저의 정확한 서비스 출처)을 환경변수로 설정합니다. Flyway 자동 적용은 `local`에만 활성화됩니다. 공용 DB는 스키마 담당자가 적용한 뒤 사용합니다. `demo`에서는 상세 API만 공개하고 Swagger에도 상세만 표시합니다. 앱과 검증 화면은 같은 주소로 접속하며 로컬 기본 출처는 `http://localhost:8080`입니다.

## 테스트와 팀 개발

```powershell
.\gradlew.bat test
.\gradlew.bat integrationTest
.\gradlew.bat clean check assemble
python .github/scripts/verify-backend-reports.py
```

`test`는 Docker 없이 단위 테스트와 ArchUnit 계층 규칙을 실행합니다. `integrationTest`는 같은 PostgreSQL 이미지의 독립 컨테이너를 생성하고 Testcontainers JDBC 값으로 Flyway V1·V2를 적용합니다. `check`는 단위·통합 테스트, Checkstyle, JaCoCo 합산 LINE 70%를 검사합니다. [JaCoCo HTML 리포트](build/reports/jacoco/test/html/index.html)는 실행 후 생성됩니다. `build.gradle` 의존성을 변경하면 `.\gradlew.bat dependencies --write-locks`(WSL/macOS/Linux: `./gradlew dependencies --write-locks`)로 `gradle.lockfile`을 함께 갱신합니다.

담당자는 [팀 준비 문서의 시작 파일과 인수 테스트](docs/TEAM_PREPARATION.md#스켈레톤-기준-시작점)에서 자신의 API 또는 수집 작업을 선택합니다. [인수인계](docs/SKELETON_HANDOFF.md#공용-표본과-기대값)의 S01·S03·S06을 공유하고, `fixtures/`의 입력과 기대값으로 테스트를 작성합니다.
