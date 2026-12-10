package kr.co.mycheongyak.common.dev;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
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
 * API 명세의 원본은 {@code 산출물/02_설계문서/openapi-first-integration.yaml}입니다(Contract-First:
 * 계약 문서를 먼저 확정하고 코드가 따라감). 빌드할 때 {@code build.gradle}의 {@code processResources}가 이 파일을
 * {@code contracts/} 폴더로 복사하고, 이 클래스가 그것을 읽어 Swagger에 보여 줍니다.
 * 코드에서 명세를 자동 생성하지 않고 승인된 원본을 그대로 쓰므로 "문서와 코드가 다른" 문제를 줄입니다.
 *
 * <h2>환경별로 명세가 어떻게 달라지나요?</h2>
 * <ul>
 *   <li>개발 환경: 아직 구현되지 않은 6개 API에 "현재는 501을 반환한다"는 응답을 덧붙여 보여 줍니다.</li>
 *   <li>demo(시연): 미구현 API를 명세에서 아예 지워, 발표 화면에 완성된 상세 조회만 보이게 합니다.</li>
 *   <li>프로필 없음(운영 기본값): {@code @Profile} 때문에 이 Controller 자체가 만들어지지 않습니다.</li>
 * </ul>
 * 미구현 API 목록은 명세의 {@code x-scaffolding-contract.notImplemented.operationIds}에 적혀 있습니다.
 * 기능을 완성하면 그 목록에서 operationId를 빼야 Swagger의 501 표시가 사라집니다.
 *
 * <p>{@code @Profile}: 지정한 프로필 식이 참일 때만 Spring이 이 Bean을 만듭니다.
 * 이 경로들은 {@code ApiSecurity}에도 "documentation" 그룹으로 등록돼 있어야 실제로 열립니다.
 */
@RestController
@Profile(ScaffoldingProfiles.DOCUMENTATION)
class DevelopmentDocsController {
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete");
    private final JsonNode contract;

    /**
     * 시작할 때 한 번만 명세 파일을 읽어 환경에 맞게 가공해 둡니다(요청마다 파일을 읽지 않음).
     * {@code Environment}는 Spring이 생성자 주입으로 넘겨 주는 "현재 설정·프로필 조회 도구"입니다.
     */
    DevelopmentDocsController(Environment environment) throws IOException {
        var resource = new ClassPathResource("contracts/openapi-first-integration.yaml");
        try (var input = resource.getInputStream()) {
            var document = (ObjectNode) new YAMLMapper().readTree(input);
            contract = scaffold(document, environment.matchesProfiles("demo"));
        }
    }

    /**
     * 명세 문서를 환경에 맞게 고칩니다. 테스트({@code DevelopmentDocsControllerTest})에서 직접 호출할 수 있도록
     * 정적 메서드로 분리했습니다.
     *
     * <ol>
     *   <li>확장 필드에서 미구현 operationId 목록과 501 응답 정의를 읽습니다.</li>
     *   <li>모든 경로의 get/post/put/delete를 돌며 목록에 있는 operation을 찾습니다.</li>
     *   <li>demo면 그 operation을 삭제하고, 아니면 응답 목록에 501을 추가합니다.</li>
     *   <li>operation이 하나도 남지 않은 경로는 경로째 지웁니다.</li>
     *   <li>demo면 내부용 확장 필드도 지워 시연 명세를 깔끔하게 만듭니다.</li>
     * </ol>
     *
     * @param document 읽어 들인 OpenAPI 문서(이 메서드가 직접 수정합니다)
     * @param demo 시연 프로필 여부
     * @return 가공된 같은 문서
     */
    static JsonNode scaffold(ObjectNode document, boolean demo) {
        JsonNode config = document.path("x-scaffolding-contract").path("notImplemented");
        String responseStatus = Integer.toString(config.path("statusCode").asInt());
        var listed = new HashSet<String>();
        config.path("operationIds").forEach(operation -> listed.add(operation.asString()));
        var paths = (ObjectNode) document.path("paths");
        // 반복 중에 paths에서 항목을 지울 수 있으므로, 키 목록을 새 ArrayList로 복사한 뒤 순회합니다.
        for (String path : new ArrayList<>(paths.propertyNames())) {
            if (demo && !path.equals("/announcements/{announcementId}")) {
                paths.remove(path);
                continue;
            }
            var operations = (ObjectNode) paths.path(path);
            for (String method : METHODS) {
                if (operations.get(method) instanceof ObjectNode operation
                        && listed.contains(operation.path("operationId").asString())) {
                    if (demo) {
                        operations.remove(method);
                    } else {
                        ((ObjectNode) operation.path("responses")).set(responseStatus, config.path("response"));
                    }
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
