#!/usr/bin/env bash
# 배포 절차를 격리된 환경에서 실제로 실행해 확인합니다(약 1분).
#   docker build -t mc-deploy-test:app . && deploy/test-deploy.sh mc-deploy-test:app [--real-app]
# 이 실행만의 이름(mc-deploy-test-<PID>)으로 레지스트리·DB·볼륨을 만들고 끝나면 그것만 지웁니다. 외부에 올리지 않습니다.
# 앱은 대역 이미지입니다(deploy/test/). --real-app을 붙이면 실제 앱 이미지도 배포해 상태 확인까지 봅니다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
app_image="${1:?사용법: deploy/test-deploy.sh <앱 이미지> [--real-app]}"
real_app="${2:-}"
name="mc-deploy-test-$$"
home="$(mktemp -d "${TMPDIR:-/tmp}/$name.XXXXXX")"
output="$home/output.log"
export MC_DEPLOY_HOME="$home/config"
images=()
sampler=''
passed=0

cleanup() {
    local code=$?
    [ -z "$sampler" ] || kill "$sampler" 2>/dev/null || true
    if [ "$code" != 0 ]; then echo "--- 마지막 출력"; tail -n 12 "$output" "$MC_DEPLOY_HOME"/state/failed-*.log 2>/dev/null || true; fi
    # 아래 이름은 모두 이 실행이 만든 것입니다.
    docker rm -f -v "$name-app-1" "$name-db-1" "$name-registry" >/dev/null 2>&1 || true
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
deploy() { ./deploy.sh "$@" >> "$output" 2>&1; }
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
running() { docker inspect --format '{{.Config.Image}}' "$name-app-1"; }
answers() { curl -s --max-time 5 "http://127.0.0.1:$port/actuator/health" | grep '"status":"UP"' >/dev/null; }

mkdir -m 700 "$MC_DEPLOY_HOME"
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
        --label "org.opencontainers.image.revision=$label" "$@" test >/dev/null
    publish "$label"
}
stub first --build-arg MODE=ok
stub second --build-arg MODE=ok
stub broken --build-arg MODE=exit
stub bad-sql --build-arg MODE=ok --build-arg EXTRA_SQL='CREATE TABLE deploy_test (id int); SELECT 1/0;'
stub schema-down --build-arg MODE=down --build-arg EXTRA_SQL='CREATE TABLE deploy_test (id int);' --build-arg EXTRA_GRANT=deploy_test
ok "로컬 레지스트리에 대역 이미지 5개 준비"

port="$(python3 -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
secrets="$home/secrets"
for key in DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD ACCESS_JWT_SECRET_BASE64; do
    value="$(openssl rand -hex 24)"
    echo "$value" >> "$secrets"
    if [ "$key" = ACCESS_JWT_SECRET_BASE64 ]; then
        printf 'SPRING_PROFILES_ACTIVE=demo\nACCESS_JWT_ISSUER=deploy-test\nACCESS_JWT_AUDIENCE=deploy-test\n%s=%s\n' "$key" "$value" > "$MC_DEPLOY_HOME/app.env"
    else
        echo "$key=$value" >> "$MC_DEPLOY_HOME/deploy.env"
    fi
done
printf 'APP_PORT=%s\nIMAGE_REPOSITORY=%s\nPROJECT_NAME=%s\nHEALTH_TIMEOUT_SECONDS=8\n' "$port" "$repository" "$name" >> "$MC_DEPLOY_HOME/deploy.env"
chmod 644 "$MC_DEPLOY_HOME/deploy.env"
chmod 600 "$MC_DEPLOY_HOME/app.env"

# 배포하는 동안 프로세스 인자에 비밀값이 나타나는지 계속 살핍니다. 비밀값은 파일로 넘깁니다.
# shellcheck disable=SC2009 # 이름이 아니라 인자 전체를 봐야 합니다.
( while :; do ps -axww -o command= | grep -F -f "$secrets" >> "$home/leaks" || true; sleep 0.1; done ) &
sampler=$!

