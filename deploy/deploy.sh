#!/usr/bin/env bash
# 맥미니 배포·롤백·백업·복원. 사용법과 주의점: docs/DEPLOYMENT.md
#   deploy.sh auto                        develop의 새 이미지를 찾아 배포(launchd가 주기적으로 실행)
#   deploy.sh pause [이유] | resume       자동 배포 멈춤 | 다시 시작
#   deploy.sh deploy <40자리 커밋 SHA | sha256:digest>
#   deploy.sh rollback [--schema-confirmed]
#   deploy.sh backup
#   deploy.sh restore <백업 파일> --confirm [--previous-image]
#   deploy.sh tunnel up|down
#   deploy.sh status
# 종료 코드: 0 성공 · 1 실패(기존 서비스는 유지되거나 이전 이미지로 복귀) · 2 실패했고 서비스도 정상이 아님
#            3 이미지를 확인하거나 받지 못해 아무것도 하지 않음
#
# 볼륨·데이터베이스를 지우는 명령은 넣지 않습니다. 백업 파일은 BACKUP_KEEP개, BACKUP_MAX_DAYS일까지만 남깁니다.
# 비밀값은 환경 변수와 표준 입력으로만 넘깁니다.
# macOS 기본 bash 3.2에서 실행됩니다.
set -euo pipefail
umask 077

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
DEPLOY_HOME="${MC_DEPLOY_HOME:-$HOME/.config/mc-deploy}"
DB_NAME=mycheongyak
# 이미지를 만든 곳. 설정으로 바꿀 수 없게 고정합니다.
SOURCE_REPOSITORY=kt-techup-back1/my-cheongyak
SOURCE_REF=refs/heads/develop
SIGNER_WORKFLOW="$SOURCE_REPOSITORY/.github/workflows/repository-checks.yml"
MAX_ATTEMPTS=3

switching=0
locked=0
auto_digest=''
releasing=0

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
    APP_PORT='' HEALTH_TIMEOUT_SECONDS='' IMAGE_REPOSITORY='' PROJECT_NAME='' BACKUP_KEEP='' BACKUP_MAX_DAYS=''
    local line key value number=0
    while IFS= read -r line || [ -n "$line" ]; do
        number=$((number + 1))
        case "$line" in ''|'#'*) continue ;; *=*) ;; *) die "deploy.env ${number}번째 줄이 이름=값 형식이 아닙니다." ;; esac
        key="${line%%=*}" value="${line#*=}"
        case "$key" in
            DB_ADMIN_PASSWORD|DB_OWNER_PASSWORD|DB_APP_PASSWORD|APP_PORT|HEALTH_TIMEOUT_SECONDS|IMAGE_REPOSITORY|PROJECT_NAME|BACKUP_KEEP|BACKUP_MAX_DAYS)
                printf -v "$key" '%s' "$value" ;;
            *) die "deploy.env ${number}번째 줄에 모르는 이름이 있습니다." ;;
        esac
    done < "$DEPLOY_HOME/deploy.env"

    APP_PORT="${APP_PORT:-24180}"
    HEALTH_TIMEOUT_SECONDS="${HEALTH_TIMEOUT_SECONDS:-180}"
    IMAGE_REPOSITORY="${IMAGE_REPOSITORY:-ghcr.io/kt-techup-back1/my-cheongyak}"
    PROJECT_NAME="${PROJECT_NAME:-mc-deploy}"
    BACKUP_KEEP="${BACKUP_KEEP:-10}"
    BACKUP_MAX_DAYS="${BACKUP_MAX_DAYS:-30}"
    for key in DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD; do
        [[ "${!key}" =~ ^[A-Za-z0-9_-]{24,}$ ]] || die "$key 는 영문·숫자·_·- 24자 이상이어야 합니다."
    done
    if [ "$DB_ADMIN_PASSWORD" = "$DB_OWNER_PASSWORD" ] || [ "$DB_ADMIN_PASSWORD" = "$DB_APP_PASSWORD" ] \
        || [ "$DB_OWNER_PASSWORD" = "$DB_APP_PASSWORD" ]; then
        die "세 DB 비밀번호를 서로 다르게 정하세요."
    fi
    [[ "$APP_PORT" =~ ^[1-9][0-9]{3,4}$ ]] || die "APP_PORT가 올바르지 않습니다."
    [[ "$HEALTH_TIMEOUT_SECONDS" =~ ^[1-9][0-9]{0,3}$ ]] || die "HEALTH_TIMEOUT_SECONDS가 올바르지 않습니다."
    [[ "$BACKUP_KEEP" =~ ^[1-9][0-9]{0,2}$ ]] || die "BACKUP_KEEP이 올바르지 않습니다."
    [[ "$BACKUP_MAX_DAYS" =~ ^[1-9][0-9]{0,2}$ ]] || die "BACKUP_MAX_DAYS가 올바르지 않습니다."
    [[ "$IMAGE_REPOSITORY" =~ ^[a-z0-9.:/_-]+$ ]] || die "IMAGE_REPOSITORY가 올바르지 않습니다."
    [[ "$PROJECT_NAME" =~ ^[a-z0-9][a-z0-9_-]*$ ]] || die "PROJECT_NAME이 올바르지 않습니다."
    case "$PROJECT_NAME" in my-cheongyak*|mycheongyak*) die "PROJECT_NAME이 개발용 이름과 겹칩니다." ;; esac
}

