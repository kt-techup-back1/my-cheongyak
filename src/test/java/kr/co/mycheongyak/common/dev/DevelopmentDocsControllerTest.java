package kr.co.mycheongyak.common.dev;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 개발 문서(Swagger)용 OpenAPI 가공 결과를 검사합니다.
 *
 * <ul>
 *   <li>developmentDocumentsExactlyTheSixDeclaredScaffoldingResponses: 개발 프로필 문서에는 아직 구현 전인 operation 4개에만
 *       501 응답이 정확히 붙어야 함. 하나라도 빠지거나 더 붙으면 팀원이 Swagger를 보고 구현 상태를 오해합니다.</li>
 *   <li>demo 테스트들: demo 문서에는 계약의 {@code x-scaffolding-contract.demo.operationIds}에 승인한 operation만 남고,
 *       메서드별로 따로 승인하며, 목록이 비면 아무것도 노출하지 않고, 잘못된 목록(없는 operationId·미구현 API)은 시작 단계에서 막습니다.</li>
 * </ul>
 * 새 API를 구현해 501을 없앴다면, 이 테스트의 기대 목록도 함께 갱신해야 합니다(docs/LEARNING_GUIDE.md "새 API 체크리스트").
 * 문서와 실제 접근 범위가 같은지는 {@code ScaffoldingProfileIntegrationTest}가 검사합니다.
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
    void demoDocumentsOnlyTheApprovedOperations() throws IOException {
        var source = contract();
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);

        // 기대값은 계약의 승인 목록에서 읽습니다. 경로 문자열을 코드에 박아 두지 않았는지도 함께 확인됩니다.
        var approved = new TreeSet<String>();
        source.at("/x-scaffolding-contract/demo/operationIds").forEach(id -> approved.add(id.asString()));
        assertThat(approved).containsExactly("getAnnouncement");
        assertThat(operationIds(demo)).isEqualTo(approved);
        assertThat(demo.path("paths").propertyNames()).isEqualTo(Set.of("/announcements/{announcementId}"));
        assertThat(demo.has("x-scaffolding-contract")).isFalse();
    }

    /** 같은 경로의 메서드는 따로 승인합니다. 경로째 열거나 닫으면 승인하지 않은 메서드까지 노출됩니다. */
    @Test
    void demoApprovesEachHttpMethodOfAPathSeparately() throws IOException {
        var source = contract();
        approve(source, "getAnnouncement", "getGuestDraft");

        JsonNode demo = DevelopmentDocsController.scaffold(source, true);

        assertThat(operationIds(demo)).containsExactlyInAnyOrder("getAnnouncement", "getGuestDraft");
        // /guest/draft에는 POST·PUT·DELETE도 있지만 승인한 GET만 남아야 합니다.
        assertThat(demo.at("/paths/~1guest~1draft").propertyNames()).isEqualTo(Set.of("get"));
    }

    /** 허용 목록이 비어 있거나 없으면 아무것도 노출하지 않습니다(목록 누락이 노출로 이어지지 않게). */
    @Test
    void demoExposesNothingWhenNoOperationIsApproved() throws IOException {
        var withoutList = contract();
        ((ObjectNode) withoutList.path("x-scaffolding-contract")).remove("demo");
        var emptyList = contract();
        approve(emptyList);

        assertThat(DevelopmentDocsController.scaffold(withoutList, true).path("paths").size()).isZero();
        assertThat(DevelopmentDocsController.scaffold(emptyList, true).path("paths").size()).isZero();
    }

    @Test
    void rejectsApprovedOperationThatIsNotInTheContract() throws IOException {
        var source = contract();
        approve(source, "getAnnouncement", "noSuchOperation");

        assertThatThrownBy(() -> DevelopmentDocsController.scaffold(source, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("noSuchOperation");
    }

    /** 미구현(501) API를 시연 목록에 넣는 실수는 개발 환경 문서를 만들 때도 시작 단계에서 막습니다. */
    @Test
    void rejectsApprovedOperationThatIsNotImplemented() throws IOException {
        var source = contract();
        approve(source, "getAnnouncement", "listAnnouncements");

        assertThatThrownBy(() -> DevelopmentDocsController.scaffold(source, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("listAnnouncements");
    }

    /** 문서에 남은 모든 operationId를 모읍니다. */
    private static TreeSet<String> operationIds(JsonNode document) {
        var ids = new TreeSet<String>();
        document.path("paths").forEach(path -> path.forEach(operation -> {
            if (operation.has("operationId")) {
                ids.add(operation.path("operationId").asString());
            }
        }));
        return ids;
    }

    /** 계약의 시연 승인 목록을 주어진 operationId로 바꿉니다. */
    private static void approve(ObjectNode document, String... operationIds) {
        var list = ((ObjectNode) document.path("x-scaffolding-contract")).withObject("/demo").putArray("operationIds");
        for (String id : operationIds) {
            list.add(id);
        }
    }

    private static ObjectNode contract() throws IOException {
        try (var input = DevelopmentDocsControllerTest.class
                .getResourceAsStream("/contracts/openapi-first-integration.yaml")) {
            return (ObjectNode) new YAMLMapper().readTree(input);
        }
    }
}
