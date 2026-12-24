# 맥미니 배포와 롤백

테스트를 통과한 커밋의 이미지를 맥미니(ARM64)에서 내려받아 실행하고, 실패하면 되돌리는 절차입니다(#374). 외부 공개와 재부팅 뒤 자동 실행 확인은 #213에서 합니다.

```mermaid
flowchart LR
    A[develop push] --> B[전체 검사] --> C[ARM64 이미지를 GHCR에 게시]
    C -. 맥미니에서 직접 실행 .-> D[이미지 받기]
    D --> E[DB 백업] --> F[Flyway] --> G[앱 권한 적용] --> H[앱 교체] --> I{상태 확인}
    I -- 정상 --> J[완료]
    I -- 실패 --> K[이전 이미지로 복귀]
```

- **맥미니를 self-hosted runner로 등록하지 않습니다.** 공개 저장소라 외부 PR의 코드가 맥미니에서 실행될 수 있습니다. GitHub은 이미지만 올리고, 맥미니에서 사람이 배포할 커밋을 골라 내려받습니다.
- 이미지 하나에 앱, 마이그레이션(`/app/db/migration`), 권한 SQL(`/app/db/01-grants.sql`)이 함께 들어 있습니다. 그래서 셋이 항상 같은 커밋입니다.
- 받은 뒤에는 태그가 아니라 digest로 실행합니다. 나중에 태그의 내용이 바뀌어도 실행 중인 이미지는 그대로입니다.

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
| 설정·기록·백업 | `~/.config/mc-deploy/` (저장소 밖) |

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

## 배포

`develop`에 병합된 뒤 Actions의 `Publish ARM64 image` 작업이 끝나면 실행 요약에 커밋과 digest가 나옵니다. 문서만 바뀐 병합은 새 이미지를 만들지 않습니다.

```bash
deploy/deploy.sh deploy <40자리 커밋 SHA>          # 또는 sha256:<digest>
deploy/deploy.sh status
```

`deploy/`의 스크립트와 compose는 이미지에 들어 있지 않습니다. 배포할 커밋과 같은 버전의 저장소에서 실행합니다.

| 실패한 단계 | 결과 |
| --- | --- |
| 이미지 받기·백업·마이그레이션·권한 | 앱을 바꾸지 않고 멈춥니다. 기존 앱은 계속 실행됩니다 |
| 앱 상태 확인(기본 180초) | 이전 이미지로 되돌립니다. DB는 되돌리지 않습니다 |
| 첫 배포라 이전 이미지가 없음 | 앱을 멈춥니다. DB는 남습니다 |

종료 코드는 `0` 성공, `1` 실패(기존 또는 이전 앱 유지), `2` 실패했고 앱도 정상이 아님입니다. 실패한 앱의 로그는 `~/.config/mc-deploy/state/failed-*.log`에 남습니다.

상태 확인은 `GET /actuator/health`의 응답이 `"status":"UP"`인지 봅니다. **이 주소는 #373에서 엽니다. 병합 전 커밋은 앱이 정상으로 켜져도 배포가 실패로 끝납니다.**

## 롤백

```bash
deploy/deploy.sh rollback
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

배포할 때마다 마이그레이션 직전에 자동으로 백업합니다. 파일 이름은 `날짜-시각-v<DB 버전>.dump`입니다.

```bash
deploy/deploy.sh backup
deploy/deploy.sh restore ~/.config/mc-deploy/backups/<파일> --confirm                    # 지금 이미지로 다시 켬
deploy/deploy.sh restore ~/.config/mc-deploy/backups/<파일> --confirm --previous-image   # 이전 이미지로 켬
```

- 새 DB에 먼저 복원하고, 성공했을 때만 앱을 멈춘 뒤 이름을 맞바꿉니다. 복원에 실패하면 지금 서비스는 그대로입니다.
- 원래 DB는 지우지 않고 `mycheongyak_before_<시각>`으로 남깁니다.
- 자동 복귀로 이미 이전 이미지가 켜져 있다면 `--previous-image`를 붙이지 않습니다.
- 백업과 남은 DB에는 회원 정보가 들어 있습니다. 자동으로 지우지 않으므로 필요 없어지면 직접 정리합니다.
- 백업은 맥미니 안에만 있습니다. 디스크 고장에 대비한 외부 보관은 아직 없습니다.

스크립트에는 볼륨을 지우는 명령이 없습니다. `docker compose down -v`나 `docker volume prune`은 실행하지 않습니다.

## 터널을 붙일 자리 (#213)

이 구성에는 Cloudflare Tunnel이 없습니다. 나중에 붙일 때는 다음을 지킵니다.

- 이미 실행 중인 `cloudflared`를 재사용하지 않고 **이 서비스 전용 터널**을 만듭니다.
- 터널 컨테이너는 `mc-deploy_edge` 네트워크에만 연결하고 대상은 `http://app:8080`으로 둡니다. `data` 네트워크에는 연결하지 않아 DB에 닿지 못하게 합니다.
- 터널 토큰도 저장소 밖 파일(600)로 전달합니다.
- 앱이 믿을 프록시 주소를 터널 컨테이너로 한정합니다(#373의 설정). 필요하면 `edge` 네트워크의 주소 범위를 고정합니다.
- `/actuator/**`는 터널에서 막습니다. 상태 확인은 맥미니 안에서만 씁니다.

## 절차 시험

배포 스크립트나 compose를 바꾸면 실행합니다. 약 1분 걸리고, 자기가 만든 이름(`mc-deploy-test-<PID>`)만 쓰고 지웁니다. CI에서는 실행하지 않습니다.

```bash
docker build -t mc-deploy-test:app .
deploy/verify-image.sh mc-deploy-test:app
deploy/test-deploy.sh mc-deploy-test:app
deploy/test-deploy.sh mc-deploy-test:app --real-app   # #373 병합 뒤: 실제 앱의 상태 확인까지
```

기본 시험의 앱은 DB를 조회해 상태를 답하는 대역입니다. DB·Flyway·권한·백업은 실제 것을 씁니다.
