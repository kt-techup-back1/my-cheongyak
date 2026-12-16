package kr.co.mycheongyak.common.validation;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.HashSet;

/** 문서와 실제 JSON이 같은 구조 제약을 사용하도록 MVP 스키마를 검사합니다. */
@Component
public class RequestSchemaValidator {
    private static final String COMPONENT_PREFIX = "#/components/schemas/";
    private final JsonNode schemas;

    public RequestSchemaValidator() throws IOException {
        try (var stream = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            schemas = new YAMLMapper().readTree(stream).path("components").path("schemas");
        }
    }

    /** 요청 스키마의 JSON 형식·범위를 확인합니다. 소유권과 교차 필드 검증은 호출자에서 처리합니다. */
    public void validate(String schemaName, JsonNode value) {
        validate(schema(schemaName), value, false);
    }

    /** 쿼리 문자열을 전송 타입으로 변환한 후 같은 OpenAPI 구조 제약을 적용합니다. */
    public void validateQueryValue(JsonNode definition, JsonNode value) {
        validate(definition, value, false);
    }

    /** 동적 JSON 응답에 요청 전용 필드나 잘못된 값이 노출되지 않도록 검사합니다. */
    public JsonNode validateResponse(String schemaName, JsonNode value) {
        try {
            validate(schema(schemaName), value, true);
            return value;
        } catch (ApiException ex) {
            throw new IllegalStateException("MVP 응답 스키마와 JSON이 일치하지 않습니다: " + schemaName);
        }
    }

    private JsonNode schema(String name) {
        JsonNode schema = schemas.path(name);
        if (schema.isMissingNode()) {
            throw new IllegalStateException("MVP 요청 스키마를 찾을 수 없습니다: " + name);
        }
        return schema;
    }

    private void validate(JsonNode schema, JsonNode value, boolean response) {
        if (response && schema.path("writeOnly").asBoolean(false)) {
            throw ApiException.invalidRequest();
        }
        if (schema.has("$ref")) {
            String ref = schema.path("$ref").asString();
            if (!ref.startsWith(COMPONENT_PREFIX)) {
                throw new IllegalStateException("지원하지 않는 요청 스키마 참조입니다.");
            }
            validate(schema(ref.substring(COMPONENT_PREFIX.length())), value, response);
            return;
        }
        if (value.isNull() && schema.path("nullable").asBoolean(false)) {
            return;
        }
        if (schema.has("enum") && !matchesEnum(schema.path("enum"), value)) {
            throw ApiException.invalidRequest();
        }
        switch (schema.path("type").asString()) {
            case "object" -> object(schema, value, response);
            case "array" -> array(schema, value, response);
            case "boolean" -> {
                if (!value.isBoolean()) {
                    throw ApiException.invalidRequest();
                }
            }
            case "string" -> string(schema, value);
            case "integer", "number" -> number(schema, value);
            default -> throw new IllegalStateException("지원하지 않는 MVP 요청 스키마 타입입니다.");
        }
    }

    private void object(JsonNode schema, JsonNode value, boolean response) {
        if (!value.isObject()) {
            throw ApiException.invalidRequest();
        }
        for (var required : schema.path("required")) {
            if (!value.has(required.asString())) {
                throw ApiException.invalidRequest();
            }
        }
        for (var property : value.properties()) {
            JsonNode definition = schema.path("properties").path(property.getKey());
            if (definition.isMissingNode()) {
                if (!schema.path("additionalProperties").asBoolean(true)) {
                    throw ApiException.invalidRequest();
                }
            } else {
                validate(definition, property.getValue(), response);
            }
        }
    }

    private void array(JsonNode schema, JsonNode value, boolean response) {
        if (!value.isArray() || value.size() < schema.path("minItems").asInt(0)
                || value.size() > schema.path("maxItems").asInt(Integer.MAX_VALUE)) {
            throw ApiException.invalidRequest();
        }
        if (schema.path("uniqueItems").asBoolean(false)) {
            var seen = new HashSet<JsonNode>();
            for (JsonNode item : value) {
                if (!seen.add(item)) {
                    throw ApiException.invalidRequest();
                }
            }
        }
        for (JsonNode item : value) {
            validate(schema.path("items"), item, response);
        }
    }

    private static boolean matchesEnum(JsonNode values, JsonNode value) {
        for (var option : values) {
            if (option.equals(value) || (option.isIntegralNumber() && value.isIntegralNumber()
                    && option.bigIntegerValue().equals(value.bigIntegerValue()))) {
                return true;
            }
        }
        return false;
    }

    private static void number(JsonNode schema, JsonNode value) {
        if (!value.isNumber() || ("integer".equals(schema.path("type").asString())
                && (!value.isIntegralNumber() || !value.canConvertToLong()))) {
            throw ApiException.invalidRequest();
        }
        var numeric = value.decimalValue();
        if (schema.has("minimum")) {
            int comparison = numeric.compareTo(schema.path("minimum").decimalValue());
            if (comparison < 0 || (comparison == 0 && schema.path("exclusiveMinimum").asBoolean(false))) {
                throw ApiException.invalidRequest();
            }
        }
        if (schema.has("maximum")) {
            int comparison = numeric.compareTo(schema.path("maximum").decimalValue());
            if (comparison > 0 || (comparison == 0 && schema.path("exclusiveMaximum").asBoolean(false))) {
                throw ApiException.invalidRequest();
            }
        }
    }

    private static void string(JsonNode schema, JsonNode value) {
        if (!value.isString()) {
            throw ApiException.invalidRequest();
        }
        String text = value.asString();
        int length = text.codePointCount(0, text.length());
        if (length < schema.path("minLength").asInt(0) || length > schema.path("maxLength").asInt(Integer.MAX_VALUE)
                || (schema.has("pattern") && !text.matches(schema.path("pattern").asString()))) {
            throw ApiException.invalidRequest();
        }
        try {
            switch (schema.path("format").asString()) {
                case "date" -> LocalDate.parse(text);
                case "date-time" -> OffsetDateTime.parse(text);
                case "year-month" -> YearMonth.parse(text);
                case "email" -> {
                    if (!validEmailFormat(text.strip())) {
                        throw ApiException.invalidRequest();
                    }
                }
                default -> {
                    // 문자열과 패턴 제약을 이미 적용했습니다.
                }
            }
        } catch (java.time.DateTimeException ex) {
            throw ApiException.invalidRequest();
        }
    }

    private static boolean validEmailFormat(String text) {
        int separator = text.indexOf('@');
        int suffix = text.lastIndexOf('.');
        return separator > 0 && separator == text.lastIndexOf('@')
                && suffix > separator + 1 && suffix < text.length() - 1
                && text.chars().noneMatch(character -> character == ' ' || Character.isISOControl(character));
    }
}