echo "== 입력 검사"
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

echo "== 다음 배포와 실패"
expect 0 "두 번째 이미지 배포" deploy "$(tag second)"
second="$(running)"
expect 1 "뜨지 않는 이미지는 실패로 끝남" deploy "$(tag broken)"
check "이전 이미지로 복귀하고 응답함" test "$(running)" = "$second" -a "$(answers && echo up)" = up
: > "$home/interrupted.log"
./deploy.sh deploy "$(tag broken)" > "$home/interrupted.log" 2>&1 &
interrupted=$!
for _ in $(seq 100); do grep -q '앱을 실행하고' "$home/interrupted.log" && break; sleep 0.1; done
kill -TERM "$interrupted"
if wait "$interrupted"; then fail "중단한 배포가 성공으로 끝남"; fi
check "앱을 바꾸는 중에 중단해도 이전 이미지로 복귀" test "$(running)" = "$second" -a "$(answers && echo up)" = up
container="$(docker inspect --format '{{.Id}}' "$name-app-1")"
expect 1 "마이그레이션이 실패하면 중단" deploy "$(tag bad-sql)"
check "앱 컨테이너와 DB 버전은 그대로" test "$(docker inspect --format '{{.Id}}' "$name-app-1"):$(version)" = "$container:$base"
check "데이터는 그대로" test "$(drafts)" = a

echo "== 백업과 복원"
expect 0 "백업" backup
backup="$(find "$MC_DEPLOY_HOME/backups" -name '*.dump' | sort | tail -n 1)"
add_draft b
expect 1 "DB를 올린 뒤 상태 확인에 실패" deploy "$(tag schema-down)"
check "이미지는 복귀, DB는 올라간 채로 남음" test "$(running):$(version)" = "$second:$((base + 1))"
check "DB가 바뀌었다고 알림" grep -q 'DB가 바뀐 뒤의 롤백' "$output"
expect 1 "DB 버전이 다르면 수동 롤백을 막음" rollback
expect 0 "백업 복원" restore "$backup" --confirm
check "백업 시점의 버전과 데이터로 돌아옴" test "$(version):$(drafts)" = "$base:a"
check "복원 전 DB는 이름을 바꿔 남김" test "$(drafts "$(sql postgres "SELECT datname FROM pg_database WHERE datname LIKE 'mycheongyak_before_%'")")" = ab
check "복원 뒤에도 앱 계정으로 정상 응답" answers
expect 0 "수동 롤백" rollback
check "롤백한 이미지로 바뀜" test "$(running)" != "$second"
expect 0 "백업 복원과 이전 이미지 실행을 함께" restore "$backup" --confirm --previous-image
check "이전 이미지와 백업 데이터로 정상 응답" test "$(running):$(drafts):$(answers && echo up)" = "$second:a:up"

if [ "$real_app" = --real-app ]; then
    echo "== 실제 앱 이미지"
    docker tag "$app_image" "$repository:$(tag real)"
    publish real
    sed -i.bak 's/^HEALTH_TIMEOUT_SECONDS=.*/HEALTH_TIMEOUT_SECONDS=60/' "$MC_DEPLOY_HOME/deploy.env"
    rm "$MC_DEPLOY_HOME/deploy.env.bak"
    expect 0 "실제 앱 배포" deploy "$(tag real)"
fi

echo "== 비밀값"
kill "$sampler"; sampler=''
check "프로세스 인자에 비밀값 없음" test ! -s "$home/leaks"
{ cat "$output" "$home/interrupted.log" "$MC_DEPLOY_HOME"/state/*; docker logs "$name-db-1"; docker logs "$name-app-1"; } > "$home/all.log" 2>&1
if grep -qF -f "$secrets" "$home/all.log"; then fail "로그에 비밀값이 있음"; fi
ok "스크립트·Flyway·DB·앱 로그에 비밀값 없음"
echo "모두 통과: ${passed}개, ${SECONDS}초"
