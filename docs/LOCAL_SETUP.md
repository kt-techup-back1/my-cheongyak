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

Python 3이 있다면 저장소 루트에서 `python scripts/dev_doctor.py`를 실행해 Git, Java 21, Docker, DB 준비 상태와 포트 사용 여부를 읽기 전용으로 확인할 수 있습니다. macOS에서 `python`이 없다면 `python3 scripts/dev_doctor.py`를 사용하세요. 포트 사용은 이미 실행한 앱이나 DB 때문일 수도 있으므로 그 자체가 오류는 아닙니다. 이 진단은 앱 실행과 DB 접속을 대신 검증하지 않습니다.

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

- 화면(React)도 ②가 함께 준비합니다. **Node.js를 설치하거나 npm을 실행할 필요가 없습니다.** 처음에는 Gradle이 정해진 버전의 Node.js와 화면 패키지를 내려받아 더 오래 걸리고, 화면 소스가 그대로면 다음 실행부터 `:buildFrontend UP-TO-DATE`로 건너뜁니다.
- 화면 준비에 실패해도 서버는 켜집니다. 마지막으로 성공한 화면을 쓰고, 없으면 `/`에서 안내를 보여 줍니다. API와 Swagger는 그대로 사용할 수 있습니다.
- 마이그레이션 개수와 번호는 팀이 파일을 추가하면 늘어납니다.
- 두 번째 실행부터는 `Schema "public" is up to date. No migration necessary.`가 정상입니다.
- DB(`mycheongyak`)와 계정은 ①이 처음 실행될 때 `compose.yaml`이 만들고, 테이블은 ②의 Flyway가 만듭니다. 직접 `CREATE DATABASE`를 할 일은 없습니다.

`local`로 켜면 서버가 표본 공고 60건을 자동으로 넣습니다. `1024`는 실제 공고(해링턴 플레이스 문래) 표본이고, `9001`~`9059`는 제목이 `[샘플]`로 시작하는 가상 공고입니다. 이미 있는 공고는 건너뛰므로 직접 바꾼 값은 유지됩니다.

**새 터미널**에서 API를 호출합니다.

```powershell
curl.exe http://localhost:8080/api/v1/announcements/1024
```

