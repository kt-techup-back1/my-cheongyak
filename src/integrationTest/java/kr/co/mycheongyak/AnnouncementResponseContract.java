package kr.co.mycheongyak;

import tools.jackson.databind.JsonNode;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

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
