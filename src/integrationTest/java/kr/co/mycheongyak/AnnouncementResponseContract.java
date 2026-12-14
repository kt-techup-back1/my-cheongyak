package kr.co.mycheongyak;

import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 공고 상세 응답 JSON의 "구조적 약속"을 검사하는 테스트 도우미입니다(테스트 클래스가 아님).
 * 예: supplyTypes가 실제 공급 목록과 같은 집합인지, 주택형이 존재하지 않는 공급 ID를 가리키지 않는지, 주택형 ID 중복이 없는지.
 * 예시 JSON 비교만으로는 놓치는 "참조 관계"를 확인합니다. FirstIntegrationTest가 실제 응답에, AnnouncementResponseContractTest가 일부러 틀린 JSON에 사용합니다.
 */
final class AnnouncementResponseContract {
    private AnnouncementResponseContract() { }

    static void verify(JsonNode response) {
        var supplyIds = new HashSet<String>();
        var supplyTypes = new HashSet<String>();
        response.path("supplies").forEach(supply -> {
            assertThat(supplyIds.add(supply.path("id").asString())).isTrue();
            assertThat(supplyTypes.add(supply.path("type").asString())).isTrue();
        });
        var summary = new HashSet<String>();
        response.path("supplyTypes").forEach(type -> assertThat(summary.add(type.asString())).isTrue());
        assertThat(summary).isEqualTo(supplyTypes);
        response.path("schedules").forEach(schedule -> {
            if (!schedule.path("supplyId").isNull()) {
                assertThat(supplyIds).contains(schedule.path("supplyId").asString());
            }
        });
        var modelIds = new HashSet<String>();
        response.path("complexes").forEach(complex ->
                verifyModels(complex.path("housingModels"), supplyIds, modelIds));
        verifyModels(response.path("unassignedHousingModels"), supplyIds, modelIds);
    }

    private static void verifyModels(JsonNode models, Set<String> supplies, Set<String> modelIds) {
        models.forEach(model -> {
            assertThat(modelIds.add(model.path("id").asString())).isTrue();
            model.path("supplyQuantities").forEach(count ->
                    assertThat(supplies).contains(count.path("supplyId").asString()));
        });
    }
}
