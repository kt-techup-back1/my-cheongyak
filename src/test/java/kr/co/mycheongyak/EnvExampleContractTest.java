package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code application.yml}이 요구하는 환경변수와 {@code .env.example}이 안내하는 이름이 같은지 검사합니다.
 * 설정에 변수를 추가하고 예시 파일을 빠뜨리면 다른 팀원의 PC에서만 실행이 실패하므로 여기서 먼저 막습니다.
 */
class EnvExampleContractTest {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Z][A-Z0-9_]*)");
    private static final Pattern ASSIGNMENT = Pattern.compile("(?m)^([A-Z][A-Z0-9_]*)=");

    /** 설정에 환경변수를 추가하고 .env.example을 빠뜨리면 실패합니다. 다른 팀원 PC에서만 실행이 안 되는 문제를 막습니다. */
    @Test
    void envExampleListsExactlyTheVariablesTheApplicationReads() throws IOException {
        assertThat(names(ASSIGNMENT, ".env.example"))
                .isEqualTo(names(PLACEHOLDER, "src/main/resources/application.yml"));
    }

    /** .env.example에 실제 DB 비밀값이 들어가 커밋되는 것을 막습니다. */
    @Test
    void envExampleCarriesNoDatabaseSecrets() throws IOException {
        assertThat(Files.readString(Path.of(".env.example"), StandardCharsets.UTF_8).lines())
                .contains("DATABASE_URL=", "DATABASE_USERNAME=", "DATABASE_PASSWORD=");
    }

    private static Set<String> names(Pattern pattern, String file) throws IOException {
        var matcher = pattern.matcher(Files.readString(Path.of(file), StandardCharsets.UTF_8));
        var names = new TreeSet<String>();
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }
}
