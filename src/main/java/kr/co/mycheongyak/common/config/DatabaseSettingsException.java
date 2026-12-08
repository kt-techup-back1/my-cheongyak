package kr.co.mycheongyak.common.config;

import java.util.List;

/** DB 접속 설정이 잘못되어 시작할 수 없는 상태입니다. 메시지에는 설정값을 담지 않습니다. */
class DatabaseSettingsException extends IllegalStateException {
    private final transient List<String> profiles;
    private final transient List<String> problems;

    DatabaseSettingsException(List<String> profiles, List<String> problems) {
        super("Invalid database settings: " + String.join(" ", problems));
        this.profiles = List.copyOf(profiles);
        this.problems = List.copyOf(problems);
    }

    List<String> profiles() {
        return profiles;
    }

    List<String> problems() {
        return problems;
    }
}
