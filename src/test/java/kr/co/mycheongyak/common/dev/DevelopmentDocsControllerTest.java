package kr.co.mycheongyak.common.dev;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class DevelopmentDocsControllerTest {
    @Test
    void developmentDocumentsExactlyTheSixDeclaredScaffoldingResponses() throws IOException {
        var source = contract();
        var decorated = DevelopmentDocsController.scaffold(source.deepCopy(), false);
        var documented = new TreeSet<String>();
        decorated.path("paths").forEach(path -> path.forEach(operation -> {
            if (operation.path("responses").has("501")) {
                assertThat(operation.path("responses").path("501").path("$ref").asString())
                        .isEqualTo("#/components/responses/ScaffoldingNotImplemented");
                documented.add(operation.path("operationId").asString());
            }
        }));
        var declared = new TreeSet<String>();
        source.at("/x-scaffolding-contract/notImplemented/operationIds")
                .forEach(operation -> declared.add(operation.asString()));
        assertThat(documented).hasSize(6).isEqualTo(declared);
        assertThat(decorated.at("/paths/~1announcements~1{announcementId}")).isEqualTo(
                source.at("/paths/~1announcements~1{announcementId}"));
    }

    @Test
    void demoDocumentsOnlyImplementedDetail() throws IOException {
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);
        assertThat(demo.path("paths").propertyNames()).isEqualTo(Set.of("/announcements/{announcementId}"));
        assertThat(demo.has("x-scaffolding-contract")).isFalse();
    }

    private static ObjectNode contract() throws IOException {
        try (var input = DevelopmentDocsControllerTest.class
                .getResourceAsStream("/contracts/openapi-first-integration.yaml")) {
            return (ObjectNode) new YAMLMapper().readTree(input);
        }
    }
}
