FROM eclipse-temurin:21-jdk-jammy@sha256:d8f38a1b0dd10ea48bfdd161614157d29ef6154ca86371446dcd54cadcda8faf AS build
WORKDIR /workspace
COPY . .
# 화면도 Gradle이 빌드합니다(gradle/frontend.gradle). 별도 npm 단계를 두지 않습니다.
RUN --mount=type=cache,target=/root/.gradle --mount=type=cache,target=/root/.npm ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c AS runtime
WORKDIR /app
# 배포 스크립트(deploy/deploy.sh)가 꺼내 씁니다. 앱과 같은 커밋의 마이그레이션·권한만 적용하도록 이미지에 함께 담습니다.
COPY src/main/resources/db/migration /app/db/migration
COPY scripts/prod/01-grants.sql /app/db/01-grants.sql
# 맥미니에 설치된 파일과 같은지 비교하는 데만 씁니다(docs/DEPLOYMENT.md).
COPY deploy/compose.yaml deploy/deploy.sh deploy/app-defaults.env /app/deploy/
COPY --from=build --chown=10001:10001 /workspace/build/libs/*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
