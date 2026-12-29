#!/usr/bin/env bash
# 완성된 이미지에 필요한 파일만 들어 있는지 확인합니다. CI와 로컬에서 같은 명령을 씁니다.
#   deploy/verify-image.sh <이미지>
# .dockerignore가 필요한 파일을 막아도 Gradle은 조용히 빼고 성공하므로(processResources) 결과물을 직접 봅니다.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
image="${1:?사용법: deploy/verify-image.sh <이미지>}"
fail() { echo "이미지 확인 실패: $1" >&2; exit 1; }

work="$(mktemp -d)"
container="$(docker create "$image")"
trap 'docker rm "$container" >/dev/null; rm -rf "$work"' EXIT
docker cp -q "$container:/app" "$work/app"
unzip -Z1 "$work/app/app.jar" > "$work/entries"

classes=BOOT-INF/classes
for file in contracts/openapi.yaml contracts/openapi-first-integration.yaml sample/munrae.sql sample/local-samples.sql \
    frontend/index.html application.yml; do
    grep -qxF "$classes/$file" "$work/entries" || fail "JAR에 $file 이 없습니다."
done
# 이미지 안의 계약과 마이그레이션·권한 SQL은 저장소 원본과 같아야 합니다.
for file in openapi.yaml openapi-first-integration.yaml; do
    unzip -p "$work/app/app.jar" "$classes/contracts/$file" | cmp -s - "산출물/02_설계문서/$file" || fail "$file 내용이 원본과 다릅니다."
done
diff -r "$work/app/db/migration" src/main/resources/db/migration >/dev/null || fail "마이그레이션이 저장소와 다릅니다."
cmp -s "$work/app/db/01-grants.sql" scripts/prod/01-grants.sql || fail "01-grants.sql이 저장소와 다릅니다."
for file in compose.yaml deploy.sh app-defaults.env; do
    cmp -s "$work/app/deploy/$file" "deploy/$file" || fail "deploy/$file 이 저장소와 다릅니다."
done
find src/main/resources/db/migration -type f -exec basename {} \; | while read -r file; do
    grep -qxF "$classes/db/migration/$file" "$work/entries" || fail "JAR에 $file 이 없습니다."
done

if grep -iE '(^|/)\.env|\.(pem|key|p12|jks)$|application-(local|secret)\.' "$work/entries"; then
    fail "JAR에 비밀값 파일로 보이는 이름이 있습니다."
fi
# 배포할 때 쓰는 Flyway와 앱에 든 Flyway의 버전이 다르면 이력 검사 결과가 달라질 수 있습니다.
flyway="$(sed -n 's/^    image: flyway\/flyway:\([0-9.]*\)-alpine@.*/\1/p' deploy/compose.yaml)"
grep -qxF "BOOT-INF/lib/flyway-core-$flyway.jar" "$work/entries" || fail "deploy/compose.yaml의 Flyway($flyway)가 앱과 다릅니다."
[ "$(docker image inspect --format '{{.Config.User}}' "$image")" = 10001:10001 ] || fail "일반 사용자로 실행하지 않습니다."
echo "이미지 확인 통과: $(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$image"), JAR 항목 $(wc -l < "$work/entries" | tr -d ' ')개"
