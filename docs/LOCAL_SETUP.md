# 개발 환경 설정과 실행

클론부터 API 호출까지의 절차와, 실행이 안 될 때의 해결 방법입니다. 처음이라면 1~3절만 따라 하면 됩니다.

## 0. 어떤 DB를 쓰나요?

| 구분 | `local` (기본, 권장) | `shared-dev` |
| --- | --- | --- |
| DB | 내 PC의 Docker PostgreSQL | 팀 공용 Supabase |
| 접속 정보 입력 | 필요 없음 | `.env.shared-dev` 파일 필요 |
| 테이블 생성(Flyway) | 앱이 시작할 때 자동 | **자동 적용 안 함** (스키마 담당자만) |
| 데이터 | 내 마음대로 초기화 가능 | 모두가 함께 쓰므로 주의 |

"프로필"은 위 두 환경 중 어느 설정으로 앱을 띄울지 고르는 이름표입니다.

## 1. 준비물

| 도구 | 확인 명령 | 기대 결과 |
| --- | --- | --- |
| Git | `git --version` | 버전 표시 |
| JDK 21 (예: Temurin) | `java -version` | `21`로 시작 |
| Docker Desktop (Linux 컨테이너 모드) | `docker info` | 오류 없이 정보 표시 |

Gradle은 설치하지 않아도 됩니다. 저장소의 `gradlew`가 알맞은 버전을 내려받습니다.

## 2. 처음 실행하기 (local)

아래는 Windows PowerShell 기준입니다. macOS·Linux·WSL에서는 `.\gradlew.bat` 대신 `./gradlew`, `curl.exe` 대신 `curl`을 씁니다.

```powershell
git clone https://github.com/kt-techup-back1/my-cheongyak.git
cd my-cheongyak

docker compose up -d --wait db     # ① DB 켜기
.\gradlew.bat bootRun              # ② 앱 켜기 (프로필을 안 적으면 local)
```

②의 로그에 아래 세 줄이 보이면 성공입니다. 이 터미널은 켜 둡니다.

```text
No active profile set, falling back to 1 default profile: "local"
Successfully applied 2 migrations to schema "public", now at version v2
Started MyCheongyakApplication
```

- 마이그레이션 개수와 번호는 팀이 파일을 추가하면 늘어납니다.
- 두 번째 실행부터는 `Schema "public" is up to date. No migration necessary.`가 정상입니다.
- DB(`mycheongyak`)와 계정은 ①이 처음 실행될 때 `compose.yaml`이 만들고, 테이블은 ②의 Flyway가 만듭니다. 직접 `CREATE DATABASE`를 할 일은 없습니다.

`local`로 켜면 서버가 표본 공고 60건을 자동으로 넣습니다. `1024`는 실제 공고(해링턴 플레이스 문래) 표본이고, `9001`~`9059`는 제목이 `[샘플]`로 시작하는 가상 공고입니다. 이미 있는 공고는 건너뛰므로 직접 바꾼 값은 유지됩니다.

**새 터미널**에서 API를 호출합니다.

```powershell
curl.exe http://localhost:8080/api/v1/announcements/1024
```