# 개발 프로필은 미구현 API와 개발 도구를 엽니다.
check_app_profile() {
    local profile
    profile="$(cat "$SCRIPT_DIR/app-defaults.env" "$DEPLOY_HOME/app.env" | sed -n 's/^SPRING_PROFILES_ACTIVE=//p' | tail -n 1)"
    case "$profile" in ''|demo) ;; *) die "app.env의 SPRING_PROFILES_ACTIVE는 demo 또는 빈 값이어야 합니다." ;; esac
}

prepare() {
    command -v docker >/dev/null || die "docker 명령이 없습니다."
    [ -d "$DEPLOY_HOME" ] || die "설정 폴더가 없습니다: $DEPLOY_HOME (docs/DEPLOYMENT.md의 처음 준비)"
    DEPLOY_HOME="$(cd "$DEPLOY_HOME" && pwd -P)"
    if git -C "$DEPLOY_HOME" rev-parse --git-dir >/dev/null 2>&1; then die "설정 폴더는 Git 저장소 밖에 두세요: $DEPLOY_HOME"; fi
    require_private_file "$DEPLOY_HOME/deploy.env"
    require_private_file "$DEPLOY_HOME/app.env"
    load_settings
    check_app_profile
    STATE="$DEPLOY_HOME/state" BACKUPS="$DEPLOY_HOME/backups"
    mkdir -p "$STATE" "$BACKUPS"
    chmod 700 "$DEPLOY_HOME" "$STATE" "$BACKUPS"
    # 같은 이름의 환경 변수가 셸에 있어도 파일 값이 이깁니다.
    export DB_ADMIN_PASSWORD DB_OWNER_PASSWORD DB_APP_PASSWORD APP_PORT
    export APP_ENV_FILE="$DEPLOY_HOME/app.env" APP_IMAGE=none TUNNEL_TOKEN=''
}

compose() {
    # 실행 위치의 .env와 COMPOSE_FILE·COMPOSE_PROFILES가 끼어들지 못하게 합니다.
    env -u COMPOSE_FILE -u COMPOSE_PROFILES -u COMPOSE_ENV_FILES \
        docker compose --env-file /dev/null -p "$PROJECT_NAME" -f "$SCRIPT_DIR/compose.yaml" "$@"
}

# ── 잠금과 중단 처리 ─────────────────────────────────────────────────────────

# PID는 재부팅 뒤 다른 프로그램이 다시 쓸 수 있어 시작 시각까지 비교합니다.
process_id() { printf '%s %s' "$1" "$(ps -o lstart= -p "$1" 2>/dev/null || true)"; }

lock() {
    local owner
    if ! mkdir "$STATE/lock" 2>/dev/null; then
        owner="$(cat "$STATE/lock/pid" 2>/dev/null || true)"
        if [ -z "$owner" ] || [ "$owner" = "$(process_id "${owner%% *}")" ]; then
            [ "$command" != auto ] || exit 0
            die "다른 배포가 진행 중입니다(PID ${owner:-확인 불가}). 아니라면 $STATE/lock 폴더를 지우세요."
        fi
        warn "중단된 배포의 잠금을 이어받습니다(PID ${owner%% *})."
    fi
    process_id "$$" > "$STATE/lock/pid"
    locked=1
}

