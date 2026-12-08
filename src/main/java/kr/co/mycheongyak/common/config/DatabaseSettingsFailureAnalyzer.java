package kr.co.mycheongyak.common.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * 설정 오류를 긴 스택 추적 대신 Spring Boot의 "APPLICATION FAILED TO START" 안내(원인·해결 방법)로 보여 줍니다.
 * {@code META-INF/spring.factories}에 등록해야 동작합니다.
 */
class DatabaseSettingsFailureAnalyzer extends AbstractFailureAnalyzer<DatabaseSettingsException> {
    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, DatabaseSettingsException cause) {
        String profiles = cause.profiles().isEmpty() ? "(지정 없음)" : String.join(", ", cause.profiles());
        String description = "DB 접속 설정이 잘못되었습니다. 활성 프로필: " + profiles + "\n\n  - "
                + String.join("\n  - ", cause.problems());
        String action = """
                1. 내 PC의 Docker DB로 개발한다면 local 프로필로 실행하세요(환경변수가 필요 없습니다).
                     터미널:   .\\gradlew.bat bootRun   (macOS·Linux·WSL: ./gradlew bootRun)
                     IntelliJ: 실행 구성 'MyCheongyak (local)'
                2. 팀 공용 Supabase를 쓴다면 .env.example을 .env.shared-dev로 복사해 값을 채우고 shared-dev 프로필로 실행하세요.
                자세한 절차와 오류별 해결 방법: docs/LOCAL_SETUP.md""";
        return new FailureAnalysis(description, action, cause);
    }
}
