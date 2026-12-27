package kr.co.mycheongyak.common.dev;

import kr.co.mycheongyak.common.integration.DemoMailProfile;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * Swagger UI가 읽을 API 명세({@code /dev/openapi})와 개발용 API 검증 화면({@code /dev/verify})을 제공합니다.
 *
 * <h2>왜 필요한가요?</h2>
 * 개발 명세는 {@code openapi.yaml}, demo 명세는 {@code openapi-first-integration.yaml}을 사용합니다(Contract-First:
 * 계약 문서를 먼저 확정하고 코드가 따라감). 빌드할 때 {@code build.gradle}의 {@code processResources}가 이 파일을
 * {@code contracts/} 폴더로 복사하고, 이 클래스가 그것을 읽어 Swagger에 보여 줍니다.
 * 코드에서 명세를 자동 생성하지 않고 승인된 원본을 그대로 쓰므로 "문서와 코드가 다른" 문제를 줄입니다.
 *
 * <h2>환경별로 명세가 어떻게 달라지나요?</h2>
 * <ul>
 *   <li>개발 환경: 아직 구현되지 않은 API(목록 {@code notImplemented.operationIds})에 "현재는 501을 반환한다"는 응답을 덧붙여
 *       보여 줍니다.</li>
 *   <li>demo(시연): 승인 목록({@code demo.operationIds})에 있는 operation만 남기고 모두 지웁니다. 구현 완료 여부와 시연 승인
 *       여부를 따로 관리하므로, 구현이 끝난 API도 목록에 넣기 전에는 시연 화면에 나오지 않습니다.
 *       가입·로그인·재발급·로그아웃은 {@code SIGN_IN_ENABLED}로 열려 있을 때만 전체 계약에서 가져와 더합니다.</li>
 *   <li>프로필 없음(운영 기본값): {@code @Profile} 때문에 이 Controller 자체가 만들어지지 않습니다.</li>
 * </ul>
 * 미구현 API 목록은 명세의 {@code x-scaffolding-contract.notImplemented.operationIds}에 적혀 있습니다.
 * 기능을 완성하면 그 목록에서 operationId를 빼야 Swagger의 501 표시가 사라집니다. 시연에 보여 줄 API는
 * {@code x-scaffolding-contract.demo.operationIds}에 더하며, {@code ApiSecurity}가 demo에서 그 경로를 실제로 열어 두어야 합니다
 * ({@code ScaffoldingProfileIntegrationTest}가 문서와 실제 접근 범위의 일치를 검사합니다).
 *
 * <p>{@code @Profile}: 지정한 프로필 식이 참일 때만 Spring이 이 Bean을 만듭니다.
 * 이 경로들은 {@code ApiSecurity}에도 "documentation" 그룹으로 등록돼 있어야 실제로 열립니다.
 */
@RestController
@Profile(ScaffoldingProfiles.DOCUMENTATION)
class DevelopmentDocsController {
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete");
    /** {@code my-cheongyak.auth.sign-in-enabled}가 여는 API. {@code ApiSecurity}의 signIn 경로와 같아야 합니다. */
    private static final Set<String> SIGN_IN = Set.of("signUp", "login", "reissue", "logout");
    private static final Set<String> NOTIFICATIONS = Set.of("listMyNotifications", "markMyNotificationRead",
            "getMyNotificationSettings", "replaceMyNotificationSettings");
    /** 설정과 관계없이 목록과 함께 열리지만 첫 통합 계약에는 없는 API입니다(#419). */
    private static final Set<String> PUBLIC_READS = Set.of("getAnnouncementMapSummary");
    private final JsonNode contract;