on_exit() {
    local code=$?
    trap - EXIT INT TERM HUP
    # 앱을 바꾸기 전에 멈췄거나 도중에 중단된 배포도 기록에 남깁니다.
    if [ "$releasing" = 1 ]; then record_event aborted "$RELEASE_IMAGE"; fi
    if [ "$switching" = 1 ]; then
        warn "앱을 바꾸는 중에 중단됐습니다."
        recover || code=2
    fi
    # 배포를 시작했다가 실패한 이미지는 자동으로 다시 시도하지 않습니다. 확인·받기 실패(3)와 중단은 횟수로 제한합니다.
    if [ -n "$auto_digest" ]; then case "$code" in 1|2) skip_digest "$auto_digest" failed ;; esac; fi
    if [ "$locked" = 1 ]; then rm -f "$STATE/lock/pid"; rmdir "$STATE/lock" 2>/dev/null || true; fi
    exit "$code"
}
trap on_exit EXIT
trap 'exit 130' INT TERM HUP

# ── 상태 기록: "이미지<탭>그때의 스키마 버전<탭>커밋" 한 줄 ──────────────────

record_image() { [ -f "$STATE/$1" ] && cut -f1 "$STATE/$1" || true; }
record_schema() { [ -f "$STATE/$1" ] && cut -f2 "$STATE/$1" || true; }
record_commit() { [ -f "$STATE/$1" ] && cut -f3 "$STATE/$1" || true; }
image_commit() { docker image inspect --format '{{index .Config.Labels "org.opencontainers.image.revision"}}' "$1" 2>/dev/null || echo '?'; }

save_current() {
    local before
    before="$(record_image current)"
    if [ -n "$before" ] && [ "$before" != "$1" ]; then cp "$STATE/current" "$STATE/previous"; fi
    printf '%s\t%s\t%s\n' "$1" "$2" "$(image_commit "$1")" > "$STATE/current.tmp"
    mv "$STATE/current.tmp" "$STATE/current"
}

# 시각<탭>결과<탭>커밋<탭>digest. 비밀값과 앱 로그는 넣지 않습니다.
record_event() {
    printf '%s\t%s\t%s\t%s\n' "$(date +%Y-%m-%dT%H:%M:%S%z)" "$1" "$(image_commit "$2")" "${2#*@}" >> "$STATE/history.log"
}

# 자동 배포가 건너뛸 digest와 이유
skip_reason() { [ -f "$STATE/skipped" ] && awk -F'\t' -v digest="$1" '$1 == digest { print $2; exit }' "$STATE/skipped" || true; }
unskip_digest() {
    [ -f "$STATE/skipped" ] || return 0
    awk -F'\t' -v digest="$1" '$1 != digest' "$STATE/skipped" > "$STATE/skipped.tmp"
    mv "$STATE/skipped.tmp" "$STATE/skipped"
}
skip_digest() {
    unskip_digest "$1"
    printf '%s\t%s\n' "$1" "$2" >> "$STATE/skipped"
}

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
    prune_backups
    expire_backups
}

# 이 스크립트가 만든 이름의 파일만 셉니다. 오래 둘 백업은 이름을 바꾸거나 다른 곳으로 옮깁니다.
prune_backups() {
    local file names
    names="$(find "$BACKUPS" -maxdepth 1 -type f -name '*.dump' -exec basename {} \; | grep -E '^[0-9]{8}-[0-9]{6}-v[0-9]+\.dump$' | sort -r || true)"
    printf '%s\n' "$names" | tail -n "+$((BACKUP_KEEP + 1))" | while read -r file; do
        [ -n "$file" ] || continue
        rm -f "$BACKUPS/$file"
        log "오래된 백업을 지웠습니다: $file"
    done
}

# 이용자가 지운 정보가 백업에 계속 남지 않게 기한이 지난 파일을 지웁니다. 만들다 만 파일(.partial)도 포함합니다.
# 파일을 복사하면 수정 시각이 바뀌므로 이름에 적힌 시각으로 셉니다.
expire_backups() {
    local file cutoff
    cutoff="$(date -v"-${BACKUP_MAX_DAYS}d" +%Y%m%d-%H%M%S 2>/dev/null || date -d "$BACKUP_MAX_DAYS days ago" +%Y%m%d-%H%M%S)"
    find "$BACKUPS" -maxdepth 1 -type f -exec basename {} \; \
        | { grep -E '^[0-9]{8}-[0-9]{6}-v[0-9]+\.dump(\.partial)?$' || true; } | while read -r file; do
        [[ "${file:0:15}" < "$cutoff" ]] || continue
        rm -f "$BACKUPS/$file"
        log "${BACKUP_MAX_DAYS}일이 지난 백업을 지웠습니다: $file"
    done
}

