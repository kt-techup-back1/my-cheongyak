package kr.co.mycheongyak.common.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * DB에 연결하기 전에 접속 설정의 흔한 실수를 검사하고, 문제가 있으면 원인과 해결 방법을 알려 주며 시작을 멈춥니다.
 *
 * <p>Spring은 {@code ${DATABASE_URL}}에 넣을 값이 없어도 그 글자를 그대로 주소로 사용합니다. 그래서 검사가 없으면
 * 변수 누락, 프로필 미지정, 잘못된 주소 형식이 모두 {@code 'url' must start with "jdbc"} 한 가지 오류로 보입니다.
 * {@link BeanFactoryPostProcessor}는 DataSource를 포함한 Bean이 만들어지기 전에 실행됩니다.
 *
 * <p>설정값에는 비밀번호가 섞일 수 있으므로 안내 문구에는 변수 이름만 넣고 값은 넣지 않습니다.
 * {@code spring.datasource.*} 속성을 검사하므로, 접속 정보를 {@code JdbcConnectionDetails}(예: {@code @ServiceConnection})로
 * 주는 방식을 도입하면 이 검사도 함께 조정해야 합니다.
 */
@Component
class DatabaseSettingsCheck implements BeanFactoryPostProcessor, EnvironmentAware {
    private static final Pattern LOCAL_JDBC_URL = Pattern.compile(
            "jdbc:postgresql://(?:localhost|127\\.0\\.0\\.1|\\[::1\\])(?::[0-9]+)?/[^/?#]+(?:\\?.*)?");
    private Environment environment;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        var problems = problems(environment);
        if (!problems.isEmpty()) {
            throw new DatabaseSettingsException(List.of(environment.getActiveProfiles()), problems);
        }
    }

    static List<String> problems(Environment environment) {
        var problems = new ArrayList<String>();
        // Binder는 DataSource 설정과 같은 방식으로 값을 읽습니다(채우지 못한 ${...}는 글자 그대로 남음).
        var binder = Binder.get(environment);
        String url = binder.bind("spring.datasource.url", String.class).orElse("");
        String username = binder.bind("spring.datasource.username", String.class).orElse("");
        String password = binder.bind("spring.datasource.password", String.class).orElse("");

        boolean urlReadable = checkValue("DATABASE_URL", url, problems);
        boolean usernameReadable = checkValue("DATABASE_USERNAME", username, problems);
        checkValue("DATABASE_PASSWORD", password, problems);
        if (urlReadable) {
            checkUrl(url, problems);
            if (usernameReadable && url.contains(".pooler.supabase.com") && !username.contains(".")) {
                problems.add("Supabase pooler에 접속할 때 DATABASE_USERNAME은 '역할이름.PROJECT-REF' 형식이어야 합니다.");
            }
        }
        if (environment.acceptsProfiles(Profiles.of("local"))) {
            if (urlReadable) {
                checkLocalUrl("DATABASE_URL", url, problems);
            }
            // 두 설정은 기본 DataSource 주소와 별도로 실제 연결 대상을 바꿀 수 있습니다.
            for (String property : List.of("spring.datasource.hikari.jdbc-url", "spring.flyway.url")) {
                binder.bind(property, String.class).ifBound(value -> checkLocalUrl(property, value, problems));
            }
        }
        return problems;
    }

    private static void checkLocalUrl(String name, String url, List<String> problems) {
        if (!LOCAL_JDBC_URL.matcher(url).matches()) {
            problems.add("local 프로필에서는 " + name + "에 단일 루프백 PostgreSQL 주소만 사용할 수 있습니다. "
                    + "공용 DB는 shared-dev 프로필로 실행하세요.");
        }
    }

    private static boolean checkValue(String name, String value, List<String> problems) {
        if (value.isBlank() || value.startsWith("${") && value.endsWith("}")) {
            problems.add(name + " 값이 없습니다.");
        } else if (!value.equals(value.strip())) {
            problems.add(name + " 값의 앞뒤 공백을 지우세요.");
        } else if (isQuoted(value)) {
            problems.add(name + " 값을 감싼 따옴표를 빼세요.");
        } else if (value.contains("[YOUR-") || value.contains("[PROJECT-") || value.contains("[POOLER-")) {
            problems.add(name + "에 대괄호 자리표시자([...])가 남아 있습니다. 실제 값으로 바꾸세요.");
        } else {
            return true;
        }
        return false;
    }

    private static boolean isQuoted(String value) {
        return value.length() > 1 && (value.startsWith("\"") && value.endsWith("\"")
                || value.startsWith("'") && value.endsWith("'"));
    }

    private static void checkUrl(String url, List<String> problems) {
        if (url.startsWith("postgres://") || url.startsWith("postgresql://")) {
            problems.add("DATABASE_URL이 postgresql:// 형식(URI)입니다. jdbc:postgresql://호스트:포트/DB이름 형식으로 바꾸고, "
                    + "'계정:비밀번호@' 부분은 지운 뒤 DATABASE_USERNAME과 DATABASE_PASSWORD에 나눠 적으세요.");
        } else if (!url.startsWith("jdbc:")) {
            problems.add("DATABASE_URL은 jdbc:postgresql:// 로 시작해야 합니다.");
        } else if (url.split("\\?", 2)[0].contains("@")) {
            problems.add("DATABASE_URL 주소 안의 계정·비밀번호('...@')를 지우고 "
                    + "DATABASE_USERNAME과 DATABASE_PASSWORD에 적으세요.");
        } else if (url.contains(".pooler.supabase.com:6543") && !url.contains("prepareThreshold=0")) {
            problems.add("포트 6543은 Transaction pooler입니다. Session pooler(포트 5432) 주소를 사용하세요.");
        }
    }
}
