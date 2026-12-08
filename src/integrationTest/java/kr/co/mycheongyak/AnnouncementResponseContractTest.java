package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnnouncementResponseContractTest {
    @Test
    void rejectsWrongSupplySetDanglingReferenceAndDuplicateModel() throws IOException {
        ObjectNode sample;
        try (var input = new ClassPathResource("contracts/openapi-first-integration.yaml").getInputStream()) {
            sample = (ObjectNode) new YAMLMapper().readTree(input)
                    .at("/paths/~1announcements~1{announcementId}/get/responses/200/content/application~1json/example");
        }
        AnnouncementResponseContract.verify(sample);
        var wrongSet = sample.deepCopy();
        ((ArrayNode) wrongSet.path("supplyTypes")).remove(0);
        assertThatThrownBy(() -> AnnouncementResponseContract.verify(wrongSet)).isInstanceOf(AssertionError.class);
        var dangling = sample.deepCopy();
        ((ObjectNode) dangling.at("/complexes/0/housingModels/0/supplyQuantities/0")).put("supplyId", "999");
        assertThatThrownBy(() -> AnnouncementResponseContract.verify(dangling)).isInstanceOf(AssertionError.class);
        var duplicated = sample.deepCopy();
        ((ArrayNode) duplicated.path("unassignedHousingModels")).add(duplicated.at("/complexes/0/housingModels/0"));
        assertThatThrownBy(() -> AnnouncementResponseContract.verify(duplicated)).isInstanceOf(AssertionError.class);
    }
}