`"title":"해링턴 플레이스 문래"`가 포함된 JSON이 나오면 끝입니다. 브라우저에서는 [API 검증 화면](http://localhost:8080/dev/verify)과 [Swagger](http://localhost:8080/swagger-ui.html)를 열 수 있습니다.

| 하고 싶은 일 | 명령 |
| --- | --- |
| 앱 종료 | 앱 터미널에서 `Ctrl+C` |
| DB 끄기 (데이터 유지) | `docker compose down` |
| DB를 처음부터 다시 만들기 (**내 PC 데이터 삭제**) | `docker compose down -v` |

같은 PC에 저장소를 여러 번 클론했거나 Git worktree를 쓰면 **DB 하나를 함께 씁니다**(`compose.yaml`의 `name`). 한 곳의 `down -v`는 모두의 로컬 데이터를 지웁니다.

### 표본 데이터

| ID | 확인할 수 있는 상황 |
| --- | --- |
| `1024` | 문래 기준 표본(상세·자격 분석 기대값) |
| `9001` | 서울, 접수 중, 일반+특별공급 |
| `9002` | 경기, 특별공급 0세대 |
| `9003` | 경기, 접수 예정 |
| `9004` | 서울, 국민주택 |
| `9005` | 경기, 일정·가격·주소 누락, 단지에 연결되지 않은 주택형 |
| `9006` | 서울, 공고일 없음 |
| `9007` | `9001`과 같은 공고일 |
| `9008` | 서울, 원천 미확인(`MISSING_UNCONFIRMED`) |
| `9009` | 경기, 공식 취소(목록 제외 대상) |
| `9010`~`9059` | 지역·접수 상태·주택 구분·공급 유형·주택형 수의 조합 |

- 접수 상태의 날짜는 **처음 넣은 날** 기준입니다. 시간이 지나 어긋나면 DB를 다시 만듭니다(아래 표의 `down -v`).
- 표본 SQL을 고쳐도 이미 들어간 공고는 바뀌지 않습니다. 반영하려면 DB를 다시 만듭니다.
- 표본 없이 켜려면 `.\gradlew.bat bootRun --args='--my-cheongyak.sample-data.enabled=false'`를 씁니다. 이미 들어간 행은 지워지지 않습니다.
- `shared-dev`·`demo`·`test`에서는 넣지 않습니다.
- 가상 공고에는 자격 판정 근거가 없습니다. 자격 분석은 `1024`로 확인합니다.

## 3. IntelliJ에서 실행하기

1. `File > Open`으로 저장소 폴더를 열고 Gradle 프로젝트로 불러옵니다.
2. `Settings > Build, Execution, Deployment > Build Tools > Gradle`의 **Gradle JVM**을 21로 지정합니다.
3. 터미널에서 `docker compose up -d --wait db`로 DB를 켭니다.
4. 오른쪽 위 실행 구성 목록에서 **`MyCheongyak (local)`**을 고르고 ▶(실행) 또는 🐞(디버그)를 누릅니다.

`MyCheongyakApplication`의 `main` 옆 ▶는 프로필 없이 실행되어 `DB 접속 설정이 잘못되었습니다`로 멈춥니다. 위 실행 구성을 사용하세요. 목록에 안 보이면 저장소 루트(`.run` 폴더가 있는 위치)를 열었는지 확인합니다.

## 4. 팀 공용 Supabase로 실행하기 (shared-dev)

Docker를 쓰기 어렵거나 공용 데이터를 확인해야 할 때만 사용합니다.

### 4-1. 접속 정보 받기

스키마 담당자에게 **본인 계정**의 호스트, PROJECT-REF, 역할 이름, 비밀번호를 받습니다. 비밀번호는 메신저 공개 채널·Issue·커밋에 남기지 않습니다.

연결 방식은 Supabase의 **Session pooler(포트 5432)** 를 사용합니다([공식 문서](https://supabase.com/docs/guides/database/connecting-to-postgres)).

| 방식 | 사용 여부 |
| --- | --- |
| Session pooler `…pooler.supabase.com:5432` | **사용** (IPv4 지원) |
| Direct connection `db.<ref>.supabase.co:5432` | IPv6가 안 되는 네트워크에서는 접속 불가 |
| Transaction pooler `…:6543` | 사용하지 않음 (prepared statement 미지원) |

### 4-2. `.env.shared-dev` 만들기

```powershell
Copy-Item .env.example .env.shared-dev     # macOS·Linux·WSL: cp .env.example .env.shared-dev
```

`.env.shared-dev`를 열어 값을 채웁니다. 꺾쇠(`<…>`)까지 통째로 실제 값으로 바꿉니다.

```properties
DATABASE_URL=jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require
DATABASE_USERNAME=<역할이름>.<PROJECT-REF>
DATABASE_PASSWORD=<비밀번호>
SERVICE_ORIGIN=http://localhost:8080
```

Supabase 화면에서 복사한 주소는 그대로 쓸 수 없습니다. 이렇게 나눠 적습니다.

```text
복사한 주소:  postgresql://역할.REF:비밀번호@호스트:5432/postgres

DATABASE_URL      = jdbc:postgresql://호스트:5432/postgres?sslmode=require
DATABASE_USERNAME = 역할.REF
DATABASE_PASSWORD = 비밀번호
```

### 4-3. 실행

```powershell
.\gradlew.bat bootRun --args="--spring.profiles.active=shared-dev"
```

IntelliJ에서는 실행 구성 **`MyCheongyak (shared-dev)`** 를 고릅니다. Docker DB는 필요 없습니다. `local`과 마찬가지로 서버는 내 PC(`127.0.0.1`)에서만 접속됩니다.

- `.env.shared-dev`는 `shared-dev`에서만, 저장소 루트에서 실행할 때 읽습니다. `.gitignore`에 있어 커밋되지 않습니다. 파일 이름을 `.env`로 하면 앱이 읽지 않습니다.
- 값 앞뒤에 따옴표나 공백을 넣지 않습니다. 비밀번호의 `\`는 `\\`로 씁니다.
- 공용 DB에는 테이블을 직접 만들거나 지우지 않습니다. `local` 프로필은 `127.0.0.1`, `localhost`, `[::1]` 중 단일 호스트를 명시한 PostgreSQL JDBC 주소만 허용합니다. 실행 인자나 환경변수로 DataSource·Hikari·Flyway 주소를 덮어써도 같은 기준을 검사합니다.
- 공용 DB에 마이그레이션을 적용하는 일은 스키마 담당자만 합니다([학습 가이드 9절](LEARNING_GUIDE.md#9-db-스키마-변경과-flyway)).

## 5. 설정은 어떤 순서로 적용되나요?

| 실행 방법 | 프로필을 안 적었을 때 |
| --- | --- |
| `gradlew bootRun` | `local` |
| IntelliJ 실행 구성 `MyCheongyak (…)` | 구성에 적힌 값 |
| `java -jar`, IntelliJ `main` 옆 ▶ | 지정 없음 (배포용의 엄격한 기본값, 접속 정보 필수) |

같은 값이 여러 곳에 있으면 **실행 인자 → OS 환경변수 → `.env.shared-dev` → `application.yml`** 순으로 앞의 것이 이깁니다. `.env.shared-dev`를 고쳐도 반영되지 않으면 예전에 등록한 환경변수가 있는지 확인합니다(PowerShell: `Get-ChildItem Env:DATABASE*, Env:SPRING*`).

청약홈 수집을 직접 실행할 때만 `DATA_GO_SERVICE_KEY`(공공데이터포털 서비스 키)가 필요합니다. 비워 두어도 앱과 테스트는 실행됩니다. `local`에서는 OS 환경변수나 개인 실행 구성에 넣고 파일·커밋·로그에 남기지 않습니다.

## 6. 실행이 안 될 때

설정 실수는 앱이 `APPLICATION FAILED TO START`와 함께 **Description(원인)** 과 **Action(해결 방법)** 을 알려 줍니다. 로그 위쪽의 긴 줄보다 이 부분을 먼저 읽으세요.

| 화면에 보이는 문구 | 원인 | 해결 |
| --- | --- | --- |
| `DB 접속 설정이 잘못되었습니다` + `값이 없습니다` | 프로필 없이 실행했거나 `.env.shared-dev`가 없음·비어 있음 | local이면 `bootRun` 또는 실행 구성 사용, shared-dev면 4절 |
| `'url' must start with "jdbc"` | 이 안내가 추가되기 전의 코드 | 최신 `develop`을 반영 |
| `Connection to 127.0.0.1:15432 refused` | DB 컨테이너가 꺼짐 | `docker compose up -d --wait db`, `docker compose ps`에서 `healthy` 확인 |
| `error during connect`, `Cannot connect to the Docker daemon` | Docker Desktop이 꺼짐 | Docker Desktop 실행 후 다시 시도 |
| `port is already allocated` (15432) | 다른 컨테이너·프로그램이 포트 사용 중. 폴더 이름이 `my-cheongyak`이 아니었던 이전 클론의 컨테이너일 수 있음 | `docker ps`로 찾아 `docker stop 컨테이너이름` |
| `password authentication failed` | local: 다른 비밀번호로 만든 옛 볼륨 / shared-dev: 계정·비밀번호 오타, 환경변수가 `.env.shared-dev`를 덮음 | local: `docker compose down -v` 후 다시 / shared-dev: 4-2절, 5절 확인 |
| `Schema validation: missing table` (shared-dev) | 공용 DB에 마이그레이션이 아직 적용되지 않음 | 스키마 담당자에게 알림. 직접 만들지 않음 |
| `checksum mismatch` (local) | 이미 적용한 마이그레이션 파일이 바뀜(브랜치 전환 포함) | 파일을 직접 고쳤다면 되돌림, 아니면 `docker compose down -v` |
| `UnknownHostException: db.…supabase.co` | Direct connection(IPv6) 주소 사용 | Session pooler 주소로 변경 |
| `Tenant or user not found` 류 | pooler 호스트·계정 이름 불일치 | 호스트와 `역할이름.PROJECT-REF` 다시 확인 |
| `Port 8080 was already in use` | 앱이 이미 실행 중 | 기존 실행 종료 |
| `languageVersion=21`을 찾을 수 없다는 Gradle 오류 | JDK 21이 없음 | JDK 21 설치, IntelliJ는 Gradle JVM 확인 |
| 안내의 한글이 깨짐 | 터미널 문자 인코딩 | PowerShell에서 `chcp 65001` 실행 후 다시, 또는 IntelliJ에서 실행 |

그래도 안 되면 `Description` 부분(비밀번호 제외)과 실행 방법을 GitHub Issue에 남겨 주세요.
