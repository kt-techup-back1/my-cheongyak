package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 검사 도우미({@code AnnouncementResponseContract})가 틀린 응답을 정말 잡아내는지 확인하는 "테스트의 테스트"입니다.
 * 검사기가 무조건 통과시켜 다른 테스트가 의미를 잃는 것을 막습니다.
 */
class AnnouncementResponseContractTest {
    /** 공급 목록 불일치, 없는 공급을 가리키는 주택형, 중복 주택형 ID를 검사 도우미가 실제로 실패시키는지 확인합니다. */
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
