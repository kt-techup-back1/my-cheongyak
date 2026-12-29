# 배포 절차 시험용 대역 이미지(deploy/test-deploy.sh). 앱 대신 앱 계정으로 DB를 조회해 상태를 답합니다.
# 마이그레이션과 권한 SQL은 실제 앱 이미지의 것을 그대로 씁니다.
ARG APP_IMAGE
FROM ${APP_IMAGE} AS app

FROM postgres:17.12-alpine@sha256:84962f84a57fd2e6333de040999ad81cb6497e10bbf428579955fec06c5db325 AS postgres

# 파일만 옮깁니다. postgres 이미지의 VOLUME 선언을 물려받으면 시험할 때마다 이름 없는 볼륨이 남습니다.
FROM scratch
COPY --from=postgres / /
ARG MODE
ARG EXTRA_SQL=""
ARG EXTRA_GRANT=""
ARG CHANGE_FILES=""
COPY --from=app /app/db /app/db
COPY --from=app /app/deploy /app/deploy
COPY health.sh /health.sh
# EXTRA_SQL이 있으면 다음 번호의 마이그레이션을 더합니다. EXTRA_GRANT는 그 테이블을 권한 목록에 넣습니다.
RUN if [ -n "$EXTRA_SQL" ]; then \
        next=$(($(ls /app/db/migration | sed 's/^V\([0-9]*\)__.*/\1/' | sort -n | tail -n 1) + 1)); \
        echo "$EXTRA_SQL" > "/app/db/migration/V${next}__deploy_test.sql"; \
    fi; \
    if [ -n "$EXTRA_GRANT" ]; then \
        sed -i "s/^INSERT INTO app_grant VALUES$/&\n    ('$EXTRA_GRANT', 'SELECT'),/" /app/db/01-grants.sql; \
    fi; \
    if [ -n "$CHANGE_FILES" ]; then echo '# changed' >> /app/deploy/compose.yaml; fi
ENV MODE=${MODE}
STOPSIGNAL SIGKILL
USER 10001:10001
ENTRYPOINT ["/health.sh"]
