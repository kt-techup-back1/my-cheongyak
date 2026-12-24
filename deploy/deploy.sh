#!/usr/bin/env bash
# 맥미니 배포·롤백·백업·복원. 사용법과 주의점: docs/DEPLOYMENT.md
#   deploy.sh deploy <40자리 커밋 SHA | sha256:digest>
#   deploy.sh rollback [--schema-confirmed]
#   deploy.sh backup
#   deploy.sh restore <백업 파일> --confirm [--previous-image]
#   deploy.sh status
# 종료 코드: 0 성공 · 1 실패(기존 서비스는 유지되거나 이전 이미지로 복귀) · 2 실패했고 서비스도 정상이 아님
#
# 볼륨·데이터베이스·백업을 지우는 명령은 넣지 않습니다. 비밀값은 환경 변수와 표준 입력으로만 넘깁니다.
# macOS 기본 bash 3.2에서 실행됩니다.
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEPLOY_HOME="${MC_DEPLOY_HOME:-$HOME/.config/mc-deploy}"
DB_NAME=mycheongyak

switching=0
locked=0

log() { printf '%s %s\n' "$(date +%H:%M:%S)" "$*"; }
warn() { printf '%s 주의: %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { printf '%s 실패: %s\n' "$(date +%H:%M:%S)" "$1" >&2; exit "${2:-1}"; }

# ── 설정 ─────────────────────────────────────────────────────────────────────

# 소유자만 읽는 파일인지 확인합니다. GNU와 macOS의 stat 옵션이 다릅니다.
require_private_file() {
    [ -f "$1" ] || die "파일이 없습니다: $1"
    [ -O "$1" ] || die "내 계정이 소유한 파일이 아닙니다: $1"
    local mode
    mode="$(stat -c %a "$1" 2>/dev/null || stat -f %Lp "$1")"
    [ "$mode" = 600 ] || die "권한이 $mode 입니다. chmod 600 \"$1\" 을 실행하세요."
}

# 파일을 실행(source)하지 않고 아는 이름만 읽습니다. 오류에는 값을 찍지 않습니다.
load_settings() {
    DB_ADMIN_PASSWORD='' DB_OWNER_PASSWORD='' DB_APP_PASSWORD=''
    APP_PORT='' HEALTH_TIMEOUT_SECONDS='' IMAGE_REPOSITORY='' PROJECT_NAME=''
    local line key value number=0
    while IFS= read -r line || [ -n "$line" ]; do
        number=$((number + 1))
        case "$line" in ''|'#'*) continue ;; *=*) ;; *) die "deploy.env ${number}번째 줄이 이름=값 형식이 아닙니다." ;; esac
        key="${line%%=*}" value="${line#*=}"
        case "$key" in
            DB_ADMIN_PASSWORD|DB_OWNER_PASSWORD|DB_APP_PASSWORD|APP_PORT|HEALTH_TIMEOUT_SECONDS|IMAGE_REPOSITORY|PROJECT_NAME)
                printf -v "$key" '%s' "$value" ;;
            *) die "deploy.env ${number}번째 줄에 모르는 이름이 있습니다." ;;
        esac
    done < "$DEPLOY_HOME/deploy.env"

    APP_PORT="${APP_PORT:-24180}"
    HEALTH_TIMEOUT_SECONDS="${HEALTH_TIMEOUT_SECONDS:-180}"
    IMAGE_REPOSITORY="${IMAGE_REPOSITORY:-ghcr.io/kt-techup-back1/my-cheongyak}"
    PROJECT_NAME="${PROJECT_NAME:-mc-deploy}"
    for key in DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD; do
        [[ "${!key}" =~ ^[A-Za-z0-9_-]{24,}$ ]] || die "$key 는 영문·숫자·_·- 24자 이상이어야 합니다."
    done
    if [ "$DB_ADMIN_PASSWORD" = "$DB_OWNER_PASSWORD" ] || [ "$DB_ADMIN_PASSWORD" = "$DB_APP_PASSWORD" ] \
        || [ "$DB_OWNER_PASSWORD" = "$DB_APP_PASSWORD" ]; then
        die "세 DB 비밀번호를 서로 다르게 정하세요."
    fi
    [[ "$APP_PORT" =~ ^[1-9][0-9]{3,4}$ ]] || die "APP_PORT가 올바르지 않습니다."
    [[ "$HEALTH_TIMEOUT_SECONDS" =~ ^[1-9][0-9]{0,3}$ ]] || die "HEALTH_TIMEOUT_SECONDS가 올바르지 않습니다."
    [[ "$IMAGE_REPOSITORY" =~ ^[a-z0-9.:/_-]+$ ]] || die "IMAGE_REPOSITORY가 올바르지 않습니다."
    [[ "$PROJECT_NAME" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || die "PROJECT_NAME이 올바르지 않습니다."
    case "$PROJECT_NAME" in my-cheongyak*|mycheongyak*) die "PROJECT_NAME이 개발용 이름과 겹칩니다." ;; esac
}

