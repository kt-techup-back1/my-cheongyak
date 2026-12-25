# 맥미니 배포와 롤백

`develop`에 병합되면 전체 검사를 거쳐 이미지를 만들고, 맥미니(ARM64)가 그 이미지를 스스로 찾아 배포합니다. 실패하면 이전 이미지로 되돌립니다(#374). 실제 등록과 외부 공개, 재부팅 뒤 자동 실행 확인은 #213에서 합니다.

```mermaid
flowchart LR
    A[develop 병합] --> B[전체 검사] --> C[ARM64 이미지 게시와 출처 증명]
    C -. 맥미니가 5분마다 확인 .-> V{출처 검증}
    V -- 실패 --> X[배포 안 함]
    V -- 통과 --> D[digest로 받기]
    D --> E[DB 백업] --> F[Flyway] --> G[앱 권한 적용] --> H[앱 교체] --> I{상태 확인}
    I -- 정상 --> J[완료]
    I -- 실패 --> K[이전 이미지로 복귀]
```

- **맥미니를 self-hosted runner로 등록하지 않습니다.** 공개 저장소라 외부 PR의 코드가 맥미니에서 실행될 수 있습니다. 외부에서 맥미니로 들어오는 배포 신호(웹훅·SSH)도 없습니다. 맥미니가 GitHub에 물어보기만 합니다.
- 이미지 하나에 앱, 마이그레이션(`/app/db/migration`), 권한 SQL(`/app/db/01-grants.sql`)이 함께 들어 있습니다. 그래서 셋이 항상 같은 커밋입니다.
- **출처를 확인한 이미지만 배포합니다.** 받기 전에 `gh attestation verify`로 이 저장소의 `develop`에서 `repository-checks.yml`이 GitHub 러너로 만든 이미지인지 확인합니다. 자동·수동 배포가 모두 같습니다.
- 태그는 digest를 찾는 데만 쓰고 실행은 digest로 합니다. 나중에 태그의 내용이 바뀌어도 실행 중인 이미지는 그대로입니다.

## 구성

| 항목 | 값 |
| --- | --- |
| Compose 프로젝트 | `mc-deploy` ([deploy/compose.yaml](../deploy/compose.yaml)). 개발용 `my-cheongyak`과 컨테이너·네트워크·볼륨이 다릅니다 |
| 앱 주소 | `http://127.0.0.1:24180` (맥미니 안에서만 접속) |
| DB | 포트를 열지 않습니다. 외부로 나가는 길이 없는 `data` 네트워크에만 있습니다 |
| DB 계정 | `postgres`(관리, 컨테이너 안에서만) · `my_cheongyak_owner`(마이그레이션) · `my_cheongyak_app`(앱) |
| 메모리 상한 | 앱 1GB, DB 512MB |
| 로그 | 컨테이너마다 10MB × 3개 |
| 재시작 | 멈추면 자동 재시작(`unless-stopped`). 실행 중이지만 상태 확인만 실패하면 Docker가 재시작하지 않으므로 직접 확인합니다 |
| 터널 | 선택 프로필(`tunnel`). 토큰 파일이 있고 직접 켤 때만 실행합니다 |
| 설정·기록·백업 | `~/.config/mc-deploy/` (저장소 밖) |
| 앱 기본값 | [deploy/app-defaults.env](../deploy/app-defaults.env): demo 프로필, 가입·로그인 끔, 도보 경로 DB 캐시 끔, 가족 정보 수집 켬, 만료 데이터 파기 켬, 문래 표본 공고 1건, 전용 터널의 방문자 IP 사용. `app.env`에 같은 이름을 적으면 그 값이 이깁니다. 태아 수 수집은 `app.env`에서 켭니다 |

## 처음 준비

1. **GHCR 이미지를 받을 수 있게 합니다.** 첫 게시 직후 패키지는 비공개입니다. 둘 중 하나를 고릅니다.
   - 공개로 바꾸기(권장): 조직의 Packages → `my-cheongyak` → Package settings → Change visibility. 맥미니에 토큰을 둘 필요가 없습니다. 공개한 패키지는 다시 비공개로 바꿀 수 없습니다.
   - 비공개로 두기: `read:packages` 권한만 있는 classic 토큰을 만들어 맥미니에서 `docker login ghcr.io --username <계정> --password-stdin`으로 로그인합니다.
2. **환경 파일을 만듭니다.**

   ```bash
   mkdir -m 700 -p ~/.config/mc-deploy
   install -m 600 deploy/deploy.env.example ~/.config/mc-deploy/deploy.env
   install -m 600 deploy/app.env.example ~/.config/mc-deploy/app.env
   ```

   편집기로 열어 값을 채웁니다. 권한이 600이 아니거나 값이 빠지면 스크립트가 시작하지 않습니다. DB 비밀번호 셋은 각각 `openssl rand -hex 24`로 만듭니다.

   첫 배포 전에 정할 값:
   - **태아 수 수집**: 배포할 커밋에 #383이 들어 있으면 `app.env`에서 `true`로 바꾸고 시작합니다(아래 "태아 수(민감정보) 수집").
   - **문래 표본 공고**: `app-defaults.env`가 `DEMO_SAMPLE_DATA_ENABLED=true`를 넣으므로 따로 할 일이 없습니다. 새 DB에 공고 1건이 들어갑니다.
3. **GitHub CLI 로그인을 확인합니다.** 출처 검증에 `gh`가 필요합니다. `gh auth status`가 정상이면 됩니다.
4. **배포 파일을 설치합니다.** 최신 `develop`에서 실행합니다.

   ```bash
   deploy/install.sh
   alias mc-deploy=~/.config/mc-deploy/bin/deploy.sh   # 아래 예시에서 쓰는 이름
   ```

   저장소의 스크립트를 바로 쓰지 않고 `~/.config/mc-deploy/bin/`에 복사합니다. 맥미니는 개발용이기도 해서, 브랜치를 바꿀 때 배포 스크립트까지 바뀌면 안 되기 때문입니다.

## 자동 배포 켜기

처음 설치하면 꺼져 있습니다. launchd에 등록하지 않고, 등록하더라도 배포하지 않도록 멈춤 상태로 둡니다. 아래 "수동 배포"로 첫 배포를 하고 `mc-deploy status`와 화면을 확인한 뒤 직접 켭니다.

```bash
cp ~/.config/mc-deploy/kr.co.mycheongyak.deploy.plist ~/Library/LaunchAgents/
launchctl bootstrap gui/$(id -u) ~/Library/LaunchAgents/kr.co.mycheongyak.deploy.plist
launchctl print gui/$(id -u)/kr.co.mycheongyak.deploy | grep -E 'state|last exit'      # 확인
mc-deploy resume                                          # 멈춤을 풀어 자동 배포 시작
```

해제:

```bash
launchctl bootout gui/$(id -u)/kr.co.mycheongyak.deploy
rm ~/Library/LaunchAgents/kr.co.mycheongyak.deploy.plist
```

등록하면 바로 한 번, 그 뒤 5분마다(멈춤을 푼 뒤에는 다음 주기부터) `deploy.sh auto`를 실행합니다. 로그인한 사용자의 작업이라 재부팅 뒤 로그인하기 전에는 실행되지 않습니다(Colima도 같음). 이미 켜진 앱에는 영향이 없습니다.

| 상황 | 동작 |
| --- | --- |
| 새 이미지가 있음 | `develop` 커밋 중 이미지가 있는 가장 최신 커밋을 배포합니다. 문서만 바뀐 커밋은 이미지가 없어 지나칩니다 |
| 이미 배포한 이미지 | 아무것도 하지 않습니다 |
| 배포했지만 실패 | 이전 이미지로 되돌리고, 그 이미지는 자동으로 다시 시도하지 않습니다 |
| 출처 확인·내려받기 실패, 도중 종료 | 배포하지 않고 다음 주기에 다시 시도합니다. 같은 이미지는 3번까지만 합니다 |
| 수동으로 롤백한 이미지 | 다시 올리지 않습니다. 더 새로운 커밋은 배포합니다 |
| 다른 배포가 진행 중 | 조용히 끝냅니다 |
| compose·스크립트·기본값이 바뀐 커밋 | 배포하지 않고 설치를 기다립니다(아래) |

### 시연본 고정

```bash
mc-deploy pause 최종 발표     # 자동 배포를 멈춤. 지금 앱은 계속 실행
mc-deploy status              # 멈춤 여부, 현재 커밋, 최근 기록
mc-deploy resume
```

멈춘 동안에도 수동 배포와 롤백은 할 수 있습니다. 오래된 커밋을 골라 배포할 때도 먼저 멈춥니다. 멈추지 않으면 다음 주기에 최신 커밋으로 바뀝니다.

### 배포 파일이 바뀐 커밋

`compose.yaml`, `deploy.sh`, `app-defaults.env`는 컨테이너가 아니라 **맥미니에서 직접 쓰는 파일**이라 자동으로 바꾸지 않습니다. 이미지에 든 사본과 설치된 파일이 다르면 자동 배포는 `waiting-for-install`을 기록하고 기다립니다. 그 뒤에 병합된 커밋도 같은 이유로 기다립니다.

변경 내용을 확인한 뒤 최신 `develop`에서 `deploy/install.sh`를 실행하면 다음 주기에 이어서 배포합니다. launchd 설정까지 바뀌었다면 해제한 뒤 다시 등록합니다.

## 수동 배포

`develop`에 병합된 뒤 Actions의 `Publish ARM64 image` 작업이 끝나면 실행 요약에 커밋과 digest가 나옵니다.

```bash
mc-deploy deploy <40자리 커밋 SHA>          # 또는 sha256:<digest>
mc-deploy status
```

| 실패한 단계 | 결과 |
| --- | --- |
| 출처 확인·이미지 받기·백업·마이그레이션·권한 | 앱을 바꾸지 않고 멈춥니다. 기존 앱은 계속 실행됩니다 |
| 앱 상태 확인(기본 180초) | 이전 이미지로 되돌립니다. DB는 되돌리지 않습니다 |
| 첫 배포라 이전 이미지가 없음 | 앱을 멈춥니다. DB는 남습니다 |

종료 코드는 `0` 성공, `1` 실패(기존 또는 이전 앱 유지), `2` 실패했고 앱도 정상이 아님, `3` 이미지를 확인하거나 받지 못해 아무것도 하지 않음입니다. 실패한 앱의 로그는 `~/.config/mc-deploy/state/failed-*.log`에 남습니다. 배포 결과는 `state/history.log`에 시각·결과·커밋·digest로 쌓입니다. 결과는 `deployed`(성공), `failed`(상태 확인 실패), `rolled-back`(이전 이미지로 복귀), `aborted`(앱을 바꾸기 전 실패나 도중 중단) 등입니다.

상태 확인은 `GET /actuator/health`의 응답이 `"status":"UP"`인지 봅니다. 정상 응답은 바로 오므로 3초만 기다립니다. DB가 멈추면 5초쯤 뒤 503이 오거나 응답이 없는데, 더 기다려도 결과는 실패로 같습니다. 이 주소가 없는 #373 이전 커밋은 배포할 수 없습니다.

## 가입·로그인 켜기

공개 배포는 회원 탈퇴를 열 때까지 가입·로그인을 끕니다(2026-12-25 결정). 가입한 사람이 탈퇴할 수 없는 상태를 만들지 않기 위해서입니다. demo 프로필의 기본값은 켜짐이라 `app-defaults.env`에 `SIGN_IN_ENABLED=false`를 적었습니다.

꺼져 있는 동안 가입·로그인·재발급·로그아웃 API는 403입니다. 화면은 로그인·회원가입 링크와 회원 기능 안내를 숨기고, 그 주소로 직접 들어오면 아직 열지 않은 기능이라고 안내합니다. 비회원 기능은 그대로 쓸 수 있습니다.

켜는 순서:

1. #352의 결론을 확인합니다. 접속 기록을 보존해야 한다면 분리 보관이 먼저 구현돼야 합니다.
2. 회원 탈퇴 API(`DELETE /api/v1/members/me`)를 demo에서 엽니다. **지금은 개발 프로필에서만 열리고 여는 환경 변수가 없으므로 코드 변경이 필요합니다**(`ApiSecurity`).
3. 그 변경이 든 이미지를 배포하고, `mc-deploy status`로 실행 중인 커밋을 확인합니다.
4. `~/.config/mc-deploy/app.env`에 아래 줄을 넣습니다. `ACCESS_JWT_*` 셋도 채워져 있어야 재시작 뒤 로그인이 유지됩니다.

   ```properties
   SIGN_IN_ENABLED=true
   ```

5. `mc-deploy deploy <현재 40자리 커밋 SHA>`로 같은 커밋을 다시 배포하고, 시험 계정으로 가입부터 탈퇴까지 확인합니다.

`app.env`는 이미지를 되돌려도 그대로입니다. 탈퇴를 열기 전 커밋으로 롤백하거나 복원할 때는 먼저 이 줄을 지웁니다. 자동 롤백으로 그런 이미지가 실행됐다면 바로 지우고 그 커밋을 다시 배포합니다.

## 가족 정보 수집 끄기

공개 배포는 가족 정보 수집을 켭니다(2026-12-25 결정). 문제가 생기면 `~/.config/mc-deploy/app.env`에 아래 줄을 넣고, 지금 커밋을 다시 배포합니다.

```properties
MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED=false
```

```bash
mc-deploy status                          # 현재 커밋 확인
mc-deploy deploy <현재 40자리 커밋 SHA>   # 새 값으로 앱을 다시 켬
```

새로 받는 것만 막습니다. 이미 저장된 가족 정보는 지우지 않습니다. 다시 켤 때는 그 줄을 지우고 같은 방법으로 배포합니다. 태아 수는 아래의 별도 설정으로 켜고 끕니다.

## 태아 수(민감정보) 수집

첫 공개 배포부터 태아 수도 받습니다(2026-12-25 결정). 첫 배포할 커밋에 #383이 들어 있는지 확인하고, 들어 있으면 `app.env`의 값을 `true`로 바꾼 뒤 배포합니다.

```bash
git fetch origin
git log --oneline <배포할 커밋 SHA> -- frontend/src/shared/ui/UnbornChildField.tsx   # 결과가 있으면 동의 화면이 들어 있음
```

```properties
MYCHEONGYAK_PRIVACY_SENSITIVEPROFILECOLLECTIONENABLED=true
```

**별도 동의 화면(#376, PR #383)과 처리방침 문구가 모두 든 이미지여야 합니다.** 스크립트는 이 조건을 검사하지 않으므로, 외부에 공개하기 전에 직접 확인합니다. 없는 이미지에서 켜지 않도록 앱 기본값과 `app.env.example`의 값은 `false`입니다.

```bash
curl -s http://127.0.0.1:24180/ | grep -o 'data-unborn="[a-z]*"'   # data-unborn="on"이어야 함
```

- 아무것도 나오지 않으면 동의 화면이 없는 이미지입니다. 공개하지 말고 `false`로 바꿔 다시 배포합니다. `off`이면 `app.env`에서 켜지 않은 것입니다.
- `/privacy`의 민감정보 항목이 태아 수를 실제로 묻는 대상(회원·비회원)과 쓰는 목적에 맞는지 읽어 봅니다.

`app.env`는 이미지를 되돌려도 그대로입니다. 동의 화면이 없는 커밋으로 롤백하거나 복원할 때는 먼저 `false`로 바꿉니다. 자동 롤백으로 그런 이미지가 실행됐다면 바로 `false`로 바꾸고 그 커밋을 다시 배포합니다. 끄면 새로 받는 것만 막고 이미 저장된 태아 수는 지우지 않습니다.

## 롤백

```bash
mc-deploy rollback
```

직전에 정상이던 이미지로 바꿉니다. 그때와 지금의 DB 버전이 다르면 멈추고 알려 줍니다.

### DB가 바뀐 뒤의 롤백

이미지를 되돌려도 마이그레이션은 되돌아가지 않습니다. 이전 앱이 새 DB에서 동작하는지는 마이그레이션마다 다릅니다.

| 새 마이그레이션이 한 일 | 이미지만 되돌리면 |
| --- | --- |
| 테이블·NULL 허용 열 추가 | 대체로 안전합니다 |
| 열·테이블 삭제나 이름 변경 | 위험합니다. 이전 앱이 시작하지 못하거나(`ddl-auto: validate`) 조회가 실패합니다 |
| 제약·유니크 인덱스 변경, 필수 열 추가 | 위험할 수 있습니다. 앱은 켜져도 특정 저장이 실패합니다 |
| `01-grants.sql`에서 권한 축소 | 위험할 수 있습니다. 이전 앱이 쓰던 권한이 없습니다 |

**상태 확인만으로는 알 수 없는 경우가 있습니다.** 예를 들어 #371의 V8은 수동 수집의 유니크 인덱스를 바꿉니다. 이전 앱의 `ON CONFLICT (source)`가 이 인덱스와 맞지 않아, 앱은 정상으로 켜지지만 관리자의 수동 수집 접수가 실패합니다.

자동 복귀는 이런 경우에도 먼저 이전 이미지를 켜고 경고를 남깁니다. 경고가 나오면 셋 중 하나를 고릅니다.

1. 바뀐 부분이 이전 앱에 영향이 없으면 그대로 씁니다. 수동 롤백은 `rollback --schema-confirmed`로 진행합니다.
2. 문제를 고친 새 커밋을 배포합니다. 데이터를 잃지 않으므로 보통 가장 안전합니다.
3. 배포 직전 백업을 복원합니다. **백업 뒤에 저장된 데이터는 서비스에서 빠집니다.**

## 백업과 복원

배포할 때마다 마이그레이션 직전에 자동으로 백업합니다. 파일 이름은 `날짜-시각-v<DB 버전>.dump`이고 권한은 600입니다. 최신 10개만 남기고 오래된 것부터 지웁니다(`BACKUP_KEEP`). 자동 배포가 잦으면 10개가 며칠 분량이 안 될 수 있습니다.

**30일이 지난 백업도 지웁니다**(`BACKUP_MAX_DAYS`). 이용자가 지운 정보나 기한이 지난 비회원 답변이 백업에 계속 남지 않게 하기 위해서입니다. 처리방침에 적은 기간보다 길게 바꾸지 않습니다.

- 새로 백업할 때와 5분마다의 `auto` 실행 때 지웁니다. `pause`로 멈춰도 지웁니다. **launchd를 해제하면 기한이 지나도 자동으로 지워지지 않습니다.**
- 30일 넘게 배포하지 않으면 남은 백업이 없을 수 있습니다. 그동안에는 `mc-deploy backup`을 가끔 실행합니다.
- 이름을 바꾸거나 다른 폴더로 옮긴 백업은 지우지 않습니다. 회원 정보가 들어 있으므로 30일 안에 직접 지웁니다.

```bash
mc-deploy backup
mc-deploy restore ~/.config/mc-deploy/backups/<파일> --confirm                    # 지금 이미지로 다시 켬
mc-deploy restore ~/.config/mc-deploy/backups/<파일> --confirm --previous-image   # 이전 이미지로 켬
```

- 새 DB에 먼저 복원하고, 성공했을 때만 앱을 멈춘 뒤 이름을 맞바꿉니다. 복원에 실패하면 지금 서비스는 그대로입니다.
- 원래 DB는 지우지 않고 `mycheongyak_before_<시각>`으로 남깁니다. **자동으로 지우지 않으므로 30일 안에 직접 정리합니다.** `mc-deploy status`가 남은 DB를 보여 줍니다. 복원하다 실패한 `mycheongyak_restore_<시각>`도 같습니다.
- 백업한 뒤 이용자가 지운 정보와 탈퇴한 회원이 되살아납니다. 필요하면 복원 뒤 다시 지웁니다.
- 자동 복귀로 이미 이전 이미지가 켜져 있다면 `--previous-image`를 붙이지 않습니다.
- 백업은 맥미니 안에만 있습니다. 디스크 고장에 대비한 외부 보관은 아직 없습니다.

남은 DB를 정리할 때는 이름을 확인하고 하나씩 지웁니다. 되돌릴 수 없습니다.

```bash
docker exec mc-deploy-db-1 psql -U postgres -c 'DROP DATABASE "mycheongyak_before_<시각>"'
```

스크립트에는 볼륨이나 DB를 지우는 명령이 없습니다. `docker compose down -v`나 `docker volume prune`은 실행하지 않습니다.

## 외부 공개 (#213)

**전체 공개합니다(2026-12-25 결정).** Cloudflare 로그인으로 막지 않습니다. 켜는 순간 누구나 접속하므로 토큰 파일을 만들고 직접 켤 때만 실행됩니다.

1. Cloudflare에서 **이 서비스 전용 터널**을 만들고 하위 도메인 `mycheongyak`의 대상을 `http://app:8080`으로 정합니다. 이미 실행 중인 `cloudflared`와 그 설정은 건드리지 않습니다.
2. 같은 화면에서 `/actuator` 경로를 404로 막습니다. 상태 확인은 맥미니 안에서만 씁니다.
3. `app.env`의 `SERVICE_ORIGIN`을 실제 주소(`https://mycheongyak.example.com` 형태)로 바꾸고 다시 배포합니다. 실제 도메인 이름은 저장소·이슈·PR에 적지 않습니다.
4. 토큰을 `~/.config/mc-deploy/tunnel.token`에 저장하고 `chmod 600` 합니다.
5. 태아 수의 동의 화면과 처리방침을 확인합니다(위 "태아 수(민감정보) 수집").
6. `mc-deploy tunnel up`으로 켜고 `mc-deploy tunnel down`으로 끕니다. 연결되지 않으면 스스로 멈춥니다.

터널 컨테이너는 앱만 있는 `edge` 네트워크에 연결되고 DB가 있는 `data` 네트워크에는 연결되지 않습니다. 앱을 새로 배포해도 터널은 그대로 실행됩니다. compose의 터널 설정을 바꿨다면 `tunnel up`을 다시 실행합니다.

방문자 IP는 `FORWARD_HEADERS_STRATEGY=native`(#373)로 구분합니다. 이 터널 말고 다른 프록시를 앞에 두면 다시 확인합니다.

## 절차 시험

배포 스크립트나 compose를 바꾸면 실행합니다. 1~2분 걸리고, 자기가 만든 이름(`mc-deploy-test-<PID>`)만 쓰고 지웁니다. CI에서는 실행하지 않습니다.

```bash
docker build -t mc-deploy-test:app .
deploy/verify-image.sh mc-deploy-test:app
deploy/test-deploy.sh mc-deploy-test:app
deploy/test-deploy.sh mc-deploy-test:app --real-app   # 실제 앱의 상태 확인까지
```

기본 시험의 앱은 DB를 조회해 상태를 답하는 대역입니다. DB·Flyway·권한·백업·cloudflared는 실제 것을 씁니다. `gh`도 대역이라 GitHub의 실제 출처 증명은 확인하지 않습니다. launchd 등록도 시험하지 않습니다.