`"title":"해링턴 플레이스 문래"`가 포함된 JSON이 나오면 끝입니다. 브라우저에서는 [서비스 화면](http://localhost:8080/), [API 검증 화면](http://localhost:8080/dev/verify), [Swagger](http://localhost:8080/swagger-ui.html)를 열 수 있습니다.

IntelliJ의 HTTP Client를 사용할 수 있다면 [로컬 요청 예제](../requests/local.http)에서 각 요청 옆 실행 버튼을 눌러 상세 조회의 200·400·404 응답도 확인할 수 있습니다. 이 파일은 `localhost`만 호출합니다.

| 하고 싶은 일 | 명령 |
| --- | --- |
| 앱 종료 | 앱 터미널에서 `Ctrl+C` |
| 화면 빌드를 건너뛰고 켜기 | `.\gradlew.bat bootRun -PskipFrontend` (마지막으로 성공한 화면 또는 안내를 표시) |
| 앱까지 컨테이너로 켜기 (배포 이미지 확인용) | `docker compose --profile full up --build`, 끌 때 `docker compose --profile full down` |
| DB 끄기 (데이터 유지) | `docker compose down` |
| DB를 처음부터 다시 만들기 (**내 PC 데이터 삭제**) | 아래 초기화 절차를 따릅니다 |

같은 PC에 저장소를 여러 번 클론했거나 Git worktree를 쓰면 **DB 하나를 함께 씁니다**(`compose.yaml`의 `name`). 한 곳의 `down -v`는 모두의 로컬 데이터를 지웁니다.

### 로컬 DB 초기화 전 확인

초기화는 복구할 수 없습니다. 다른 클론이나 worktree의 로컬 데이터도 함께 지워지므로 필요한 데이터는 먼저 백업하세요. 공용 Supabase는 초기화 대상이 아닙니다.

1. `docker context show`와 `docker context inspect`로 현재 Docker 대상이 본인 PC인지 확인합니다. 로컬 소켓이라도 원격으로 전달될 수 있으므로 확신이 없으면 중단합니다.
2. `python scripts/local_db.py inspect`로 대상 context와 `my-cheongyak_local-db` 볼륨을 확인합니다. macOS·Linux에서 필요하면 `python3`을 사용하세요. 이 도구는 `DOCKER_HOST`·`DOCKER_CONTEXT`가 설정된 환경을 거부합니다.
3. 앱을 종료하고 `docker compose down`으로 DB 컨테이너를 제거합니다. 데이터 볼륨은 남습니다. 다른 컨테이너가 볼륨을 사용하고 있으면 초기화 도구가 중단합니다.
4. `python scripts/local_db.py reset`을 실행하고 출력된 대상과 공유 범위를 다시 확인한 다음, 삭제하려면 요청된 볼륨 이름을 정확히 입력합니다. 도구는 볼륨 이름·Compose 라벨·드라이버를 검사하고 지정된 볼륨 하나만 삭제합니다. 취소하려면 다른 값을 입력하거나 Ctrl+C를 누릅니다.
5. `docker compose up -d --wait db`로 새 DB를 만들고 앱을 `local`로 시작합니다. Flyway가 스키마를 적용하고 표본 데이터가 활성화된 경우 다시 적재합니다. 직접 작성한 데이터는 복구되지 않습니다.

볼륨이 아직 없으면 확인 도구는 실패합니다. 초기화할 데이터가 없는 상태이므로 DB를 시작하면 됩니다. `docker compose down`의 대상은 현재 Compose 설정에 따르므로 평소와 다른 설정이나 원격 context라면 실행하지 마세요.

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

- 접수 상태의 날짜는 **처음 넣은 날** 기준입니다. 시간이 지나 어긋나면 위 초기화 절차로 DB를 다시 만들 수 있습니다.
- 표본 SQL을 고쳐도 이미 들어간 공고는 바뀌지 않습니다. 반영하려면 DB를 다시 만듭니다.
- #337(문래 표본 주택 유형 추가) 반영 전에 표본을 넣은 DB는 문래 공고의 주택 유형이 비어 있어 회원 자격 분석이 모두 `UNSUPPORTED_SUPPLY`로 나옵니다(#324). DB를 다시 만들지 않고, DB 컨테이너가 켜진 상태에서 아래 명령을 한 번 실행하면 됩니다. `UPDATE 0`이면 바꿀 것이 없다는 뜻입니다.

  ```bash
  docker compose exec db psql -U mycheongyak -d mycheongyak -c "UPDATE announcement SET housing_type = 'PRIVATE_APT' WHERE id = 1024 AND notice_fingerprint = 'fixture:2026000560' AND housing_type = 'UNKNOWN';"
  ```

- 표본 없이 켜려면 `.\gradlew.bat bootRun --args='--my-cheongyak.sample-data.enabled=false'`를 씁니다. 이미 들어간 행은 지워지지 않습니다.
- `shared-dev`·`test`와 운영에서는 넣지 않습니다. `demo`는 `DEMO_SAMPLE_DATA_ENABLED=true`일 때만 문래 공고 1건을 넣으며(가상 공고 제외), 배포 계정은 시퀀스를 바꿀 수 없어 공고 ID가 `1024`가 아닌 자동 번호입니다. 목록 API에서 ID를 확인합니다.
- 가상 공고에는 자격 판정 근거가 없습니다. 자격 분석은 `1024`로 확인합니다.

처음 실행한 뒤 새 터미널에서 `curl.exe http://localhost:8080/api/v1/announcements/1024`와 `curl.exe http://localhost:8080/api/v1/announcements/9001`을 각각 호출하세요. 1024는 문래 공고, 9001은 제목이 `[샘플]`로 시작하는 가상 공고가 반환됩니다. macOS·Linux는 `curl`을 사용합니다. 404가 나오면 `local` 프로필과 표본 데이터 활성화 여부, 앱 로그의 표본 적재 메시지를 확인하세요. 이미 존재하던 데이터는 자동으로 덮어쓰지 않습니다.

### 회원 가입·로그인과 JWT 설정

`local`·`shared-dev`·`development`·`test`에서는 **아무것도 설정하지 않아도** 앱이 뜨고 가입·로그인이 됩니다. 저장소에 개발용 키를 두지 않고, 앱이 켜질 때마다 임의 키를 만듭니다.

```bash
curl -i -X POST http://localhost:8080/api/v1/auth/signup -H 'Origin: http://localhost:8080' -H 'Content-Type: application/json' \
  -d '{"email":"me@example.test","password":"local-only-password","notificationChoice":{"inApp":true,"email":false}}'
curl -i -X POST http://localhost:8080/api/v1/auth/login -H 'Origin: http://localhost:8080' -H 'Content-Type: application/json' \
  -d '{"email":"me@example.test","password":"local-only-password"}'
```

응답의 `accessToken`을 `Authorization: Bearer <값>` 헤더에 넣으면 회원 API를 호출할 수 있습니다.

- 앱을 다시 켜면(DevTools 자동 재시작 포함) 이전 Access는 401입니다. 다시 로그인합니다. 재시작해도 같은 토큰을 쓰고 싶으면 아래 세 환경변수를 직접 지정합니다.
- Refresh 쿠키는 모든 환경에서 `Secure`입니다. Chrome·Firefox는 `http://localhost`를 예외로 저장하지만, 브라우저에 따라 저장하지 않을 수 있습니다.

| 실행 환경 | JWT 설정을 비웠을 때 |
| --- | --- |
| `local`·`shared-dev`·`development`·`test`·`demo` | 실행마다 임의 키 생성 |
| 프로필 없음(운영) 및 그 밖의 프로필 | **시작 실패** |

운영에서는 `ACCESS_JWT_ISSUER`, `ACCESS_JWT_AUDIENCE`, `ACCESS_JWT_SECRET_BASE64`(32바이트 이상 난수의 Base64, 예: `openssl rand -base64 32`)를 배포 환경의 비밀값 관리로 주입합니다. 파일이나 Git에 남기지 않고 환경마다 다른 값을 씁니다. 세 값 중 일부만 있거나 형식이 틀리면 어느 환경에서도 시작하지 않습니다. 운영의 가입·로그인·재발급·로그아웃은 기본으로 닫혀 있습니다. `demo` 검증을 마친 뒤 `SIGN_IN_ENABLED=true`와 `SERVICE_ORIGIN`(서비스 주소)을 함께 지정합니다(하나라도 없으면 403). 관심 공고 API도 운영에서는 기본으로 닫혀 있으며 `ALERT_API_ENABLED=true`로 엽니다.

비회원 임시 답변과 자격 분석은 `GUEST_API_ENABLED`로 여닫습니다. `local`·`shared-dev`·`development`·`test`·`demo`는 기본 켜짐, 프로필 없음(운영)은 기본 꺼짐입니다. 추천·자격 요약·가점·시설·도보 경로도 같은 설정을 따르지만 운영에서는 설정을 켜도 열리지 않습니다.

### 카카오맵 화면 설정

지도 표시와 주소·단지 검색에 `KAKAO_MAPS_JS_KEY`를 사용합니다. 카카오디벨로퍼스 앱에서 카카오맵을 활성화하고 JavaScript 키의 SDK 도메인에 실제 접속 주소(예: `http://localhost:8080`)를 등록합니다. 자세한 설정은 [프런트엔드 안내](../frontend/README.md#카카오맵-연결)를 참고하세요.

### 카카오 로그인 설정

카카오 로그인 API는 개발 프로필에서만 열립니다. `KAKAO_REST_API_KEY`, `KAKAO_CLIENT_SECRET`, Redirect URI 중 하나라도 비면 앱은 뜨고 카카오 로그인만 `503`을 반환합니다. `local` 프로필은 `.env` 파일을 읽지 않으므로 OS 환경변수나 IDE 실행 구성에 넣습니다.

| 환경변수 | 용도 |
| --- | --- |
| `KAKAO_REST_API_KEY` | 카카오 REST API 키. 도보 경로와 청약홈 공고 주소의 좌표 변환에도 씁니다. |
| `KAKAO_CLIENT_SECRET` | 카카오 로그인 클라이언트 시크릿 |
| `KAKAO_LOGIN_REDIRECT_URI` | 카카오 개발자 콘솔에 등록한 콜백 주소. `local`은 비우면 `http://localhost:8080/api/v1/auth/kakao/callback`을 씁니다. |
| `KAKAO_ADMIN_KEY` | 회원 탈퇴 뒤 카카오 연결 해제에만 씁니다. 비우면 탈퇴는 되고 연결 해제만 실패로 기록됩니다. |

## 3. IntelliJ에서 실행하기

1. `File > Open`으로 저장소 폴더를 열고 Gradle 프로젝트로 불러옵니다.
2. `Settings > Build, Execution, Deployment > Build Tools > Gradle`의 **Gradle JVM**을 21로 지정합니다.
3. 터미널에서 `docker compose up -d --wait db`로 DB를 켭니다.
4. 오른쪽 위 실행 구성 목록에서 **`서버 실행 - 로컬 개발 환경`**을 고르고 ▶(실행) 또는 🐞(디버그)를 누릅니다.

`MyCheongyakApplication`의 `main` 옆 ▶는 프로필 없이 실행되어 `DB 접속 설정이 잘못되었습니다`로 멈춥니다. 위 실행 구성을 사용하세요. 목록에 안 보이면 저장소 루트(`.run` 폴더가 있는 위치)를 열었는지 확인합니다.

이 구성은 Gradle의 `bootRun`을 실행하므로 화면도 함께 준비합니다. 별도 Node.js 설정은 필요 없습니다.

`docker compose --profile full`의 앱은 `development` 프로필로 실행됩니다. `local` 프로필은 내 PC의 DB와 접속만 허용해 컨테이너에서 쓸 수 없기 때문이며, 표본 공고는 자동으로 들어가지 않습니다. 같은 DB에 `bootRun`으로 한 번 넣어 둔 표본은 그대로 보입니다. 8080 포트를 함께 쓰므로 `bootRun`과 동시에 켜지 않습니다.

## 4. 팀 공용 Supabase로 실행하기 (shared-dev)

Docker를 쓰기 어렵거나 공용 데이터를 확인해야 할 때만 사용합니다.

### 4-1. 접속 정보 받기

스키마 담당자에게 **본인 계정**의 호스트, PROJECT-REF, 역할 이름, 비밀번호를 받습니다. 비밀번호는 메신저 공개 채널·Issue·커밋에 남기지 않습니다.
계정은 `mc_이름` 형식의 역할(예: `mc_dongyun`)이고, 접속할 때의 사용자 이름은 `mc_dongyun.PROJECT-REF`입니다. 담당자가 본인 몫의 `.env.shared-dev` 내용을 1:1로 전달합니다. 다른 사람의 계정을 빌려 쓰지 않습니다.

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

IntelliJ에서는 실행 구성 **`서버 실행 - 공용 개발 환경`**을 고릅니다. Docker DB는 필요 없습니다. `local`과 마찬가지로 서버는 내 PC(`127.0.0.1`)에서만 접속됩니다.

- `.env.shared-dev`는 `shared-dev`에서만, 저장소 루트에서 실행할 때 읽습니다. `.gitignore`에 있어 커밋되지 않습니다. 파일 이름을 `.env`로 하면 앱이 읽지 않습니다.
- 값 앞뒤에 따옴표나 공백을 넣지 않습니다. 비밀번호의 `\`는 `\\`로 씁니다.
- **내 계정으로 할 수 있는 일**: 앱 테이블의 조회·추가·수정·삭제뿐입니다. 테이블 생성·변경·삭제, `TRUNCATE`, 마이그레이션 이력(`flyway_schema_history`) 조회는 거부됩니다.
- **연결 한도**: 계정당 동시 접속은 5개입니다. `shared-dev`에서는 연결 풀을 최대 3개(최소 유휴 1개)로 제한해 두었으니, 앱이나 IDE 실행을 여러 개 동시에 켜 두지 않습니다.
- **열어 둔 트랜잭션**: DB 도구에서 `BEGIN` 뒤 60초 넘게 아무 명령도 보내지 않으면 서버가 연결을 끊습니다. IDE 디버거로 `@Transactional` 메서드 안의 중단점에 60초 넘게 멈춰 있어도 같고, 이어서 실행하면 `terminating connection due to idle-in-transaction timeout`이 납니다. 트랜잭션 밖에서 쉬는 연결은 끊기지 않습니다.
- **비밀번호 변경**: 받은 비밀번호는 처음 접속한 뒤 바꾸는 것을 권장합니다. `psql`에서 `\password`를 쓰면 비밀번호가 PC에서 암호화되어 전송되므로 서버 로그에 평문이 남지 않습니다. `.env.shared-dev`의 `DATABASE_PASSWORD`도 같이 바꿉니다.
- 공용 DB에는 테이블을 직접 만들거나 지우지 않습니다. `local` 프로필은 `127.0.0.1`, `localhost`, `[::1]` 중 단일 호스트를 명시한 PostgreSQL JDBC 주소만 허용합니다. 실행 인자나 환경변수로 DataSource·Hikari·Flyway 주소를 덮어써도 같은 기준을 검사합니다.
- 공용 DB에 마이그레이션을 적용하는 일은 스키마 담당자만 합니다([학습 가이드 9절](LEARNING_GUIDE.md#9-db-스키마-변경과-flyway)).

## 5. 설정은 어떤 순서로 적용되나요?

| 실행 방법 | 프로필을 안 적었을 때 |
| --- | --- |
| `gradlew bootRun` | `local` |
| IntelliJ 서버 실행 구성 | 구성에 적힌 값 |
| `java -jar`, IntelliJ `main` 옆 ▶ | 지정 없음 (배포용의 엄격한 기본값, 접속 정보 필수) |

같은 값이 여러 곳에 있으면 **실행 인자 → OS 환경변수 → `.env.shared-dev` → `application.yml`** 순으로 앞의 것이 이깁니다. `.env.shared-dev`를 고쳐도 반영되지 않으면 예전에 등록한 환경변수가 있는지 확인합니다(PowerShell: `Get-ChildItem Env:DATABASE*, Env:SPRING*`).

청약홈 수집을 직접 실행할 때만 `DATA_GO_SERVICE_KEY`(공공데이터포털 서비스 키)가 필요하며, 정기 실행은 기본으로 꺼져 있습니다(`--my-cheongyak.cheongyakhome.sync-enabled=true`로 활성화하면 시작 시 최근 60일 수집과 날짜 제한 없는 전체 수집이 함께 실행되어 API 호출량과 시간이 늘 수 있습니다). 비워 두어도 앱과 테스트는 실행됩니다. `local`에서는 OS 환경변수나 개인 실행 구성에 넣고 파일·커밋·로그에 남기지 않습니다.

수집이 끝나면 좌표가 없는 단지의 주소를 카카오 로컬 검색으로 변환합니다(`KAKAO_REST_API_KEY` 필요, 비어 있으면 건너뜁니다). 이미 저장된 공고도 다음 수집 뒤에 채워집니다. 한 번에 조회할 단지 수·시간·연속 실패 상한과 재시도 기간은 `application.yml`의 `my-cheongyak.geocoding`에서 정합니다.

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
| `too many connections for role` (shared-dev) | 내 계정의 동시 접속 5개를 넘음(앱·IDE·DB 도구를 여러 개 실행) | 실행 중인 앱·도구를 정리하고 다시 시도 |
| `permission denied for table` (shared-dev) | `postgres`가 아닌 계정이 만들었거나, 기본 권한을 설정하기 전에 만들어진 테이블이라 권한이 자동 부여되지 않음 | 스키마 담당자에게 알림. 권한을 직접 부여하지 않음 |
| `terminating connection due to idle-in-transaction timeout` (shared-dev) | 트랜잭션을 연 채 60초 넘게 대기 | 트랜잭션을 끝내고(`COMMIT`·`ROLLBACK`) 다시 접속 |
| `Schema validation: missing table` (shared-dev) | 공용 DB에 마이그레이션이 아직 적용되지 않음 | 스키마 담당자에게 알림. 직접 만들지 않음 |
| `checksum mismatch` (local) | 이미 적용한 마이그레이션 파일이 바뀜(브랜치 전환 포함) | 파일을 직접 고쳤다면 되돌림, 아니면 `docker compose down -v` |
| `UnknownHostException: db.…supabase.co` | Direct connection(IPv6) 주소 사용 | Session pooler 주소로 변경 |
| `Tenant or user not found` 류 | pooler 호스트·계정 이름 불일치 | 호스트와 `역할이름.PROJECT-REF` 다시 확인 |
| `Port 8080 was already in use` | 앱이 이미 실행 중 | 기존 실행 종료 |
| `화면 준비 실패` 로그, 또는 `/`에 화면 대신 안내가 나옴 | Node.js·패키지를 내려받지 못했거나(네트워크·프록시) 화면 소스에 오류가 있음 | API 개발은 계속할 수 있음. 로그의 원인을 확인하고 네트워크를 점검한 뒤 다시 `bootRun`. 계속되면 로그를 GitHub Issue에 남김 |
| `languageVersion=21`을 찾을 수 없다는 Gradle 오류 | JDK 21이 없음 | JDK 21 설치, IntelliJ는 Gradle JVM 확인 |
| 안내의 한글이 깨짐 | 터미널 문자 인코딩 | PowerShell에서 `chcp 65001` 실행 후 다시, 또는 IntelliJ에서 실행 |

그래도 안 되면 `Description` 부분(비밀번호 제외)과 실행 방법을 GitHub Issue에 남겨 주세요.

## 개발 중 자주 사용하는 IntelliJ 설정

공유 실행 구성은 `.run/`에 있습니다. IntelliJ 오른쪽 위 실행 구성 목록에서 골라 실행합니다. 보이지 않으면 저장소 루트를 열고 Gradle을 새로고침하세요.

| 그룹 | 실행 구성 | 용도와 준비물 |
| --- | --- | --- |
| 서버 실행 | 서버 실행 - 로컬 개발 환경 | 로컬 Docker DB를 먼저 켭니다. 기본 DB 포트는 15432입니다. |
| 서버 실행 | 서버 실행 - 공용 개발 환경 | 개인 `.env.shared-dev`를 먼저 준비합니다. 공용 DB에 자동으로 Flyway를 적용하지 않습니다. |
| 테스트 | 전체 단위 테스트 | DB 없이 단위 테스트와 아키텍처 규칙을 검사합니다. |
| 테스트 | 전체 통합 테스트 | Docker에서 일회용 테스트 DB를 띄워 통합 테스트를 실행합니다. |
| 테스트 | 공고 상세 통합 테스트 | Docker에서 `FirstIntegrationTest`만 실행합니다. 목록의 지역·정렬·페이징 시나리오는 `AnnouncementListTest`에서 실행합니다. |
| 빌드 및 검증 | 로컬 품질 검사 | `check`: 단위·통합 테스트, Checkstyle, 커버리지 기준 검사. Docker가 필요합니다. |
| 빌드 및 검증 | 테스트 커버리지 보고서 | 단위·통합 테스트를 실행하고 합산 보고서를 생성합니다. Docker가 필요하며 결과는 `build/reports/jacoco/test/html/index.html`입니다. |
| 빌드 및 검증 | PR 전 전체 빌드 및 검사 | `clean check assemble`: 기존 빌드 결과를 지우고 품질 검사와 빌드를 실행합니다. Docker가 필요합니다. |

마지막 구성은 CI의 Gradle 단계와 같은 작업을 실행하지만, CI의 별도 리포트 검증·Sonar 분석 등은 실행하지 않습니다. 테스트 클래스나 메서드 옆의 실행 버튼으로 필요한 테스트만 실행할 수도 있습니다. 서버는 IntelliJ 중지 버튼으로 종료합니다.

개인 설정은 Windows의 `File > Settings`, macOS의 `IntelliJ IDEA > Settings`에서 변경합니다. `Tools > Actions on Save`에서 **Reformat code**와 **Optimize imports**를 켜고 가능한 경우 **Changed lines**를 선택하세요. **Rearrange code**와 **Code cleanup**은 자동 실행하지 않습니다. `.editorconfig`는 UTF-8, 파일 끝 줄바꿈, Java 공백 들여쓰기를 공유하며 Checkstyle 검사는 별도로 실행합니다.

DevTools는 개발 실행에만 포함되고 배포 JAR에서는 제외됩니다. 클래스 경로의 컴파일 결과가 바뀌면 서버가 재시작됩니다. IntelliJ의 `Build project automatically`와 `Advanced Settings > Allow auto-make to start even if developed application is currently running`은 개인 선택으로 켤 수 있습니다. Gradle 실행과 IntelliJ 빌드의 출력 경로가 다를 수 있습니다. 자동 재시작이 안 되면 별도 터미널에서 `./gradlew classes` (Windows: `.\gradlew.bat classes`)를 실행하세요. 그래도 안 되면 서버를 수동으로 다시 실행하세요.

`local`에서는 Hibernate SQL을 읽기 좋게 출력하고 JDBC 바인딩과 결과 추출 로그는 끕니다. SQL에 직접 적힌 값은 문장 자체에 나타날 수 있으므로 로그 공유 전에 확인하세요. `shared-dev`와 운영에는 이 로컬 로그 설정을 적용하지 않습니다. 줄 번호 왼쪽을 눌러 중단점을 만들고 실행 구성의 디버그 버튼을 누르면 변수와 호출 흐름을 확인할 수 있습니다.

| 작업 | Windows/Linux | macOS |
| --- | --- | --- |
| 설정 열기 | Ctrl+Alt+S | Cmd+, |
| 전체 검색 | Shift 두 번 | Shift 두 번 |
| 코드 포맷 | Ctrl+Alt+L | Cmd+Option+L |
| 실행 | Shift+F10 | Control+R |
| 디버그 | Shift+F9 | Control+D |

단축키는 IntelliJ 기본 키맵 기준입니다. 다른 키맵에서는 `Keymap` 설정에서 확인하세요. 포트가 충돌하면 기존 서버를 종료하고, Docker 오류가 나면 Docker Desktop과 Linux 컨테이너 상태를 확인합니다. 실행 구성이 보이지 않으면 저장소 루트를 다시 열고 Gradle을 새로고침하세요.

## 7. 자격 분석 화면 시연

답변 저장 → 공급 유형·주택형 선택 → 조건별 결과 → 답변 수정 → 재분석을 화면에서 보여주는 순서입니다. `local` 프로필만 사용하며 계정이나 키는 필요 없습니다.

### 준비

```sh
docker compose up -d --wait db
./gradlew bootRun            # Windows: .\gradlew.bat bootRun
```

- 시연 공고는 표본 `1024`(해링턴 플레이스 문래, 공급 `2050` 일반공급, 주택형 `3101`)입니다. `local`로 켜면 자동으로 들어가므로 따로 넣을 데이터가 없습니다([표본 데이터](#표본-데이터)). 판정 규칙이 검증된 공고는 이것뿐입니다.
- 브라우저 주소는 `http://localhost:8080`을 씁니다. `http://127.0.0.1:8080`으로 열면 저장 요청이 출처 검사에서 403이 되고, 카카오 JS 지도 SDK도 웹 플랫폼 도메인 화이트리스트에 의해 차단됩니다.
- **역할별 도메인·출처 설정 기준**: 아래 4개 값은 불필요하게 하나로 통일하지 않고 각 역할에 맞게 설정합니다([07 §5](../산출물/02_설계문서/07_MVP_구현명세_및_인수기준.md#5-외부-api-실호출-결과-기반-정규화오류-처리인수-기준)).
  1. **Spring `SERVICE_ORIGIN`**: 브라우저 웹 앱의 출처(로컬 `http://localhost:8080` 또는 Vite `http://localhost:5173`, 운영 프론트 출처).
  2. **카카오 웹 플랫폼 도메인**: JS 지도 SDK를 로드하는 브라우저 출처 화이트리스트(로컬 `http://localhost:8080`, Vite 병행 시 `http://localhost:5173` 추가, 운영 프론트 출처).
  3. **카카오 로그인 Redirect URI**: 인가 코드를 받는 백엔드 콜백 URL(로컬 `http://localhost:8080/api/v1/auth/kakao/callback`, 운영 API 도메인 기준).
  4. **Resend 발신 도메인**: 이메일 `From` 주소의 SPF/DKIM 인증 도메인(웹·API와 별도 서브도메인/메일 도메인 가능).
- 이전 연습에서 저장한 답변이 남아 있으면 시크릿(비공개) 창을 새로 열어 시작합니다.
- 입력값은 가상 테스트 값입니다. 실제 개인정보를 넣지 않습니다.

### 순서

1. <http://localhost:8080/notice/1024>에서 **내 자격 분석하기**를 누릅니다.
2. 일반공급, `084.9409A`가 선택된 상태에서 **자격 분석하기**를 누르면 "저장한 답변이 없거나 만료됐습니다"가 나옵니다.
3. **청약 정보 입력하기**를 눌러 아래 값을 입력하고 마지막에 **임시 저장**을 누릅니다. 마지막 질문의 **통장·거주 답변을 오늘 기준으로 확인했어요 (선택)** 칸은 선택하지 않고 저장합니다.

   | 질문 | 값 |
   | --- | --- |
   | 생년월일 | 1990-01-01 |
   | 현재 거주 지역 | 서울특별시 |
   | 계속 거주 시작일 | 2024-11-13 |
   | 해외 장기체류 | 아니요, 해당 사항이 없어요. |
   | 청약통장 종류 | 주택청약종합저축 |
   | 청약통장 가입일 (가입기간 산정 시작일) | 2020-01-01 |
   | 예치금 (만원) | 300 |

4. 저장하면 보던 자격 분석 화면으로 돌아와 다시 분석합니다. 성년, 신청 대상 지역, 청약통장 종류·가입기간, 해당지역 우선이 **충족**이고 **청약통장 예치금**은 확인일이 없어 **답변 없음**입니다. 지역 우선 그룹은 **해당지역**, 종합은 답하지 않은 조건이 있어 **추가 확인 필요**입니다.
5. **청약통장 예치금 확인일 남기기**를 누릅니다. 시·군·구(영등포구), 통장 가입일(2020-01-01), 인정 납입 회차(24), 인정 납입 금액(300만원)을 더 입력하고 **위 내용을 오늘 기준으로 모두 확인했어요**를 선택해 저장하면 예치금이 **충족**으로 바뀝니다. 확인만 하려면 **기본 질문에서 확인하기**를 눌러 마지막 질문의 **통장·거주 답변을 오늘 기준으로 확인했어요 (선택)** 칸을 선택해 저장해도 **충족**으로 바뀝니다. 이 방법을 쓰면 6번의 확인 전에 위 시·군·구 등 항목을 채워야 합니다.
6. <http://localhost:8080/profile/edit/basic>에서 예치금을 `299`(만원)로 바꾸고, 확인 항목을 다시 선택해 저장합니다. <http://localhost:8080/analysis/1024/2050/3101>에서 **자격 분석하기**를 누르면 **청약통장 예치금**이 **미충족**으로 바뀝니다.

같은 화면에서 서울 거주 시작일을 `2024-11-14`로 바꾸고 확인해 저장하면 해당지역 우선이 **미충족**이 되고 그룹이 **수도권 기타지역**으로 바뀝니다. 주택형을 "선택 안 함"으로 분석하면 청약통장 조건이 **답변 없음**입니다.

결과에 **성년** 조건 하나만 나오면 로컬 DB의 `1024`가 표본이 아닌 것(직접 수집·수정한 데이터)일 수 있습니다. [초기화 전 확인](#로컬-db-초기화-전-확인)을 따라 다시 만듭니다.

## 8. 첨부문서 저장소 환경변수 및 Docker 볼륨 명세 (후순위 #203)

모집공고 첨부문서 자동 분석(`#203`)은 MVP 후순위 기능입니다. 핵심 MVP 개발 시 아래 설정이나 R2 계정은 **필요하지 않습니다.** `#203` 착수 시 기존 `compose.yaml`에 `local-attachments` Named Volume만 추가해 로컬 개발을 R2 인증키 없이 수행할 수 있도록 설계했습니다(MinIO 등 별도 저장소 서버 미도입).

### 환경별 저장소 매핑

| 프로필 | `ATTACHMENT_STORAGE_MODE` | 저장 위치 | 비고 |
| --- | --- | --- | --- |
| `local` | `local` (기본) | Docker Named Volume `local-attachments` (호스트·컨테이너 마운트 경로) | R2 계정·키 불필요 |
| `test` | `temp` | JUnit `@TempDir` 격리 임시 디렉터리 | 테스트 종료 시 자동 삭제 |
| `prod` | `r2` | Cloudflare R2 Standard Private Bucket (AWS SDK for Java v2) | 기존 Secret 관리 체계로 키 주입 |

### 환경변수 명세 (`#203` 착수 시 적용)

| 환경변수 | 기본값(`local`) | 설명 |
| --- | --- | --- |
| `ATTACHMENT_STORAGE_MODE` | `local` | `local` / `r2` / `temp` 중 구현체 선택 |
| `ATTACHMENT_LOCAL_PATH` | `/var/lib/mycheongyak/attachments` | 로컬 Docker Named Volume 마운트 경로(로컬 `bootRun` 시 `./.local/attachments`) |
| `ATTACHMENT_TEMP_PATH` | `${java.io.tmpdir}/mycheongyak-parse` | 파싱 중 임시 작업 파일 경로(`finally`에서 즉시 삭제) |
| `ATTACHMENT_QUOTA_WARNING_BYTES` | `8589934592` (8 GiB) | 관리자 경고 임계값(설정 가능) |
| `ATTACHMENT_QUOTA_HARD_LIMIT_BYTES` | `10200547328` (9.5 GiB) | 신규 원본 저장 제한 임계값(설정 가능, 무료 10GB 보호) |
| `R2_ACCOUNT_ID` | *(prod 전용)* | Cloudflare Account ID (`https://<ACCOUNT_ID>.r2.cloudflarestorage.com`) |
| `R2_BUCKET` | *(prod 전용)* | Private Bucket 이름(공개 모집공고 전용, 개인정보 저장 금지) |
| `R2_ACCESS_KEY_ID` | *(prod 전용)* | 버킷 단위 최소 권한 R2 API 토큰 Access Key (Secret 관리) |
| `R2_SECRET_ACCESS_KEY` | *(prod 전용)* | 버킷 단위 최소 권한 R2 API 토큰 Secret Key (Secret 관리) |
