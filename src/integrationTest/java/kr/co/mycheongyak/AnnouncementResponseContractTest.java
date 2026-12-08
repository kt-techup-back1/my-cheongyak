package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 검사 도우미가 진짜로 틀린 응답을 잡아내는지 확인하는 "테스트의 테스트"입니다.
 * 잘못된 공급 집합·존재하지 않는 참조·중복 주택형을 넣고 검사가 실패하는지 봅니다. 검사기가 항상 통과하는 결함을 막습니다.
 */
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
