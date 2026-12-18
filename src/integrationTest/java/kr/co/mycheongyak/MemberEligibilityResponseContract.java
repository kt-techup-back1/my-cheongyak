package kr.co.mycheongyak;

import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

final class MemberEligibilityResponseContract {
    private static final JsonMapper JSON = new JsonMapper();
    private static final JsonNode SCHEMAS = loadSchemas();

    private MemberEligibilityResponseContract() { }

    private static JsonNode loadSchemas() {
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            return new YAMLMapper().readTree(input).at("/components/schemas");
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static JsonNode success(HttpResponse<String> response) {
        var result = body(response, 200);
        verify(result, SCHEMAS.required("EligibilityResult"), "EligibilityResult");
        assertThat(result.propertyNames()).contains("applicant", "evaluationBasis", "deferralCauses",
                "assumedCurrentStateGroups");
        for (var check : result.required("checks")) {
            assertThat(check.required("unknownCause").isNull()).as(check.required("conditionCode").asString())
                    .isEqualTo(!"UNKNOWN".equals(check.required("status").asString()));
        }
        return result;
    }

    static void error(HttpResponse<String> response, int status, String code) {
        var error = body(response, status);
        assertThat(error.propertyNames()).isEqualTo(Set.of("code", "message"));
        verify(error, SCHEMAS.required("Error"), "Error");
        assertThat(error.required("code").asString()).isEqualTo(code);
        assertThat(error.required("message").asString()).isNotBlank();
    }

    private static JsonNode body(HttpResponse<String> response, int status) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        return JSON.readTree(response.body());
    }

    // 회원 분석 DTO에 쓰이는 계약만 검사한다. 승인되지 않은 개인정보 필드도 허용하지 않는다.
    private static void verify(JsonNode value, JsonNode schema, String path) {
        if (schema.has("$ref")) {
            String ref = schema.required("$ref").asString();
            verify(value, SCHEMAS.required(ref.substring(ref.lastIndexOf('/') + 1)), path);
            return;
        }
        if (value.isNull()) {
            assertThat(schema.path("nullable").asBoolean(false)).as(path).isTrue();
            return;
        }
        switch (schema.required("type").asString()) {
            case "object" -> {
                assertThat(value.isObject()).as(path).isTrue();
                var properties = schema.required("properties");
                for (var field : schema.required("required")) {
                    assertThat(value.has(field.asString())).as("%s.%s", path, field.asString()).isTrue();
                }
                for (var name : value.propertyNames()) {
                    verify(value.required(name), properties.required(name), path + "." + name);
                }
            }
            case "array" -> {
                assertThat(value.isArray()).as(path).isTrue();
                if (schema.path("uniqueItems").asBoolean(false)) {
                    assertThat(value.values()).as(path).doesNotHaveDuplicates();
                }
                for (int index = 0; index < value.size(); index++) {
                    verify(value.get(index), schema.required("items"), path + "[" + index + "]");
                }
            }
            case "string" -> {
                assertThat(value.isString()).as(path).isTrue();
                String text = value.asString();
                assertThat(text).as(path).isNotBlank();
                if (schema.has("enum")) {
                    assertThat(schema.required("enum").values()).as(path).contains(value);
                }
                if (schema.has("pattern")) {
                    assertThat(text).as(path).matches(schema.required("pattern").asString());
                    assertThat(Long.parseLong(text)).as(path).isPositive();
                }
                if ("date".equals(schema.path("format").asString(""))) {
                    assertThat(LocalDate.parse(text).toString()).as(path).isEqualTo(text);
                }
                if ("uri".equals(schema.path("format").asString(""))) {
                    assertThat(URI.create(text).isAbsolute()).as(path).isTrue();
                }
            }
            case "integer" -> {
                assertThat(value.isIntegralNumber()).as(path).isTrue();
                assertThat(value.asLong()).as(path).isGreaterThanOrEqualTo(schema.required("minimum").asLong());
            }
            case "boolean" -> assertThat(value.isBoolean()).as(path).isTrue();
            default -> throw new AssertionError(path);
        }
    }
}
