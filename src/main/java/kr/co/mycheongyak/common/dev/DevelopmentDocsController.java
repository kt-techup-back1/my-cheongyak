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

@RestController
@Profile("local | shared-dev | development | test | demo")
class DevelopmentDocsController {
    private static final Set<String> METHODS = Set.of("get", "post", "put", "delete");
    private final JsonNode contract;

    DevelopmentDocsController(Environment environment) throws IOException {
        var resource = new ClassPathResource("contracts/openapi-first-integration.yaml");
        try (var input = resource.getInputStream()) {
            var document = (ObjectNode) new YAMLMapper().readTree(input);
            contract = scaffold(document, environment.matchesProfiles("demo"));
        }
    }

    static JsonNode scaffold(ObjectNode document, boolean demo) {
        JsonNode config = document.path("x-scaffolding-contract").path("notImplemented");
        String responseStatus = Integer.toString(config.path("statusCode").asInt());
        var listed = new HashSet<String>();
        config.path("operationIds").forEach(operation -> listed.add(operation.asString()));
        var paths = (ObjectNode) document.path("paths");
        for (String path : new ArrayList<>(paths.propertyNames())) {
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

    @GetMapping(value = "/dev/openapi", produces = "application/json")
    JsonNode openApi() {
        return contract;
    }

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
