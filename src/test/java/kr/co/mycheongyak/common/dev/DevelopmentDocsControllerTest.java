package kr.co.mycheongyak.common.dev;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 개발 문서(Swagger)용 OpenAPI 가공 결과를 검사합니다.
 *
 * <ul>
 *   <li>developmentDocumentsExactlyTheSixDeclaredScaffoldingResponses: 개발 프로필 문서에는 아직 구현 전인 operation 4개에만
 *       501 응답이 정확히 붙어야 함. 하나라도 빠지거나 더 붙으면 팀원이 Swagger를 보고 구현 상태를 오해합니다.</li>
 *   <li>demoDocumentsOnlyImplementedDetail: demo 문서에는 구현된 공고 상세만 남아야 함(미완성 API 노출 방지).</li>
 * </ul>
 * 새 API를 구현해 501을 없앴다면, 이 테스트의 기대 목록도 함께 갱신해야 합니다(docs/LEARNING_GUIDE.md "새 API 체크리스트").
 */
class DevelopmentDocsControllerTest {
    @Test
    void developmentDocumentsExactlyTheDeclaredScaffoldingResponses() throws IOException {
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
        assertThat(documented).containsExactlyInAnyOrder(
                "listAnnouncements", "replaceGuestDraft", "deleteGuestDraft", "analyzeGuestEligibility"
        );
        assertThat(documented).isEqualTo(declared);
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