# ── 이미지와 앱 ──────────────────────────────────────────────────────────────

# 태그가 가리키는 digest를 출력합니다. 1은 태그 없음, 2는 조회 실패입니다.
digest_of() {
    local result
    if result="$(docker buildx imagetools inspect --format '{{.Manifest.Digest}}' "$1" 2>&1)"; then
        [[ "$result" =~ ^sha256:[0-9a-f]{64}$ ]] || return 2
        echo "$result"
        return 0
    fi
    case "$result" in *': not found'*) return 1 ;; esac
    return 2
}

# 이 저장소의 develop에서 정해진 워크플로가 GitHub 러너로 만든 이미지인지 확인합니다. 둘째 인자(커밋)는 생략할 수 있습니다.
verify_origin() {
    local source=()
    [ -z "${2:-}" ] || source=(--source-digest "$2")
    command -v gh >/dev/null || die "gh 명령이 없어 이미지 출처를 확인할 수 없습니다." 3
    gh attestation verify "oci://$IMAGE_REPOSITORY@$1" --repo "$SOURCE_REPOSITORY" --signer-workflow "$SIGNER_WORKFLOW" \
        --source-ref "$SOURCE_REF" --deny-self-hosted-runners ${source[@]+"${source[@]}"} > "$STATE/verify.log" 2>&1 \
        || die "이미지 출처를 확인하지 못해 배포하지 않습니다. 로그: $STATE/verify.log" 3
}

# 출처를 확인한 digest만 받습니다. 태그는 바뀔 수 있으므로 digest를 찾는 데만 씁니다. 결과를 RELEASE_IMAGE에 둡니다.
fetch_image() {
    local digest commit='' architecture
    if [[ "$1" =~ ^[0-9a-f]{40}$ ]]; then
        commit="$1"
        digest="$(digest_of "$IMAGE_REPOSITORY:$1")" || die "이 커밋의 이미지를 찾지 못했습니다: $1" 3
    elif [[ "$1" =~ ^sha256:[0-9a-f]{64}$ ]]; then
        digest="$1"
    else
        die "40자리 커밋 SHA나 sha256:digest를 지정하세요."
    fi
    log "이미지 출처를 확인합니다: $digest"
    verify_origin "$digest" "$commit"
    RELEASE_IMAGE="$IMAGE_REPOSITORY@$digest"
    docker pull -q "$RELEASE_IMAGE" >/dev/null || die "이미지를 받지 못했습니다." 3
    [ -z "$commit" ] || [ "$(image_commit "$RELEASE_IMAGE")" = "$commit" ] || die "이미지에 적힌 커밋이 다릅니다."
    architecture="$(docker image inspect --format '{{.Architecture}}' "$RELEASE_IMAGE")"
    [ "$architecture" = "$(docker version --format '{{.Server.Arch}}')" ] || die "이 서버용 이미지가 아닙니다($architecture)."
    log "커밋: $(image_commit "$RELEASE_IMAGE")"
}

# 이미지를 만든 커밋의 배포 파일과 지금 실행 중인 파일이 같은지 봅니다.
same_deploy_files() {
    local file
    for file in compose.yaml deploy.sh app-defaults.env; do
        docker run --rm --network none --entrypoint cat "$RELEASE_IMAGE" "/app/deploy/$file" 2>/dev/null \
            | cmp -s - "$SCRIPT_DIR/$file" || return 1
    done
}

# 정상 응답은 바로 오고, DB가 멈추면 5초 뒤 503이거나 응답이 없습니다. 어느 쪽이든 실패이므로 3초만 기다립니다.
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
    releasing=0
    record_event failed "$1"
    # 같은 이미지를 자동 배포가 다시 올리지 않게 합니다. 고친 뒤에는 새 커밋이나 수동 배포로 올립니다.
    [ "$1" = "$(record_image current)" ] || skip_digest "${1#*@}" failed
    recover || exit 2
    exit 1
}

