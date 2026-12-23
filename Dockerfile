FROM eclipse-temurin:21-jdk-jammy@sha256:d8f38a1b0dd10ea48bfdd161614157d29ef6154ca86371446dcd54cadcda8faf AS build
WORKDIR /workspace
COPY . .
# 화면도 Gradle이 빌드합니다(gradle/frontend.gradle). 별도 npm 단계를 두지 않습니다.
RUN --mount=type=cache,target=/root/.gradle --mount=type=cache,target=/root/.npm ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre-jammy@sha256:a1f290685211bdddc1bae17d9de360807e6e2c21db84111d9420416786905e9c AS runtime
WORKDIR /app
COPY --from=build --chown=10001:10001 /workspace/build/libs/*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
