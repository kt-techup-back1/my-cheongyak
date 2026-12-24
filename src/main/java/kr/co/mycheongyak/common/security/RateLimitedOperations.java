package kr.co.mycheongyak.common.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** OpenAPI에서 429가 선언된 operation만 제한 대상으로 등록합니다. */
@Component
final class RateLimitedOperations {
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete");
    private static final Set<String> AUTH = Set.of("login", "reissue", "logout", "completeKakaoLink");
    private static final Set<String> EMAIL = Set.of("requestPasswordReset", "requestEmailVerification");
    private static final Set<String> TOKEN = Set.of("confirmPasswordReset", "confirmEmailVerification");
    private static final Set<String> COMPUTE = Set.of("analyzeGuestEligibility", "summarizeEligibility", "analyzeScore",
            "estimateFinances", "listNearbyFacilities");
    private static final Set<String> EXTERNAL = Set.of("startKakaoLogin", "completeKakaoLogin", "getWalkingRoute");

    private final List<Operation> operations;

    RateLimitedOperations() throws IOException {
        var paths = PathPatternRequestMatcher.withDefaults();
        var all = new ArrayList<Operation>();
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            var contract = new YAMLMapper().readTree(input);
            for (var path : contract.path("paths").properties()) {
                for (var method : path.getValue().properties()) {
                    if (!METHODS.contains(method.getKey())) {
                        continue;
                    }
                    var definition = method.getValue();
                    String id = definition.path("operationId").asString();
                    if (!definition.path("responses").has("429")) {
                        throw new IllegalStateException("전체 제한에 필요한 429 응답이 없습니다: " + id);
                    }
                    String template = "/api/v1" + path.getKey();
                    HttpMethod verb = HttpMethod.valueOf(method.getKey().toUpperCase(java.util.Locale.ROOT));
                    all.add(new Operation(id, group(id, verb), paths.matcher(verb, template),
                            template.chars().filter(character -> character == '{').count()));
                    if (verb == HttpMethod.GET) {
                        all.add(new Operation(id, group(id, verb), paths.matcher(HttpMethod.HEAD, template),
                                template.chars().filter(character -> character == '{').count()));
                    }
                }
            }
        }
        operations = all.stream().sorted(Comparator.comparingLong(Operation::variables)).toList();
    }

    Optional<Operation> find(HttpServletRequest request) {
        return operations.stream().filter(operation -> operation.matcher().matches(request)).findFirst();
    }

    private static String group(String id, HttpMethod verb) {
        if (AUTH.contains(id)) {
            return "auth";
        }
        if (EMAIL.contains(id)) {
            return "email";
        }
        if (TOKEN.contains(id)) {
            return "token";
        }
        if (COMPUTE.contains(id)) {
            return "compute";
        }
        if (EXTERNAL.contains(id)) {
            return "external";
        }
        return switch (id) {
            case "signUp" -> "signup";
            case "requestAnnouncementSync" -> "admin";
            case "searchRecommendations" -> "recommendation";
            default -> verb == HttpMethod.GET ? "read" : "write";
        };
    }

    record Operation(String id, String group, RequestMatcher matcher, long variables) {
    }
}