# ── 명령 ─────────────────────────────────────────────────────────────────────

cmd_deploy() {
    [ $# = 1 ] || die "사용법: deploy.sh deploy <커밋 SHA | sha256:digest>"
    fetch_image "$1"
    same_deploy_files || warn "이 커밋의 배포 파일(compose·스크립트·기본값)이 설치된 것과 다릅니다. 설치된 파일로 배포합니다."
    release
}

# RELEASE_IMAGE를 배포합니다.
release() {
    local before after
    releasing=1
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
    unskip_digest "${RELEASE_IMAGE#*@}"
    releasing=0
    record_event deployed "$RELEASE_IMAGE"
    log "배포 완료: http://127.0.0.1:$APP_PORT"
}

# develop에서 이미지가 있는 가장 최신 커밋을 찾습니다. 지금 배포된 커밋보다 새것이 없으면 빈 값입니다.
find_candidate() {
    local commits commit current code
    CANDIDATE='' CANDIDATE_DIGEST=''
    commits="$(gh api "repos/$SOURCE_REPOSITORY/commits?sha=${SOURCE_REF#refs/heads/}&per_page=50" --jq '.[].sha' 2>/dev/null)" \
        || die "develop 커밋을 조회하지 못했습니다." 3
    current="$(record_commit current)"
    for commit in $commits; do
        [ "$commit" != "$current" ] || return 0
        code=0
        CANDIDATE_DIGEST="$(digest_of "$IMAGE_REPOSITORY:$commit")" || code=$?
        case "$code" in
            0) CANDIDATE="$commit"; return 0 ;;
            1) ;; # 문서만 바뀌었거나 아직 검사 중인 커밋
            *) die "이미지 저장소를 조회하지 못했습니다." 3 ;;
        esac
    done
}

# 할 일이 없으면 아무것도 출력하지 않습니다.
cmd_auto() {
    local digest attempts=0
    [ $# = 0 ] || die "사용법: deploy.sh auto"
    docker version >/dev/null 2>&1 || die "Docker가 실행 중이 아닙니다." 3
    find_candidate
    digest="$CANDIDATE_DIGEST"
    if [ -z "$CANDIDATE" ] || [ -n "$(skip_reason "$digest")" ] \
        || [ "$(record_image current)" = "$IMAGE_REPOSITORY@$digest" ]; then
        return 0
    fi
    if [ -f "$STATE/attempts" ] && [ "$(cut -f1 "$STATE/attempts")" = "$digest" ]; then attempts="$(cut -f2 "$STATE/attempts")"; fi
    if [ "$attempts" -ge "$MAX_ATTEMPTS" ]; then
        skip_digest "$digest" "gave-up"
        warn "$MAX_ATTEMPTS번 시도해도 배포를 시작하지 못해 건너뜁니다: $CANDIDATE"
        return 0
    fi
    # 시작 전에 셉니다. 도중에 전원이 꺼져도 횟수가 남습니다.
    printf '%s\t%s\n' "$digest" "$((attempts + 1))" > "$STATE/attempts"
    auto_digest="$digest"
    log "새 이미지를 찾았습니다: $CANDIDATE"
    fetch_image "$CANDIDATE"
    if ! same_deploy_files; then
        skip_digest "${RELEASE_IMAGE#*@}" files-changed
        record_event waiting-for-install "$RELEASE_IMAGE"
        warn "배포 파일이 바뀐 커밋입니다. 저장소에서 deploy/install.sh를 실행하면 이어서 배포합니다."
        return 0
    fi
    # 조회한 뒤에 멈춤 요청이 왔을 수 있습니다.
    [ ! -f "$STATE/paused" ] || return 0
    release
}

cmd_pause() {
    printf '%s %s\n' "$(date +%Y-%m-%dT%H:%M:%S%z)" "$*" > "$STATE/paused"
    log "자동 배포를 멈췄습니다. 지금 앱은 그대로 실행됩니다."
    [ ! -d "$STATE/lock" ] || warn "진행 중인 배포가 있습니다. 끝난 뒤 deploy.sh status로 확인하세요."
}

cmd_resume() {
    rm -f "$STATE/paused"
    log "자동 배포를 다시 시작합니다."
}

cmd_rollback() {
    local image recorded actual from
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
    from="$(record_image current)"
    switch_app "$image"
    # 자동 배포가 방금 되돌린 이미지를 다시 올리지 않게 합니다. 더 새로운 커밋은 배포합니다.
    skip_digest "${from#*@}" rolled-back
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
    record_event restored "$image"
    if [ -z "$image" ]; then
        log "복원 완료. 실행할 앱 이미지 기록이 없어 앱은 켜지 않았습니다."
        return 0
    fi
    if ! start_app "$image"; then
        keep_app_log
        die "DB는 복원했지만 앱이 정상이 아닙니다. 이전 DB는 $kept 에 있습니다." 2
    fi
    if [ $# = 3 ]; then skip_digest "$(record_image current | sed 's/.*@//')" rolled-back; fi
    save_current "$image" "$(schema_version)"
    log "복원 완료: V$(record_schema current)"
}

cmd_tunnel() {
    case "$#:${1:-}" in
        1:up)
            require_private_file "$DEPLOY_HOME/tunnel.token"
            TUNNEL_TOKEN="$(tr -d '[:space:]' < "$DEPLOY_HOME/tunnel.token")"
            [ -n "$TUNNEL_TOKEN" ] || die "tunnel.token이 비어 있습니다."
            host_health || die "앱이 정상이 아니라 터널을 켜지 않습니다."
            export TUNNEL_TOKEN
            if ! compose up -d --no-deps --wait --wait-timeout 60 tunnel >/dev/null 2>&1; then
                compose stop tunnel >/dev/null 2>&1 || true
                die "터널이 연결되지 않아 멈췄습니다. docker logs ${PROJECT_NAME}-tunnel-1 을 확인하세요."
            fi
            log "터널을 켰습니다. 앱이 외부에 공개됩니다."
            ;;
        1:down)
            compose stop tunnel >/dev/null 2>&1 || die "터널을 멈추지 못했습니다."
            log "터널을 멈췄습니다."
            ;;
        *) die "사용법: deploy.sh tunnel up|down" ;;
    esac
}