    /**
     * 시작할 때 한 번만 명세 파일을 읽어 환경에 맞게 가공해 둡니다(요청마다 파일을 읽지 않음).
     * {@code Environment}는 Spring이 생성자 주입으로 넘겨 주는 "현재 설정·프로필 조회 도구"입니다.
     */
    DevelopmentDocsController(Environment environment) throws IOException {
        boolean demo = environment.matchesProfiles("demo");
        var document = read(demo ? "contracts/openapi-first-integration.yaml" : "contracts/openapi.yaml");
        contract = scaffold(document, demo);
        // ApiSecurity가 API를 여는 조건과 같은 설정을 봅니다. 문서와 실제 접근 범위를 맞추기 위해서입니다.
        if (demo) {
            var full = read("contracts/openapi.yaml");
            addImplementedOperations(document, full, PUBLIC_READS);
            if (environment.getProperty("my-cheongyak.guest.api-enabled", Boolean.class, false)) {
                addApprovedOperations(document, full);
            }
            if (environment.getProperty("my-cheongyak.auth.sign-in-enabled", Boolean.class, false)) {
                addSignInOperations(document, full);
            }
            if (DemoMailProfile.isActive(environment)
                    && environment.getProperty("my-cheongyak.alerts.api-enabled", Boolean.class, false)) {
                addImplementedOperations(document, full, NOTIFICATIONS);
            }
        }
    }

    private static ObjectNode read(String path) throws IOException {
        try (var input = new ClassPathResource(path).getInputStream()) {
            return (ObjectNode) new YAMLMapper().readTree(input);
        }
    }

    /**
     * 명세 문서를 환경에 맞게 고칩니다. 테스트({@code DevelopmentDocsControllerTest})에서 직접 호출할 수 있도록
     * 정적 메서드로 분리했습니다.
     *
     * <ol>
     *   <li>확장 필드에서 미구현 operationId 목록, 501 응답 정의, demo 승인 목록을 읽습니다. 승인 목록에 계약에 없는
     *       operationId나 미구현 API가 있으면 환경과 무관하게 {@link IllegalStateException}으로 막습니다.</li>
     *   <li>모든 경로의 get/post/put/delete를 operationId 기준으로 돌며,</li>
     *   <li>demo면 승인 목록에 없는 operation을 삭제하고, 아니면 미구현 목록의 operation에 501 응답을 추가합니다.
     *       같은 경로의 메서드는 따로 판단하므로 경로 문자열은 보지 않습니다.</li>
     *   <li>operation이 하나도 남지 않은 경로는 경로째 지웁니다.</li>
     *   <li>demo면 내부용 확장 필드도 지워 시연 명세를 깔끔하게 만듭니다.</li>
     * </ol>
     *
     * @param document 읽어 들인 OpenAPI 문서(이 메서드가 직접 수정합니다)
     * @param demo 시연 프로필 여부
     * @return 가공된 같은 문서
     * @throws IllegalStateException demo 승인 목록에 계약에 없는 operationId나 미구현 API가 있을 때
     */
    static JsonNode scaffold(ObjectNode document, boolean demo) {
        JsonNode config = document.path("x-scaffolding-contract").path("notImplemented");
        String responseStatus = Integer.toString(config.path("statusCode").asInt());
        var listed = operationIds(config);
        var approved = approvedForDemo(document, listed);
        var paths = (ObjectNode) document.path("paths");
        // 반복 중에 paths에서 항목을 지울 수 있으므로, 키 목록을 새 ArrayList로 복사한 뒤 순회합니다.
        for (String path : new ArrayList<>(paths.propertyNames())) {
            var operations = (ObjectNode) paths.path(path);
            for (String method : METHODS) {
                if (!(operations.get(method) instanceof ObjectNode operation)) {
                    continue;
                }
                String id = operation.path("operationId").asString();
                if (demo) {
                    if (!approved.contains(id)) {
                        operations.remove(method);
                    }
                } else if (listed.contains(id)) {
                    ((ObjectNode) operation.path("responses")).set(responseStatus, config.path("response"));
                }
            }
            if (METHODS.stream().noneMatch(operations::has)) {
                paths.remove(path);
            }
        }
        if (demo) {
            document.remove("x-scaffolding-contract");
        }
        return document;
    }

    /**
     * demo 승인 목록을 읽어 검증합니다. 목록이 없으면 빈 집합이라 시연 문서에는 아무것도 남지 않습니다(누락이 노출로 이어지지 않음).
     * 계약에 없는 operationId(오타·삭제된 API)와 미구현 API는 실제로 열려 있지 않거나 501을 돌려주는 API를 시연 화면에
     * 보이게 만들므로 허용하지 않습니다.
     */
    private static Set<String> approvedForDemo(ObjectNode document, Set<String> notImplemented) {
        var approved = operationIds(document.path("x-scaffolding-contract").path("demo"));
        var known = new HashSet<String>();
        document.path("paths").forEach(item -> METHODS.forEach(method -> {
            if (item.path(method).has("operationId")) {
                known.add(item.path(method).path("operationId").asString());
            }
        }));
        for (String id : approved) {
            if (!known.contains(id)) {
                throw new IllegalStateException("demo.operationIds에 계약에 없는 operationId가 있습니다: " + id);
            }
            if (notImplemented.contains(id)) {
                throw new IllegalStateException("미구현 API는 demo.operationIds에 넣을 수 없습니다: " + id);
            }
        }
        return approved;
    }

