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
 * 개발용 Swagger 문서를 만드는 가공 결과를 검사합니다.
 * <p>새 API를 구현해 501을 없앴다면 이 테스트의 기대 목록도 함께 고칩니다(docs/LEARNING_GUIDE.md "새 API 체크리스트").
 * 문서와 실제 접근 범위가 같은지는 {@code ScaffoldingProfileIntegrationTest}가 확인합니다.
 */
class DevelopmentDocsControllerTest {
    /** 개발용 Swagger의 501(미구현) 표시가 아직 구현 안 한 API에만 붙는지 확인합니다. */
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
        assertThat(documented).isEmpty();
        assertThat(documented).isEqualTo(declared);
        assertThat(decorated.at("/paths/~1announcements~1{announcementId}")).isEqualTo(
                source.at("/paths/~1announcements~1{announcementId}"));
    }

    /** 시연용 Swagger에는 승인한 API만 보이는지 확인합니다. */
    @Test
    void demoDocumentsOnlyTheApprovedOperations() throws IOException {
        var source = contract();
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);

        // 기대값은 계약의 승인 목록에서 읽습니다.
        var approved = new TreeSet<String>();
        source.at("/x-scaffolding-contract/demo/operationIds").forEach(id -> approved.add(id.asString()));
        assertThat(approved).containsExactlyInAnyOrder("listAnnouncements", "getAnnouncement", "createGuestDraft",
                "getGuestDraft", "replaceGuestDraft", "deleteGuestDraft", "analyzeGuestEligibility");
        assertThat(operationIds(demo)).isEqualTo(approved);
        assertThat(demo.path("paths").propertyNames()).isEqualTo(Set.of("/announcements",
                "/announcements/{announcementId}", "/guest/draft",
                "/announcements/{announcementId}/supplies/{supplyId}/eligibility"));
        assertThat(demo.has("x-scaffolding-contract")).isFalse();
    }

    /** 같은 주소라도 GET만 승인했으면 POST·PUT·DELETE는 보이지 않는지 확인합니다. */
    @Test
    void demoApprovesEachHttpMethodOfAPathSeparately() throws IOException {
        var source = contract();
        approve(source, "getAnnouncement", "getGuestDraft");

        JsonNode demo = DevelopmentDocsController.scaffold(source, true);

        assertThat(operationIds(demo)).containsExactlyInAnyOrder("getAnnouncement", "getGuestDraft");
        // /guest/draft에는 POST·PUT·DELETE도 있지만 승인한 GET만 남아야 합니다.
        assertThat(demo.at("/paths/~1guest~1draft").propertyNames()).isEqualTo(Set.of("get"));
    }

    /** 승인 목록이 비었거나 없으면 아무 API도 보이지 않는지 확인합니다. 목록 누락이 전체 공개가 되면 안 됩니다. */
    @Test
    void demoExposesNothingWhenNoOperationIsApproved() throws IOException {
        var withoutList = contract();
        ((ObjectNode) withoutList.path("x-scaffolding-contract")).remove("demo");
        var emptyList = contract();
        approve(emptyList);

        assertThat(DevelopmentDocsController.scaffold(withoutList, true).path("paths").size()).isZero();
        assertThat(DevelopmentDocsController.scaffold(emptyList, true).path("paths").size()).isZero();
    }

    /** 승인 목록에 없는 API 이름(오타 등)이 있으면 바로 실패하는지 확인합니다. */
    @Test
    void rejectsApprovedOperationThatIsNotInTheContract() throws IOException {
        var source = contract();
        approve(source, "getAnnouncement", "noSuchOperation");

        assertThatThrownBy(() -> DevelopmentDocsController.scaffold(source, true))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("noSuchOperation");
    }

    /** 미구현 API를 시연 목록에 넣으면 개발 환경에서도 시작 단계에서 실패하는지 확인합니다. */
    @Test
    void rejectsApprovedOperationThatIsNotImplemented() throws IOException {
        var source = contract();
        ((ObjectNode) source.path("x-scaffolding-contract").path("notImplemented"))
                .putArray("operationIds").add("analyzeGuestEligibility");
        approve(source, "getAnnouncement", "analyzeGuestEligibility");

        assertThatThrownBy(() -> DevelopmentDocsController.scaffold(source, false))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("analyzeGuestEligibility");
    }

    /** 가입·로그인을 더한 시연 문서에 네 API와 그 요청·응답 정의가 빠짐없이 들어가는지 확인합니다. */
    @Test
    void signInOperationsBringEveryReferencedComponent() throws IOException {
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);
        var before = operationIds(demo);

        DevelopmentDocsController.addSignInOperations((ObjectNode) demo, contract("openapi.yaml"));

        before.addAll(Set.of("signUp", "login", "reissue", "logout"));
        assertThat(operationIds(demo)).isEqualTo(before);
        assertThat(demo.findValuesAsString("$ref")).isNotEmpty().allSatisfy(reference ->
                assertThat(demo.at(reference.substring(1)).isMissingNode()).as(reference).isFalse());
        assertThat(demo.at("/components/securitySchemes/refreshToken").isMissingNode()).isFalse();
    }

    /** 전체 계약에서 승인한 추천·분석·시설 API만 더하고, 응답 정의는 전체 계약을 따르는지 확인합니다(#378). */
    @Test
    void approvedGuestAnalysisComesFromTheFullContract() throws IOException {
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);
        var firstIntegration = demo.at("/paths/~1announcements").deepCopy();
        var expected = operationIds(demo);

        DevelopmentDocsController.addApprovedOperations((ObjectNode) demo, contract("openapi.yaml"));

        expected.addAll(Set.of("getAnnouncementMapSummary", "searchRecommendations", "summarizeEligibility",
                "analyzeScore", "listNearbyFacilities", "getWalkingRoute"));
        assertThat(operationIds(demo)).isEqualTo(expected);
        assertThat(demo.at("/paths/~1announcements")).isEqualTo(firstIntegration);
        assertThat(demo.findValuesAsString("$ref")).isNotEmpty().allSatisfy(reference ->
                assertThat(demo.at(reference.substring(1)).isMissingNode()).as(reference).isFalse());
        assertThat(demo.at("/components/securitySchemes/bearerAuth").isMissingNode()).isFalse();
        // 두 계약에서 내용이 다른 정의입니다. 추천은 임대 공급도 돌려줍니다.
        assertThat(demo.at("/components/schemas/SupplyType/enum").toString()).contains("RENTAL");
    }

    /** 가입·로그인 중 미구현으로 표시된 API가 있으면 시연 문서에 넣지 않는지 확인합니다. */
    @Test
    void signInOperationsStayHiddenWhileNotImplemented() throws IOException {
        JsonNode demo = DevelopmentDocsController.scaffold(contract(), true);
        var full = contract("openapi.yaml");
        ((ObjectNode) full.path("x-scaffolding-contract").path("notImplemented")).putArray("operationIds").add("reissue");

        DevelopmentDocsController.addSignInOperations((ObjectNode) demo, full);

        assertThat(operationIds(demo)).contains("signUp", "login", "logout").doesNotContain("reissue");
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
        return contract("openapi-first-integration.yaml");
    }

    private static ObjectNode contract(String file) throws IOException {
        try (var input = DevelopmentDocsControllerTest.class.getResourceAsStream("/contracts/" + file)) {
            return (ObjectNode) new YAMLMapper().readTree(input);
        }
    }
}
