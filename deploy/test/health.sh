#!/bin/sh
# MODE: ok(DB를 조회해 UP) · exit(바로 종료) · down(응답은 하지만 DOWN)
if [ "$1" != answer ]; then
    [ "$MODE" = exit ] && { echo "시험: 뜨지 않는 이미지"; exit 1; }
    exec nc -lk -p 8080 -e /health.sh answer
fi
while read -r line && [ "$line" != "$(printf '\r')" ]; do :; done
status=DOWN code='503 Service Unavailable'
if [ "$MODE" = ok ] && PGPASSWORD="$DATABASE_PASSWORD" psql -X -qAt -U "$DATABASE_USERNAME" -d "${DATABASE_URL#jdbc:}" \
    -c 'SELECT count(*) FROM announcement' >/dev/null 2>&1; then
    status=UP code='200 OK'
fi
body="{\"status\":\"$status\"}"
printf 'HTTP/1.1 %s\r\nContent-Type: application/json\r\nContent-Length: %s\r\nConnection: close\r\n\r\n%s' "$code" "${#body}" "$body"