    /** 전체 계약의 승인 목록 중 첫 통합 계약에 없는 API(추천·분석·시설)를 시연 문서에 더합니다(#378). */
    static void addApprovedOperations(ObjectNode document, ObjectNode full) {
        var ids = approvedForDemo(full, operationIds(full.path("x-scaffolding-contract").path("notImplemented")));
        document.path("paths").forEach(path -> path.forEach(operation ->
                ids.remove(operation.path("operationId").asString(""))));
        addOperations(document, full, ids);
    }

    /**
     * 가입·로그인 API는 전체 계약에만 있으므로, 시연 문서에 해당 operation과 그것이 참조하는 정의를 옮깁니다.
     * 전체 계약에서 미구현(501)으로 표시된 API는 넣지 않습니다.
     */
    static void addSignInOperations(ObjectNode document, ObjectNode full) {
        addImplementedOperations(document, full, SIGN_IN);
    }

    private static void addImplementedOperations(ObjectNode document, ObjectNode full, Set<String> enabled) {
        var ids = new HashSet<>(enabled);
        ids.removeAll(operationIds(full.path("x-scaffolding-contract").path("notImplemented")));
        addOperations(document, full, ids);
    }

    private static void addOperations(ObjectNode document, ObjectNode full, Set<String> ids) {
        full.path("paths").properties().forEach(path -> METHODS.forEach(method -> {
            JsonNode operation = path.getValue().path(method);
            if (ids.contains(operation.path("operationId").asString(""))) {
                document.withObject("/paths").withObjectProperty(path.getKey()).set(method, operation);
                copyReferences(operation, document, full);
            }
        }));
        document.withObject("/components").set("securitySchemes", full.at("/components/securitySchemes"));
    }

    /**
     * {@code $ref}가 가리키는 정의를 따라가며 옮깁니다. 이름이 같고 내용이 다르면 전체 계약의 정의를 씁니다.
     * 첫 통합 계약의 {@code SupplyType}에는 추천이 돌려주는 {@code RENTAL}이 없기 때문입니다.
     */
    private static void copyReferences(JsonNode node, ObjectNode document, ObjectNode full) {
        for (String reference : node.findValuesAsString("$ref")) {
            var target = JsonPointer.compile(reference.substring(1));
            JsonNode definition = full.at(target);
            if (!definition.equals(document.at(target))) {
                document.withObject(target.head()).set(target.last().getMatchingProperty(), definition);
                copyReferences(definition, document, full);
            }
        }
    }

    /** {@code operationIds} 배열을 집합으로 읽습니다. 배열이 없으면 빈 집합입니다. */
    private static Set<String> operationIds(JsonNode section) {
        var ids = new HashSet<String>();
        section.path("operationIds").forEach(operation -> ids.add(operation.asString()));
        return ids;
    }

    /** Swagger UI가 불러가는 명세(JSON). {@code application.yml}의 {@code springdoc.swagger-ui.url}이 이 주소를 가리킵니다. */
    @GetMapping(value = "/dev/openapi", produces = "application/json")
    JsonNode openApi() {
        return contract;
    }

    /** API 검증 화면(HTML). 같은 출처에서 실제 API를 호출하고, 쿠키·개인정보는 화면에 표시하지 않습니다. */
    @GetMapping(value = "/dev/verify", produces = "text/html;charset=UTF-8")
    Resource page() {
        return new ClassPathResource("dev/verify.html");
    }

    @GetMapping(value = "/dev/verify.js", produces = "text/javascript;charset=UTF-8")
    Resource script() {
        return new ClassPathResource("dev/verify.js");
    }

    @GetMapping(value = "/dev/verify.css", produces = "text/css;charset=UTF-8")
    Resource stylesheet() {
        return new ClassPathResource("dev/verify.css");
    }
}
