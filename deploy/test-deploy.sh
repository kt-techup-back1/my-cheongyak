#!/usr/bin/env bash
# 배포 절차를 격리된 환경에서 실제로 실행해 확인합니다(1~2분).
#   docker build -t mc-deploy-test:app . && deploy/test-deploy.sh mc-deploy-test:app [--real-app]
# 이 실행만의 이름(mc-deploy-test-<PID>)으로 레지스트리·DB·볼륨을 만들고 끝나면 그것만 지웁니다. 외부에 올리지 않습니다.
# 앱과 gh는 대역입니다(deploy/test/). 실제 출처 증명은 확인하지 않고, 검증에 넘기는 조건과 실패했을 때의 동작을 봅니다.
# --real-app을 붙이면 실제 앱 이미지도 배포해 상태 확인까지 봅니다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
app_image="${1:?사용법: deploy/test-deploy.sh <앱 이미지> [--real-app]}"
real_app="${2:-}"
name="mc-deploy-test-$$"
home="$(mktemp -d "${TMPDIR:-/tmp}/$name.XXXXXX")"
output="$home/output.log"
export MC_DEPLOY_HOME="$home/config"
export FAKE_GH="$home/gh"
images=()
sampler=''
passed=0

cleanup() {
    local code=$?
    [ -z "$sampler" ] || kill "$sampler" 2>/dev/null || true
    if [ "$code" != 0 ]; then echo "--- 마지막 출력"; tail -n 12 "$output" "$MC_DEPLOY_HOME"/state/failed-*.log 2>/dev/null || true; fi
    # 아래 이름은 모두 이 실행이 만든 것입니다.
    docker rm -f -v "$name-tunnel-1" "$name-app-1" "$name-db-1" "$name-registry" >/dev/null 2>&1 || true
    docker network rm "${name}_data" "${name}_edge" >/dev/null 2>&1 || true
    docker volume rm "${name}_db-data" >/dev/null 2>&1 || true
    [ "${#images[@]}" = 0 ] || docker image rm "${images[@]}" >/dev/null 2>&1 || true
    rm -rf "$home"
    exit "$code"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

ok() { passed=$((passed + 1)); printf '%3ss  통과: %s\n' "$SECONDS" "$1"; }
fail() { echo "실패: $1" >&2; exit 1; }
check() { local what="$1"; shift; if "$@"; then ok "$what"; else fail "$what"; fi; }
# 설치된 파일을 launchd처럼 최소 환경에서 실행합니다.
deploy_command() {
    env -i HOME="$HOME" PATH="$home/tools:$tool_path" DOCKER_HOST="$docker_host" MC_DEPLOY_HOME="$MC_DEPLOY_HOME" FAKE_GH="$FAKE_GH" \
        /bin/bash "$MC_DEPLOY_HOME/bin/deploy.sh" "$@"
}
deploy() { deploy_command "$@" >> "$output" 2>&1; }
# 종료 코드가 기대와 같은지 봅니다.
expect() {
    local wanted="$1" what="$2" code=0
    shift 2
    deploy "$@" || code=$?
    [ "$code" = "$wanted" ] || fail "$what (종료 코드 $code, 기대 $wanted)"
    ok "$what"
}
sql() { docker exec "$name-db-1" psql -X -qAt -v ON_ERROR_STOP=1 -U "$1" -d "${3:-mycheongyak}" -c "$2"; }
drafts() { sql postgres "SELECT string_agg(left(token_hash, 1), '' ORDER BY token_hash) FROM guest_draft" "${1:-mycheongyak}"; }
add_draft() {
    sql my_cheongyak_app "INSERT INTO guest_draft (token_hash, answers, created_at, expires_at)
        VALUES (repeat('$1', 64), '{}', now(), now() + interval '168 hours')"
}
version() { sql postgres "SELECT max(version::int) FROM flyway_schema_history WHERE success"; }
develop() { for label in "$@"; do tag "$label"; echo; done > "$FAKE_GH/develop"; }
app_id() { docker inspect --format '{{.Id}}' "$name-app-1"; }
# 자동 배포가 아무 출력 없이 성공하고 앱을 바꾸지 않는지 봅니다.
expect_idle() {
    local before after
    before="$(app_id)"
    after="$(deploy_command auto 2>&1)" || fail "$1 (실패로 끝남)"
    [ -z "$after" ] && [ "$(app_id)" = "$before" ] || fail "$1"
    ok "$1"
}
running() { docker inspect --format '{{.Config.Image}}' "$name-app-1"; }
answers() { curl -s --max-time 5 "http://127.0.0.1:$port/actuator/health" | grep '"status":"UP"' >/dev/null; }

mkdir -m 700 "$MC_DEPLOY_HOME"
mkdir "$FAKE_GH" "$home/tools"
touch "$FAKE_GH/unattested"
cp test/gh "$home/tools/gh"
chmod +x "$home/tools/gh"
docker_host="${DOCKER_HOST:-$(docker context inspect --format '{{.Endpoints.docker.Host}}')}"
tool_path="$(dirname "$(command -v docker)"):/usr/bin:/bin:/usr/sbin:/sbin"
docker run -d --name "$name-registry" -p 127.0.0.1::5000 \
    registry:3@sha256:b16f50434f3fc0f545c4b340b166b0d80f229c027859729bff1407396d006586 >/dev/null
repository="$(docker port "$name-registry" 5000/tcp)/$name/app"

# 이미지 태그는 실제와 같은 40자리 형식입니다.
tag() { printf '%s' "$1" | shasum | cut -c1-40; }
publish() { docker push -q "$repository:$(tag "$1")" >/dev/null; images+=("$repository:$(tag "$1")"); }
stub() {
    local label="$1"
    shift
    docker build -q -t "$repository:$(tag "$label")" --build-arg APP_IMAGE="$app_image" \
        --label "org.opencontainers.image.revision=$(tag "$label")" "$@" test >/dev/null
    publish "$label"
}
stub first --build-arg MODE=ok
stub second --build-arg MODE=ok
stub broken --build-arg MODE=exit
stub broken-auto --build-arg MODE=exit
stub rogue --build-arg MODE=ok
stub changed --build-arg MODE=ok --build-arg CHANGE_FILES=1
stub third --build-arg MODE=ok
stub bad-sql --build-arg MODE=ok --build-arg EXTRA_SQL='CREATE TABLE deploy_test (id int); SELECT 1/0;'
stub schema-down --build-arg MODE=down --build-arg EXTRA_SQL='CREATE TABLE deploy_test (id int);' --build-arg EXTRA_GRANT=deploy_test
ok "로컬 레지스트리에 대역 이미지 9개 준비"

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
secrets="$home/secrets"
for key in DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD ACCESS_JWT_SECRET_BASE64; do
    value="$(openssl rand -hex 24)"
    echo "$value" >> "$secrets"
    if [ "$key" = ACCESS_JWT_SECRET_BASE64 ]; then
        printf 'SPRING_PROFILES_ACTIVE=demo\nSERVICE_ORIGIN=https://mycheongyak.example.com\nACCESS_JWT_ISSUER=deploy-test\nACCESS_JWT_AUDIENCE=deploy-test\n%s=%s\n' "$key" "$value" > "$MC_DEPLOY_HOME/app.env"
    else
        echo "$key=$value" >> "$MC_DEPLOY_HOME/deploy.env"
    fi
done
printf 'APP_PORT=%s\nIMAGE_REPOSITORY=%s\nPROJECT_NAME=%s\nHEALTH_TIMEOUT_SECONDS=8\nBACKUP_KEEP=3\n' "$port" "$repository" "$name" >> "$MC_DEPLOY_HOME/deploy.env"
chmod 644 "$MC_DEPLOY_HOME/deploy.env"
chmod 600 "$MC_DEPLOY_HOME/app.env"

# 배포하는 동안 프로세스 인자에 비밀값이 나타나는지 계속 살핍니다. 비밀값은 파일로 넘깁니다.
# shellcheck disable=SC2009 # 이름이 아니라 인자 전체를 봐야 합니다.
( while :; do ps -axww -o command= | grep -F -f "$secrets" >> "$home/leaks" || true; sleep 0.1; done ) &
sampler=$!

echo "== 설치와 입력 검사"
./install.sh >> "$output" 2>&1 || fail "설치"
check "launchd 설정 파일 형식" plutil -lint -s "$MC_DEPLOY_HOME/kr.co.mycheongyak.deploy.plist"
docker image inspect --format '{{index .RepoDigests 0}}' "$repository:$(tag rogue)" | sed 's/.*@//' > "$FAKE_GH/unattested"
check "처음 설치하면 자동 배포는 멈춘 상태" grep -q "처음 설치" "$MC_DEPLOY_HOME/state/paused"
expect 1 "권한이 600이 아닌 환경 파일을 거부" deploy "$(tag first)"
chmod 600 "$MC_DEPLOY_HOME/deploy.env"
expect 1 "커밋 SHA나 digest가 아닌 태그를 거부" deploy latest

echo "== 첫 배포"
expect 2 "되돌릴 이미지가 없는 첫 배포 실패는 앱을 멈추고 끝남" deploy "$(tag broken)"
check "앱이 재시작을 반복하지 않음" test "$(docker inspect --format '{{.State.Status}}' "$name-app-1")" = exited
expect 0 "빈 환경에 배포" deploy "$(tag first)"
check "127.0.0.1 포트에서 상태 확인 응답" answers
check "앱은 digest로 실행" test "$(running)" = "$(cut -f1 "$MC_DEPLOY_HOME/state/current")"
check "앱 포트는 127.0.0.1에만 열림" test "$(docker port "$name-app-1")" = "8080/tcp -> 127.0.0.1:$port"
check "DB 포트는 열리지 않음" test -z "$(docker port "$name-db-1")"
check "테이블 소유자는 마이그레이션 계정" test "$(sql postgres "SELECT DISTINCT tableowner FROM pg_tables WHERE schemaname = 'public'")" = my_cheongyak_owner
if sql my_cheongyak_app 'CREATE TABLE denied (id int)' 2>/dev/null; then fail "앱 계정이 테이블을 만들 수 있음"; fi
ok "앱 계정은 테이블을 만들 수 없음"
base="$(version)"
add_draft a

echo "== 자동 배포"
develop docs-only second first
expect_idle "켜기 전에는 새 이미지가 있어도 배포하지 않음"
expect 0 "첫 배포를 확인한 뒤 자동 배포를 켬" resume
./install.sh >> "$output" 2>&1 || fail "다시 설치"
check "다시 설치해도 켠 상태 유지" test ! -f "$MC_DEPLOY_HOME/state/paused"
expect 0 "이미지가 있는 가장 최신 커밋을 자동 배포" auto
second="$(running)"
check "두 번째 이미지로 바뀜" test "$(cut -f3 "$MC_DEPLOY_HOME/state/current")" = "$(tag second)"
expect_idle "이미 배포한 이미지는 건너뜀"
develop rogue second first
expect 3 "출처를 확인하지 못하면 배포하지 않음" auto
check "앱은 그대로" test "$(running)" = "$second"
expect 3 "수동 배포도 출처를 확인" deploy "$(tag rogue)"
deploy auto || true
deploy auto || true
deploy auto || fail "반복 제한"
expect_idle "출처 확인 실패는 3번까지만 시도"
develop changed second first
expect 0 "배포 파일이 바뀐 커밋은 설치를 기다림" auto
check "앱은 그대로" test "$(running)" = "$second"
expect_idle "설치 전에는 다시 시도하지 않음"
./install.sh >> "$output" 2>&1
check "설치하면 기다리던 이미지를 다시 확인" test -z "$(grep files-changed "$MC_DEPLOY_HOME/state/skipped")"
develop broken-auto second first
expect 1 "뜨지 않는 이미지는 실패로 끝남" auto
check "이전 이미지로 복귀하고 응답함" test "$(running)" = "$second" -a "$(answers && echo up)" = up
expect_idle "실패한 이미지는 다시 시도하지 않음"

echo "== 중단과 마이그레이션 실패"
: > "$home/interrupted.log"
deploy_command deploy "$(tag broken)" > "$home/interrupted.log" 2>&1 &
interrupted=$!
for _ in $(seq 100); do grep -q '앱을 실행하고' "$home/interrupted.log" && break; sleep 0.1; done
kill -TERM "$(cut -d ' ' -f1 "$MC_DEPLOY_HOME/state/lock/pid")"
if wait "$interrupted"; then fail "중단한 배포가 성공으로 끝남"; fi
check "앱을 바꾸는 중에 중단해도 이전 이미지로 복귀" test "$(running)" = "$second" -a "$(answers && echo up)" = up
container="$(docker inspect --format '{{.Id}}' "$name-app-1")"
expect 1 "마이그레이션이 실패하면 중단" deploy "$(tag bad-sql)"
check "앱을 바꾸기 전에 실패한 배포도 기록" grep -q "aborted.$(tag bad-sql)" "$MC_DEPLOY_HOME/state/history.log"
check "앱 컨테이너와 DB 버전은 그대로" test "$(docker inspect --format '{{.Id}}' "$name-app-1"):$(version)" = "$container:$base"
check "데이터는 그대로" test "$(drafts)" = a

echo "== 백업과 복원"
expect 0 "백업" backup
backup="$(find "$MC_DEPLOY_HOME/backups" -name '*.dump' | sort | tail -n 1)"
mv "$backup" "$home/keep.dump"
backup="$home/keep.dump"
add_draft b
expect 1 "DB를 올린 뒤 상태 확인에 실패" deploy "$(tag schema-down)"
check "이미지는 복귀, DB는 올라간 채로 남음" test "$(running):$(version)" = "$second:$((base + 1))"
check "DB가 바뀌었다고 알림" grep -q 'DB가 바뀐 뒤의 롤백' "$output"
expect 1 "DB 버전이 다르면 수동 롤백을 막음" rollback
expect 0 "백업 복원" restore "$backup" --confirm
check "백업 시점의 버전과 데이터로 돌아옴" test "$(version):$(drafts)" = "$base:a"
check "복원 전 DB는 이름을 바꿔 남김" test "$(drafts "$(sql postgres "SELECT datname FROM pg_database WHERE datname LIKE 'mycheongyak_before_%'")")" = ab
check "복원 뒤에도 앱 계정으로 정상 응답" answers

echo "== 멈춤·동시 실행·수동 롤백"
develop third second first
expect 0 "자동 배포 멈춤" pause 발표
expect_idle "멈춘 동안 새 이미지가 있어도 배포하지 않음"
# 기한은 파일 이름의 시각으로 셉니다. 31일 전은 지우고 29일 전과 사용자가 이름을 바꾼 파일은 남깁니다.
stamp() { date -v"-$1d" +%Y%m%d-%H%M%S 2>/dev/null || date -d "$1 days ago" +%Y%m%d-%H%M%S; }
backups="$MC_DEPLOY_HOME/backups"
expired="$(stamp 31)" recent="$(stamp 29)"
touch "$backups/$expired-v1.dump" "$backups/$expired-v1.dump.partial" "$backups/$recent-v1.dump" "$backups/$expired-v1-keep.dump"
expect 0 "멈춘 상태의 주기 실행" auto
check "30일이 지난 백업과 만들다 만 파일을 지움" test ! -e "$backups/$expired-v1.dump" -a ! -e "$backups/$expired-v1.dump.partial"
check "기한 안의 백업과 이름을 바꾼 백업은 남김" test -e "$backups/$recent-v1.dump" -a -e "$backups/$expired-v1-keep.dump"
check "멈춘 동안 앱은 그대로" test "$(running)" = "$second"
echo BACKUP_MAX_DAYS=28 >> "$MC_DEPLOY_HOME/deploy.env"
expect 0 "기한을 28일로 바꿈" auto
check "바꾼 기한으로 지움" test ! -e "$backups/$recent-v1.dump"
sed -i.bak '/^BACKUP_MAX_DAYS=/d' "$MC_DEPLOY_HOME/deploy.env"
rm "$MC_DEPLOY_HOME/deploy.env.bak" "$backups/$expired-v1-keep.dump"
status="$(deploy_command status 2>&1)" || fail "status"
check "status가 복원 뒤 남은 DB와 정리 기한을 알림" test "$(grep -c '직접 정리' <<< "$status"):$(grep -c 'mycheongyak_before_' <<< "$status")" = 1:1
expect 0 "다시 시작" resume
deploy_command auto > "$home/auto1.log" 2>&1 & one=$!
deploy_command auto > "$home/auto2.log" 2>&1 & two=$!
wait "$one" || fail "동시 실행 1"
wait "$two" || fail "동시 실행 2"
third="$(running)"
check "동시에 실행해도 한 번만 배포" test "$(grep -c "deployed.$(tag third)" "$MC_DEPLOY_HOME/state/history.log"):$([ "$third" != "$second" ] && echo changed)" = 1:changed
expect 0 "수동 롤백" rollback
check "롤백한 이미지로 바뀜" test "$(running)" = "$second"
expect_idle "롤백한 이미지를 자동 배포가 다시 올리지 않음"
expect 0 "수동으로는 다시 배포할 수 있음" deploy "$(tag third)"
family() { docker exec "$name-app-1" printenv MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED; }
check "가족 정보 수집은 기본으로 켜짐" test "$(family)" = true
echo MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED=false >> "$MC_DEPLOY_HOME/app.env"
expect 0 "app.env를 고치고 같은 커밋을 다시 배포" deploy "$(tag third)"
check "app.env의 값으로 꺼짐" test "$(family)" = false
sed -i.bak '/FAMILYPROFILECOLLECTION/d' "$MC_DEPLOY_HOME/app.env"
rm "$MC_DEPLOY_HOME/app.env.bak"
expect 0 "백업 복원과 이전 이미지 실행을 함께" restore "$backup" --confirm --previous-image
check "이전 이미지와 백업 데이터로 정상 응답" test "$(running):$(drafts):$(answers && echo up)" = "$second:a:up"
check "백업은 정한 개수만 남고 소유자만 읽음" test "$(find "$MC_DEPLOY_HOME/backups" -name '*.dump' | wc -l | tr -d ' '):$(find "$MC_DEPLOY_HOME/backups" -type f ! -perm 600 | wc -l | tr -d ' ')" = 3:0

echo "== 터널 자리"
expect 1 "토큰 파일이 없으면 터널을 켜지 않음" tunnel up
check "터널 컨테이너를 만들지 않음" test -z "$(docker ps -aq --filter "name=^$name-tunnel-1$")"
tunnel_token="$(openssl rand -hex 24)"
echo "$tunnel_token" >> "$secrets"
echo "$tunnel_token" > "$MC_DEPLOY_HOME/tunnel.token"
chmod 600 "$MC_DEPLOY_HOME/tunnel.token"
expect 1 "연결되지 않는 토큰이면 멈춤" tunnel up
check "토큰 파일은 읽힘" test -n "$(docker logs "$name-tunnel-1" 2>&1 | grep -i 'token is not valid')"
check "토큰이 컨테이너 설정에 없음" test -z "$(docker inspect "$name-tunnel-1" | grep -F "$tunnel_token")"
check "터널은 앱과 같은 네트워크에만 연결" test "$(docker inspect --format '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$name-tunnel-1")" = "${name}_edge "
reach() { docker run --rm --network "${name}_edge" --entrypoint sh "$repository:$(tag first)" -c "nc -z -w 2 $1 $2" 2>/dev/null; }
check "그 네트워크에서 앱은 열림" reach app 8080
if reach db 5432 || reach "$(docker inspect --format "{{(index .NetworkSettings.Networks \"${name}_data\").IPAddress}}" "$name-db-1")" 5432; then
    fail "터널 네트워크에서 DB에 연결됨"
fi
ok "그 네트워크에서 DB에는 닿지 않음"

if [ "$real_app" = --real-app ]; then
    echo "== 실제 앱 이미지"
    echo "FROM $app_image" | docker build -q -t "$repository:$(tag real)" --label "org.opencontainers.image.revision=$(tag real)" - >/dev/null
    publish real
    sed -i.bak 's/^HEALTH_TIMEOUT_SECONDS=.*/HEALTH_TIMEOUT_SECONDS=60/' "$MC_DEPLOY_HOME/deploy.env"
    rm "$MC_DEPLOY_HOME/deploy.env.bak"
    develop real third second first
    expect 0 "실제 앱을 자동 배포" auto
    check "실제 앱이 상태 확인에 응답" answers
    # 환경 변수 이름이 실제 앱에서 효과가 있는지 API 응답으로 봅니다.
    api="http://127.0.0.1:$port/api/v1"
    status_of() { curl -s -o /dev/null -w '%{http_code}' --max-time 10 -H 'Origin: https://mycheongyak.example.com' -H 'Content-Type: application/json' "$@"; }
    unborn='{"unbornChildCount":0}' spouse='{"spouse":{"ownsHome":false}}'
    check "가입·로그인은 닫혀 있음" test "$(status_of -d '{}' "$api/auth/login"):$(status_of -d '{}' "$api/auth/signup")" = 403:403
    check "가족 정보는 받고 태아 수는 거부" test "$(status_of -d "$spouse" "$api/guest/draft"):$(status_of -d "$unborn" "$api/guest/draft")" = 201:400
    check "문래 표본 공고 1건" test "$(sql postgres "SELECT count(*) FROM announcement WHERE notice_fingerprint = 'fixture:2026000560'")" = 1
    for _ in $(seq 130); do printf 'url = "%s/announcements"\noutput = /dev/null\n' "$api"; done > "$home/burst"
    curl -s --max-time 30 -H 'X-Forwarded-For: 203.0.113.1' -K "$home/burst"
    check "요청 제한은 방문자 IP마다 따로 적용" test \
        "$(status_of -H 'X-Forwarded-For: 203.0.113.1' "$api/announcements"):$(status_of -H 'X-Forwarded-For: 203.0.113.2' "$api/announcements")" = 429:200
    printf '%s\n' SIGN_IN_ENABLED=true MYCHEONGYAK_PRIVACY_FAMILYPROFILECOLLECTIONENABLED=false \
        MYCHEONGYAK_PRIVACY_SENSITIVEPROFILECOLLECTIONENABLED=true >> "$MC_DEPLOY_HOME/app.env"
    expect 0 "app.env에서 값을 바꾸고 다시 배포" deploy "$(tag real)"
    check "가입·로그인이 열림" test "$(status_of -d '{}' "$api/auth/login")" = 400
    check "가족 정보는 거부하고 태아 수는 받음" test "$(status_of -d "$spouse" "$api/guest/draft"):$(status_of -d "$unborn" "$api/guest/draft")" = 400:201
fi

echo "== 비밀값"
kill "$sampler"; sampler=''
check "프로세스 인자에 비밀값 없음" test ! -s "$home/leaks"
{ cat "$home"/*.log "$MC_DEPLOY_HOME"/state/*; docker logs "$name-db-1"; docker logs "$name-app-1"; docker logs "$name-tunnel-1"; } > "$home/all.log" 2>&1
if grep -qF -f "$secrets" "$home/all.log"; then fail "로그에 비밀값이 있음"; fi
ok "스크립트·Flyway·DB·앱 로그에 비밀값 없음"
echo "모두 통과: ${passed}개, ${SECONDS}초"