cmd_status() {
    local kept
    echo "현재 이미지: $(record_commit current) $(record_image current) (V$(record_schema current))"
    echo "이전 이미지: $(record_commit previous) $(record_image previous) (V$(record_schema previous))"
    if [ -f "$STATE/paused" ]; then echo "자동 배포: 멈춤 ($(cat "$STATE/paused"))"; else echo "자동 배포: 멈추지 않음"; fi
    if [ -s "$STATE/skipped" ]; then echo "자동 배포가 건너뛰는 이미지:"; sed 's/^/  /' "$STATE/skipped"; fi
    if [ -f "$STATE/history.log" ]; then echo "최근 기록:"; tail -n 5 "$STATE/history.log" | sed 's/^/  /'; fi
    echo "백업: 최근 ${BACKUP_KEEP}개, 최대 ${BACKUP_MAX_DAYS}일 보관"
    # 복원하면서 이름을 바꿔 남긴 DB와 복원하다 실패한 DB입니다.
    if kept="$(db_psql postgres postgres -At -c \
        "SELECT datname FROM pg_database WHERE datname ~ '^${DB_NAME}_(before|restore)_' ORDER BY 1" < /dev/null 2>/dev/null)"; then
        if [ -n "$kept" ]; then
            echo "복원 뒤 남은 DB(회원 정보 포함, 이름의 날짜부터 30일 안에 직접 정리):"
            printf '%s\n' "$kept" | sed 's/^/  /'
        fi
    else
        echo "복원 뒤 남은 DB: DB가 실행 중이 아니라 확인하지 못했습니다."
    fi
    compose --profile tunnel ps -a
    if host_health; then echo "상태 확인: 정상"; else echo "상태 확인: 실패"; return 1; fi
}

command="${1:-}"
case "$command" in
    auto)
        shift
        prepare
        lock
        # 자동 배포를 멈춰도 백업의 보관 기한은 지킵니다.
        expire_backups
        [ ! -f "$STATE/paused" ] || exit 0
        cmd_auto "$@"
        ;;
    deploy|rollback|backup|restore|tunnel) shift; prepare; lock; "cmd_$command" "$@" ;;
    pause|resume) shift; prepare; "cmd_$command" "$@" ;;
    status) prepare; cmd_status ;;
    *) sed -n '3,11p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,3\}//'; exit 1 ;;
esac
