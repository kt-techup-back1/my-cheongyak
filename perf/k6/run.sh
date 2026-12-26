#!/usr/bin/env bash
# 이슈 #212 k6 부하 테스트 격리 실행 스크립트.
# colima-ci VM에서만 컨테이너를 올리고, 공개 서버(colima / 127.0.0.1:24180)에는 부하를 주지 않습니다.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
COMPOSE_FILE="${SCRIPT_DIR}/compose.yaml"

# DOCKER_CONTEXT는 셸의 DOCKER_HOST에 의해 무시되므로 DOCKER_HOST를 colima-ci 소켓으로 고정합니다.
export DOCKER_HOST="${PERF_DOCKER_HOST:-unix:///Users/wxxk/.colima/ci/docker.sock}"
PERF_APP_PORT="${PERF_APP_PORT:-24280}"
BASE_URL="http://127.0.0.1:${PERF_APP_PORT}"
K6_BIN="${K6_BIN:-/opt/homebrew/bin/k6}"

if [[ "${PERF_APP_PORT}" == "24180" ]]; then
  echo "[오류] 공개 서비스 포트(24180)는 사용할 수 없습니다." >&2
  exit 1
fi

verify_colima_ci() {
  local name
  name="$(docker info --format '{{.Name}}')"
  if [[ "${name}" != "colima-ci" ]]; then
    echo "[오류] Docker 데몬이 colima-ci가 아닙니다: ${name} (DOCKER_HOST=${DOCKER_HOST})" >&2
    exit 1
  fi
}

check_public_health() {
  local code
  code="$(curl -sS -o /dev/null -w '%{http_code}' http://127.0.0.1:24180/actuator/health || echo '000')"
  echo "[공개 서비스 상태] http://127.0.0.1:24180/actuator/health -> HTTP ${code}"
}

check_runners() {
  echo "[colima-ci 컨테이너 상태]"
  docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}'
}

compose() {
  PERF_APP_PORT="${PERF_APP_PORT}" docker compose -f "${COMPOSE_FILE}" "$@"
}

cmd_up() {
  verify_colima_ci
  compose up -d --build --wait
  echo "[준비 완료] ${BASE_URL}/actuator/health -> $(curl -sS "${BASE_URL}/actuator/health")"
}

cmd_seed() {
  local count="${1:-1200}"
  verify_colima_ci
  echo "[합성 데이터 적재] ${count}건 생성 중..."
  compose exec -T db psql -U mycheongyak -d mycheongyak -v notice_count="${count}" < "${SCRIPT_DIR}/seed.sql"
}

cmd_reset_stats() {
  verify_colima_ci
  compose exec -T db psql -U mycheongyak -d mycheongyak -c "SELECT pg_stat_statements_reset();"
}

cmd_slow_queries() {
  verify_colima_ci
  compose exec -T db psql -U mycheongyak -d mycheongyak -c "
    SELECT calls,
           round(total_exec_time::numeric, 1) AS total_ms,
           round(mean_exec_time::numeric, 2) AS mean_ms,
           round(max_exec_time::numeric, 2) AS max_ms,
           rows,
           left(regexp_replace(query, '\s+', ' ', 'g'), 140) AS query
    FROM pg_stat_statements
    WHERE query NOT LIKE '%pg_stat_statements%'
    ORDER BY total_exec_time DESC
    LIMIT 15;
  "
}

cmd_smoke() {
  BASE_URL="${BASE_URL}" "${K6_BIN}" run "${SCRIPT_DIR}/smoke.js"
}

cmd_read() {
  local vus="${1:-20}"
  local duration="${2:-60s}"
  local summary="${3:-}"
  BASE_URL="${BASE_URL}" VUS="${vus}" DURATION="${duration}" SUMMARY_PATH="${summary}" \
    "${K6_BIN}" run "${SCRIPT_DIR}/read-load.js"
}

cmd_recommend() {
  local vus="${1:-3}"
  local duration="${2:-60s}"
  local mode="${3:-mixed}"
  local summary="${4:-}"
  BASE_URL="${BASE_URL}" VUS="${vus}" DURATION="${duration}" QUERY_MODE="${mode}" SUMMARY_PATH="${summary}" \
    "${K6_BIN}" run "${SCRIPT_DIR}/recommend-load.js"
}

cmd_down() {
  verify_colima_ci
  compose down -v --remove-orphans
}

case "${1:-help}" in
  up)          cmd_up ;;
  seed)        cmd_seed "${2:-1200}" ;;
  reset-stats) cmd_reset_stats ;;
  slow-queries) cmd_slow_queries ;;
  smoke)       cmd_smoke ;;
  read)        cmd_read "${2:-20}" "${3:-60s}" "${4:-}" ;;
  recommend)   cmd_recommend "${2:-3}" "${3:-60s}" "${4:-mixed}" "${5:-}" ;;
  stats)       verify_colima_ci && check_runners ;;
  health)      check_public_health ;;
  down)        cmd_down ;;
  *)
    cat <<'USAGE'
사용법: perf/k6/run.sh <명령> [인자...]
  up                                  colima-ci에 격리 DB·앱 빌드 및 기동
  seed [건수]                          고정 시드 합성 데이터 적재 (기본 1200)
  smoke                               짧은 smoke 검증 (목록·상세·맞춤검색·501 확인)
  read [VUS] [DURATION] [SUMMARY]     공고 목록·상세 혼합 부하 측정
  recommend [VUS] [DURATION] [MODE] [SUMMARY]  맞춤 검색 부하 측정 (429/5xx 분리 집계)
  reset-stats                         pg_stat_statements 초기화
  slow-queries                        상위 느린 쿼리 조회
  stats                               colima-ci 컨테이너 CPU/메모리 확인
  health                              공개 서비스(127.0.0.1:24180) 정상 여부 확인
  down                                mc-perf-212 컨테이너·볼륨·네트워크 정리
USAGE
    ;;
esac
