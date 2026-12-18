package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract;
import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.housing.application.HousingMvpContract;
import kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService;
import kr.co.mycheongyak.location.application.LocationMvpContract;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.personalization.application.PersonalizationMvpContract;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.introspect.BeanPropertyDefinition;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Java 요청·응답 객체(DTO)와 API 명세(OpenAPI)의 필드·하위 타입·enum이 함께 바뀌는지 검사합니다. */
class MvpDtoContractTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Set<String> SCHEMA_VALIDATED_STRINGS = Set.of(
            "Preferences.preferredRegions[]", "Preferences.facilityCategories[]", "Preferences.preferredHousingTypes[]",
            // 첫 통합 평가기가 반환하는 기존 문자열 값입니다. 신규 확장 필드는 enum으로 검사합니다.
            "EligibilityResult.status", "EligibilityResult.reason", "EligibilityResult.rankGroup",
            "EligibilityResult.priorityGroup", "EligibilityResult.checks[].scope", "EligibilityResult.checks[].status",
            "EligibilityResult.checks[].unknownCause");

    /** API 명세의 어떤 요청에도 회원 ID 입력이 없는지 확인합니다. 남의 ID를 보내는 통로를 막습니다. */
    @Test
    void openApiRequestsDoNotAcceptMemberIds() throws Exception {
        try (var input = getClass().getResourceAsStream("/contracts/openapi.yaml")) {
            var contract = new YAMLMapper().readTree(input);
            var seenReferences = new HashSet<String>();
            for (var path : contract.path("paths").properties()) {
                verifyRequestFields(contract, path.getValue().path("parameters"), seenReferences);
                for (var verb : List.of("get", "post", "put", "delete")) {
                    var operation = path.getValue().path(verb);
                    verifyRequestFields(contract, operation.path("parameters"), seenReferences);
                    verifyRequestFields(contract, operation.path("requestBody"), seenReferences);
                }
            }
        }
    }

    private static void verifyRequestFields(JsonNode contract, JsonNode node, Set<String> seenReferences) {
        var ref = node.path("$ref").asString();
        if (ref.startsWith("#/") && seenReferences.add(ref)) {
            verifyRequestFields(contract, contract.at(ref.substring(1)), seenReferences);
        }
        assertThat(node.path("name").asString()).isNotEqualTo("memberId");
        assertThat(node.path("properties").has("memberId")).isFalse();
        node.forEach(child -> verifyRequestFields(contract, child, seenReferences));
    }

    /** Java 응답·요청 객체의 필드 이름과 enum 값이 API 명세와 같은지 확인합니다. 한쪽만 바꾸면 실패합니다. */
    @Test
    void typedDtosFollowOpenApiPropertyNamesAndEnums() throws Exception {
        try (var input = getClass().getResourceAsStream("/contracts/openapi.yaml")) {
            var schemas = new YAMLMapper().readTree(input).path("components").path("schemas");
            var types = Map.ofEntries(
                    Map.entry("AccessToken", MemberAuthService.AccessToken.class),
                    Map.entry("SyncRequest", ManualAnnouncementSyncService.SyncRequest.class),
                    Map.entry("Preferences", MemberProfileService.Preferences.class),
                    Map.entry("Interest", MemberInterestService.Interest.class),
                    Map.entry("InterestPage", MemberInterestService.InterestPage.class),
                    Map.entry("InterestUpdate", MemberInterestService.InterestUpdate.class),
                    Map.entry("Notification", MemberNotificationService.Notification.class),
                    Map.entry("NotificationPage", MemberNotificationService.NotificationPage.class),
                    Map.entry("NotificationSettings", MemberNotificationService.Settings.class),
                    Map.entry("MapPins", HousingMvpContract.MapPins.class),
                    Map.entry("FinanceAssumptions", HousingMvpContract.FinanceAssumptions.class),
                    Map.entry("FinanceResult", HousingMvpContract.FinanceResult.class),
                    Map.entry("EligibilityResult", EligibilityResult.class),
                    Map.entry("AnalysisCounts", EligibilityMvpContract.AnalysisCounts.class),
                    Map.entry("ScoreResult", EligibilityMvpContract.ScoreResult.class),
                    Map.entry("CalendarDays", PersonalizationMvpContract.CalendarDays.class),
                    Map.entry("CalendarEvents", PersonalizationMvpContract.CalendarEvents.class),
                    Map.entry("Dashboard", PersonalizationMvpContract.Dashboard.class),
                    Map.entry("DiscoveryQuery", PersonalizationMvpContract.DiscoveryQuery.class),
                    Map.entry("DiscoveryPage", PersonalizationMvpContract.DiscoveryPage.class),
                    Map.entry("FacilityList", LocationMvpContract.FacilityList.class),
                    Map.entry("WalkingResult", LocationMvpContract.WalkingResult.class)
            );
            types.forEach((name, type) -> checkType(schemas, schemas.path(name), type, name));
        }
    }

    private static void checkType(JsonNode root, JsonNode schema, Type javaType, String path) {
        if (schema.has("$ref")) {
            String reference = schema.path("$ref").asString();
            checkType(root, root.path(reference.substring(reference.lastIndexOf('/') + 1)), javaType, path);
            return;
        }
        if (schema.has("allOf") || "object".equals(schema.path("type").asString(""))) {
            assertThat(javaType).as(path).isInstanceOf(Class.class);
            var type = (Class<?>) javaType;
            assertThat(type.isRecord()).as(path).isTrue();
            var properties = new LinkedHashMap<String, JsonNode>();
            collectProperties(root, schema, properties);
            var wireType = JSON.constructType(type);
            var writer = JSON.serializationConfig().classIntrospectorInstance().forOperation(JSON.serializationConfig());
            var reader = JSON.deserializationConfig().classIntrospectorInstance().forOperation(JSON.deserializationConfig());
            var serialized = writer.introspectForSerialization(wireType, writer.introspectClassAnnotations(wireType))
                    .findProperties().stream()
                    .filter(BeanPropertyDefinition::couldSerialize)
                    .map(BeanPropertyDefinition::getName).toList();
            var deserialized = reader.introspectForDeserialization(wireType, reader.introspectClassAnnotations(wireType))
                    .findProperties().stream()
                    .filter(BeanPropertyDefinition::couldDeserialize).map(BeanPropertyDefinition::getName).toList();
            assertThat(serialized).as("JSON 응답: %s", path)
                    .containsExactlyInAnyOrderElementsOf(properties.keySet());
            assertThat(deserialized).as("JSON 입력: %s", path)
                    .containsExactlyInAnyOrderElementsOf(properties.keySet());
            var fieldsByName = Arrays.stream(type.getRecordComponents()).collect(
                    Collectors.toMap(java.lang.reflect.RecordComponent::getName,
                            java.lang.reflect.RecordComponent::getGenericType));
            properties.forEach((name, property) -> checkType(root, property, fieldsByName.get(name), path + "." + name));
        } else if ("array".equals(schema.path("type").asString())) {
            assertThat(javaType).as(path).isInstanceOf(ParameterizedType.class);
            checkType(root, schema.path("items"), ((ParameterizedType) javaType).getActualTypeArguments()[0], path + "[]");
        } else if (javaType instanceof Class<?> type && type.isEnum()) {
            var expected = new java.util.ArrayList<String>();
            schema.path("enum").forEach(item -> {
                if (item.isString()) {
                    expected.add(item.asString());
                }
            });
            var names = Arrays.stream(type.getEnumConstants()).map(value -> JSON.valueToTree(value).asString()).toList();
            assertThat(names).as(path).containsExactlyInAnyOrderElementsOf(expected);
        } else {
            checkScalar(schema, javaType, path);
        }
    }

    private static void collectProperties(JsonNode root, JsonNode schema, Map<String, JsonNode> properties) {
        if (schema.has("$ref")) {
            String reference = schema.path("$ref").asString();
            collectProperties(root, root.path(reference.substring(reference.lastIndexOf('/') + 1)), properties);
            return;
        }
        schema.path("allOf").forEach(part -> collectProperties(root, part, properties));
        schema.path("properties").properties().forEach(property -> properties.put(property.getKey(), property.getValue()));
    }

    private static void checkScalar(JsonNode schema, Type javaType, String path) {
        if (schema.has("enum")) {
            assertThat(SCHEMA_VALIDATED_STRINGS).as("제한된 JSON 값은 enum이어야 합니다: %s", path).contains(path);
        }
        List<Class<?>> valid = switch (schema.path("type").asString()) {
            case "string" -> List.of(String.class, java.net.URI.class, java.time.LocalDate.class, java.time.OffsetDateTime.class);
            case "integer" -> List.of(Integer.class, int.class, Long.class, long.class);
            case "number" -> List.of(java.math.BigDecimal.class, Double.class, double.class);
            case "boolean" -> List.of(Boolean.class, boolean.class);
            default -> throw new IllegalStateException("지원하지 않는 스키마: " + path);
        };
        assertThat(valid).as(path).contains((Class<?>) javaType);
    }
}