# 개발 프로필은 미구현 API와 개발 도구를 엽니다.
check_app_profile() {
    local profile
    profile="$(sed -n 's/^SPRING_PROFILES_ACTIVE=//p' "$DEPLOY_HOME/app.env" | tail -n 1)"
    case "$profile" in ''|demo) ;; *) die "app.env의 SPRING_PROFILES_ACTIVE는 demo 또는 빈 값이어야 합니다." ;; esac
}

prepare() {
    command -v docker >/dev/null || die "docker 명령이 없습니다."
    [ -d "$DEPLOY_HOME" ] || die "설정 폴더가 없습니다: $DEPLOY_HOME (docs/DEPLOYMENT.md의 처음 준비)"
    DEPLOY_HOME="$(cd "$DEPLOY_HOME" && pwd -P)"
    local repository
    repository="$(dirname "$SCRIPT_DIR")"
    case "$DEPLOY_HOME/" in "$repository"/*) die "설정 폴더는 저장소 밖에 두세요: $DEPLOY_HOME" ;; esac
    require_private_file "$DEPLOY_HOME/deploy.env"
    require_private_file "$DEPLOY_HOME/app.env"
    load_settings
    check_app_profile
    STATE="$DEPLOY_HOME/state" BACKUPS="$DEPLOY_HOME/backups"
    mkdir -p "$STATE" "$BACKUPS"
    chmod 700 "$DEPLOY_HOME" "$STATE" "$BACKUPS"
    # 같은 이름의 환경 변수가 셸에 있어도 파일 값이 이깁니다.
    export DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD APP_PORT
    export APP_ENV_FILE="$DEPLOY_HOME/app.env" APP_IMAGE=none
}

compose() {
    # 실행 위치의 .env와 COMPOSE_FILE·COMPOSE_PROFILES가 끼어들지 못하게 합니다.
    env -u COMPOSE_FILE -u COMPOSE_PROFILES -u COMPOSE_ENV_FILES \
        docker compose --env-file /dev/null -p "$PROJECT_NAME" -f "$SCRIPT_DIR/compose.yaml" "$@"
}

# ── 잠금과 중단 처리 ─────────────────────────────────────────────────────────

lock() {
    local owner
    if ! mkdir "$STATE/lock" 2>/dev/null; then
        owner="$(cat "$STATE/lock/pid" 2>/dev/null || true)"
        if [ -z "$owner" ] || kill -0 "$owner" 2>/dev/null; then
            die "다른 배포가 진행 중입니다(PID ${owner:-확인 불가}). 아니라면 $STATE/lock 폴더를 지우세요."
        fi
        warn "중단된 배포의 잠금을 이어받습니다(PID $owner)."
    fi
    echo "$$" > "$STATE/lock/pid"
    locked=1
}

on_exit() {
    local code=$?
    trap - EXIT INT TERM HUP
    if [ "$switching" = 1 ]; then
        warn "앱을 바꾸는 중에 중단됐습니다."
        recover || code=2
    fi
    if [ "$locked" = 1 ]; then rm -f "$STATE/lock/pid"; rmdir "$STATE/lock" 2>/dev/null || true; fi
    exit "$code"
}
trap on_exit EXIT
trap 'exit 130' INT TERM HUP

# ── 상태 기록: "이미지<탭>그때의 스키마 버전" 한 줄 ──────────────────────────

record_image() { [ -f "$STATE/$1" ] && cut -f1 "$STATE/$1" || true; }
record_schema() { [ -f "$STATE/$1" ] && cut -f2 "$STATE/$1" || true; }

save_current() {
    local before
    before="$(record_image current)"
    if [ -n "$before" ] && [ "$before" != "$1" ]; then cp "$STATE/current" "$STATE/previous"; fi
    printf '%s\t%s\n' "$1" "$2" > "$STATE/current.tmp"
    mv "$STATE/current.tmp" "$STATE/current"
}

record_event() { printf '%s\t%s\t%s\n' "$(date +%Y-%m-%dT%H:%M:%S%z)" "$1" "$2" >> "$STATE/history.log"; }

# ── DB ───────────────────────────────────────────────────────────────────────

# 컨테이너 안 로컬 소켓으로 접속하므로 비밀번호가 필요 없습니다. 첫 인자는 계정, 둘째는 DB입니다.
db_psql() { compose exec -T db psql -X -q -v ON_ERROR_STOP=1 -U "$1" -d "$2" "${@:3}"; }

start_db() {
    log "DB를 확인합니다."
    compose up -d --wait --wait-timeout 120 db >/dev/null 2>&1 || die "DB가 준비되지 않았습니다. docker logs ${PROJECT_NAME}-db-1 을 확인하세요."
}

# 비밀번호는 표준 입력으로만 보냅니다(printf는 bash 내장이라 프로세스 목록에 남지 않음).
# 실패한 문장이 DB 로그에 비밀번호째 남지 않게 이 연결의 문장 기록을 끕니다.
prepare_roles() {
    {
        printf "SET log_min_error_statement = panic;\nSET log_statement = 'none';\n"
        printf "\\\\set owner_password '%s'\n\\\\set app_password '%s'\n" "$DB_OWNER_PASSWORD" "$DB_APP_PASSWORD"
        cat <<'SQL'
SELECT 'CREATE ROLE ' || name FROM unnest(ARRAY['my_cheongyak_owner', 'my_cheongyak_app']) AS name
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = name) \gexec
ALTER ROLE my_cheongyak_owner LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'owner_password';
ALTER ROLE my_cheongyak_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD :'app_password';
SQL
    } | db_psql postgres postgres || die "DB 계정을 준비하지 못했습니다."
    own_database "$DB_NAME" || die "DB 소유자를 정하지 못했습니다."
}

own_database() {
    db_psql postgres postgres <<SQL
ALTER DATABASE "$1" OWNER TO my_cheongyak_owner;
REVOKE ALL ON DATABASE "$1" FROM PUBLIC;
GRANT CONNECT ON DATABASE "$1" TO my_cheongyak_app;
SQL
}

# 적용된 마이그레이션 버전. 빈 DB는 0입니다.
schema_version() {
    local exists
    exists="$(db_psql postgres "$DB_NAME" -At -c "SELECT to_regclass('public.flyway_schema_history') IS NOT NULL")" || return 1
    if [ "$exists" = t ]; then
        db_psql postgres "$DB_NAME" -At -c \
            "SELECT coalesce(max(version::int), 0) FROM flyway_schema_history WHERE success AND version IS NOT NULL"
    else
        echo 0
    fi
}

# 결과 파일 이름을 BACKUP_FILE에 둡니다. 끝까지 쓴 파일만 .dump가 됩니다.
backup_db() {
    local version
    version="$(schema_version)" || die "DB 버전을 읽지 못했습니다."
    BACKUP_FILE="$BACKUPS/$(date +%Y%m%d-%H%M%S)-v$version.dump"
    compose exec -T db pg_dump -U postgres -d "$DB_NAME" -Fc > "$BACKUP_FILE.partial" || die "DB 백업에 실패했습니다."
    compose exec -T db pg_restore --list < "$BACKUP_FILE.partial" >/dev/null || die "만든 백업을 읽을 수 없습니다."
    mv "$BACKUP_FILE.partial" "$BACKUP_FILE"
    log "백업: $BACKUP_FILE"
}

# ── 이미지와 앱 ──────────────────────────────────────────────────────────────

# 태그는 바뀔 수 있으므로 받은 뒤에는 digest로만 다룹니다. 결과를 RELEASE_IMAGE에 둡니다.
fetch_image() {
    local reference architecture
    if [[ "$1" =~ ^[0-9a-f]{40}$ ]]; then
        reference="$IMAGE_REPOSITORY:$1"
    elif [[ "$1" =~ ^sha256:[0-9a-f]{64}$ ]]; then
        reference="$IMAGE_REPOSITORY@$1"
    else
        die "40자리 커밋 SHA나 sha256:digest를 지정하세요."
    fi
    log "이미지를 받습니다: $reference"
    docker pull -q "$reference" >/dev/null || die "이미지를 받지 못했습니다."
    RELEASE_IMAGE="$(docker image inspect --format '{{range .RepoDigests}}{{println .}}{{end}}' "$reference" \
        | awk -v prefix="$IMAGE_REPOSITORY@" 'index($0, prefix) == 1 && !found { print; found = 1 }')"
    [ -n "$RELEASE_IMAGE" ] || die "이미지 digest를 확인하지 못했습니다."
    architecture="$(docker image inspect --format '{{.Architecture}}' "$RELEASE_IMAGE")"
    [ "$architecture" = "$(docker version --format '{{.Server.Arch}}')" ] || die "이 서버용 이미지가 아닙니다($architecture)."
    log "digest: ${RELEASE_IMAGE#*@} · 커밋: $(docker image inspect \
        --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$RELEASE_IMAGE")"
}

host_health() {
    local attempt body
    for attempt in 1 2 3 4 5 6 7 8 9 10; do
        body="$(curl --noproxy '*' -s --max-time 3 "http://127.0.0.1:$APP_PORT/actuator/health" || true)"
        case "$body" in *'"status":"UP"'*) return 0 ;; esac
        [ "$attempt" = 10 ] || sleep 1
    done
    return 1
}

# 컨테이너 상태 확인과 127.0.0.1 포트 응답이 모두 정상이어야 성공입니다.
start_app() {
    docker image inspect "$1" >/dev/null 2>&1 || docker pull -q "$1" >/dev/null || return 1
    APP_IMAGE="$1" compose up -d --no-deps --wait --wait-timeout "$HEALTH_TIMEOUT_SECONDS" app >/dev/null 2>&1 || return 1
    host_health
}

keep_app_log() {
    local file
    file="$STATE/failed-$(date +%Y%m%d-%H%M%S).log"
    compose logs --no-color --tail 300 app > "$file" 2>&1 || true
    warn "실패한 앱의 로그: $file"
}

# 새 앱이 실패했을 때 마지막으로 정상이던 이미지로 되돌립니다. DB는 되돌리지 않습니다.
recover() {
    local image schema
    switching=0
    keep_app_log
    image="$(record_image current)"
    if [ -z "$image" ]; then
        compose stop app >/dev/null 2>&1 || true
        warn "되돌릴 이전 이미지가 없어 앱을 멈췄습니다. DB는 그대로입니다."
        return 1
    fi
    log "이전 이미지로 되돌립니다: ${image#*@}"
    if ! start_app "$image"; then
        warn "이전 이미지도 정상이 아닙니다. docs/DEPLOYMENT.md의 '복원'을 확인하세요."
        record_event rollback-failed "$image"
        return 1
    fi
    record_event rolled-back "$image"
    log "이전 이미지로 복귀했습니다."
    schema="$(schema_version 2>/dev/null || true)"
    if [ "$schema" != "$(record_schema current)" ]; then
        warn "DB는 V${schema:-?}로 올라간 상태입니다(이전 이미지는 V$(record_schema current)). docs/DEPLOYMENT.md의 'DB가 바뀐 뒤의 롤백'을 확인하세요."
    fi
}

# 첫 인자를 새 이미지로 실행하고, 실패하면 되돌린 뒤 종료합니다.
switch_app() {
    local schema
    switching=1
    log "앱을 실행하고 상태를 확인합니다(최대 ${HEALTH_TIMEOUT_SECONDS}초)."
    if start_app "$1"; then
        schema="$(schema_version)" || schema='?'
        save_current "$1" "$schema"
        switching=0
        return 0
    fi
    warn "상태 확인에 실패했습니다: ${1#*@}"
    record_event failed "$1"
    recover || exit 2
    exit 1
}

# ── 명령 ─────────────────────────────────────────────────────────────────────

cmd_deploy() {
    local before after
    [ $# = 1 ] || die "사용법: deploy.sh deploy <커밋 SHA | sha256:digest>"
    fetch_image "$1"
    start_db
    prepare_roles
    before="$(schema_version)" || die "DB 버전을 읽지 못했습니다."
    backup_db

    log "마이그레이션을 적용합니다(현재 V$before)."
    # 실패해도 기존 앱은 그대로 실행 중입니다. Flyway는 실패한 파일의 변경을 되돌립니다.
    APP_IMAGE="$RELEASE_IMAGE" compose run --rm --no-deps -T migrate < /dev/null > "$STATE/migrate.log" 2>&1 \
        || die "마이그레이션에 실패했습니다. 기존 앱은 바꾸지 않았습니다. 로그: $STATE/migrate.log"
    after="$(schema_version)" || die "DB 버전을 읽지 못했습니다."
    log "마이그레이션 완료: V$before → V$after"

    log "앱 계정 권한을 적용합니다."
    docker run --rm --network none --entrypoint cat "$RELEASE_IMAGE" /app/db/01-grants.sql \
        | db_psql my_cheongyak_owner "$DB_NAME" || die "권한 적용에 실패했습니다. 기존 앱은 바꾸지 않았습니다."

    switch_app "$RELEASE_IMAGE"
    record_event deployed "$RELEASE_IMAGE"
    log "배포 완료: http://127.0.0.1:$APP_PORT"
}

cmd_rollback() {
    local image recorded actual
    case "$#:${1:-}" in 0:|1:--schema-confirmed) ;; *) die "사용법: deploy.sh rollback [--schema-confirmed]" ;; esac
    image="$(record_image previous)"
    [ -n "$image" ] || die "되돌릴 이전 이미지가 없습니다."
    start_db
    recorded="$(record_schema previous)"
    actual="$(schema_version)" || die "DB 버전을 읽지 못했습니다."
    if [ "$recorded" != "$actual" ] && [ "${1:-}" != --schema-confirmed ]; then
        die "이전 이미지는 V$recorded, 지금 DB는 V$actual 입니다. docs/DEPLOYMENT.md의 'DB가 바뀐 뒤의 롤백'을 확인하고, 안전하면 --schema-confirmed를 붙이세요."
    fi
    log "이전 이미지: ${image#*@}"
    switch_app "$image"
    record_event manual-rollback "$image"
    log "롤백 완료"
}

cmd_backup() {
    [ $# = 0 ] || die "사용법: deploy.sh backup"
    start_db
    backup_db
}

# 백업을 새 DB에 먼저 복원하고, 성공했을 때만 이름을 맞바꿉니다. 지금 DB는 이름을 바꿔 남겨 둡니다.
cmd_restore() {
    local file stamp restored kept image
    if [ $# -lt 2 ] || [ $# -gt 3 ] || [ "$2" != --confirm ] || { [ $# = 3 ] && [ "$3" != --previous-image ]; }; then
        die "사용법: deploy.sh restore <백업 파일> --confirm [--previous-image]  (백업 뒤에 쌓인 데이터는 서비스에서 빠집니다)"
    fi
    file="$1"
    [ -s "$file" ] || die "백업 파일이 없습니다: $file"
    image="$(record_image current)"
    if [ $# = 3 ]; then
        image="$(record_image previous)"
        [ -n "$image" ] || die "이전 이미지가 없습니다."
    fi
    start_db
    prepare_roles
    stamp="$(date +%Y%m%d_%H%M%S)"
    restored="${DB_NAME}_restore_$stamp" kept="${DB_NAME}_before_$stamp"

    log "새 DB에 복원합니다: $restored"
    db_psql postgres postgres -c "CREATE DATABASE \"$restored\" TEMPLATE template0" || die "복원용 DB를 만들지 못했습니다."
    own_database "$restored" || die "복원용 DB의 소유자를 정하지 못했습니다."
    compose exec -T db pg_restore -U postgres -d "$restored" --exit-on-error --single-transaction < "$file" \
        || die "복원에 실패했습니다. 지금 DB와 앱은 바꾸지 않았습니다."

    log "앱을 멈추고 DB를 바꿉니다. 지금 DB는 $kept 로 남습니다."
    compose stop app >/dev/null 2>&1 || die "앱을 멈추지 못했습니다. DB는 바꾸지 않았습니다."
    if ! db_psql postgres postgres <<SQL
SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('$DB_NAME', '$restored') \g /dev/null
BEGIN;
ALTER DATABASE "$DB_NAME" RENAME TO "$kept";
ALTER DATABASE "$restored" RENAME TO "$DB_NAME";
COMMIT;
SQL
    then
        compose start app >/dev/null 2>&1 || true
        die "DB 이름을 바꾸지 못했습니다. 지금 DB를 그대로 씁니다."
    fi
    record_event restored "$(basename "$file")"
    if [ -z "$image" ]; then
        log "복원 완료. 실행할 앱 이미지 기록이 없어 앱은 켜지 않았습니다."
        return 0
    fi
    if ! start_app "$image"; then
        keep_app_log
        die "DB는 복원했지만 앱이 정상이 아닙니다. 이전 DB는 $kept 에 있습니다." 2
    fi
    save_current "$image" "$(schema_version)"
    log "복원 완료: V$(record_schema current)"
}

cmd_status() {
    echo "현재 이미지: $(record_image current) (V$(record_schema current))"
    echo "이전 이미지: $(record_image previous) (V$(record_schema previous))"
    compose ps -a
    if host_health; then echo "상태 확인: 정상"; else echo "상태 확인: 실패"; return 1; fi
}

command="${1:-}"
case "$command" in
    deploy|rollback|backup|restore) shift; prepare; lock; "cmd_$command" "$@" ;;
    status) prepare; cmd_status ;;
    *) sed -n '3,8p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,3\}//'; exit 1 ;;
esac
