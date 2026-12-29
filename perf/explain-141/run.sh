#!/usr/bin/env bash
# #141 공고 목록 실행 계획 측정. 임시 PostgreSQL 컨테이너를 만들고 끝나면 그 컨테이너만 지웁니다.
# 사용: ./perf/explain-141/run.sh [결과 디렉터리] (기본 .local/logs/explain-141)
# 운영 서버와 분리하려면 DOCKER_HOST로 별도 Docker 데몬을 지정합니다.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
OUT="${1:-${ROOT}/.local/logs/explain-141}"
NAME="mc-explain-141-$$"
IMAGE="postgres:17.12-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325"
mkdir -p "${OUT}"

# 자원 상한은 perf/k6/compose.yaml의 DB와 같습니다. 포트는 열지 않습니다.
docker run -d --name "${NAME}" --memory 512m --cpus 0.75 --shm-size 128m \
    -e POSTGRES_PASSWORD=perf-only-placeholder "${IMAGE}" >/dev/null
trap 'docker rm -f -v "${NAME}" >/dev/null' EXIT
# 초기화용 임시 서버는 TCP를 열지 않으므로 -h 127.0.0.1로 본 서버를 기다립니다.
for _ in $(seq 60); do
    docker exec "${NAME}" pg_isready -q -h 127.0.0.1 -U postgres && break
    sleep 1
done

sql() { docker exec -i "${NAME}" psql -q -v ON_ERROR_STOP=1 -U postgres "$@"; }

for count in 1200 100000; do
    sql -c "CREATE DATABASE explain_${count}"
    find "${ROOT}/src/main/resources/db/migration" -name 'V*.sql' | sort -V \
        | while read -r file; do sql -d "explain_${count}" < "${file}" >/dev/null; done
    # #212 seed.sql의 공고 생성 구간만 씁니다(지역·상태 분포와 고정 시드가 같음). 목록 쿼리는 공고 테이블만 읽습니다.
    { echo 'SET client_min_messages = warning;'; sed '/^-- 2) 단지 생성/,$d' "${ROOT}/perf/k6/seed.sql"; echo 'COMMIT;'; } \
        | sql -d "explain_${count}" -v notice_count="${count}" >/dev/null
    { echo "# 공고 ${count}건 · $(sql -d "explain_${count}" -Atc 'SHOW server_version')"
      sql -d "explain_${count}" < "${ROOT}/perf/explain-141/measure.sql"
    } | awk '{ sub(/[[:space:]]+$/, "") } /^$/ { n++; next } { for (; n > 0; n--) print ""; print }' \
        > "${OUT}/explain-${count}.txt"
    echo "[완료] ${OUT}/explain-${count}.txt"
done
