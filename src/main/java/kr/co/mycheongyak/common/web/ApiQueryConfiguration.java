package kr.co.mycheongyak.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import tools.jackson.databind.node.JsonNodeFactory;

import java.math.BigDecimal;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 인증 이후, MVC 바인딩 이전에 OpenAPI 쿼리 키와 기본 표기를 검증합니다. */
@Configuration
class ApiQueryConfiguration implements WebMvcConfigurer {
    private final Map<String, Map<String, JsonNode>> parameters;

    private final RequestSchemaValidator validator;

    ApiQueryConfiguration(RequestSchemaValidator validator) throws IOException {
        this.validator = validator;
        try (var input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            JsonNode contract = new YAMLMapper().readTree(input);
            Map<String, Map<String, JsonNode>> operations = new HashMap<>();
            for (var path : contract.path("paths").properties()) {
                for (var method : path.getValue().properties()) {
                    if (method.getValue().has("operationId")) {
                        Map<String, JsonNode> types = new HashMap<>();
                        addParameters(contract, path.getValue().path("parameters"), types);
                        addParameters(contract, method.getValue().path("parameters"), types);
                        operations.put(method.getKey() + " /api/v1" + path.getKey(), Map.copyOf(types));
                    }
                }
            }
            parameters = Map.copyOf(operations);
        }
    }

    private static void addParameters(JsonNode contract, JsonNode definitions, Map<String, JsonNode> types) {
        for (JsonNode declaration : definitions) {
            JsonNode parameter = resolve(contract, declaration);
            if ("query".equals(parameter.path("in").asString())) {
                types.put(parameter.path("name").asString(),
                        resolve(contract, parameter.path("schema")));
            }
        }
    }

    private static JsonNode resolve(JsonNode contract, JsonNode declaration) {
        String ref = declaration.path("$ref").asString();
        return ref.startsWith("#/") ? contract.at(ref.substring(1)) : declaration;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                validate(request);
                return true;
            }
        }).addPathPatterns("/api/v1/**");
    }

    private void validate(HttpServletRequest request) {
        String method = "HEAD".equals(request.getMethod()) ? "get" : request.getMethod().toLowerCase(Locale.ROOT);
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        var types = parameters.getOrDefault(method + " " + pattern, Map.of());
        Set<String> arrays = types.entrySet().stream().filter(entry -> "array".equals(entry.getValue().path("type").asString()))
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        Set<String> emptyKeys = "get /api/v1/auth/kakao/callback".equals(method + " " + pattern)
                ? Set.of("error_description") : Set.of();
        ApiInput.queryKeys(request, types.keySet(), arrays, emptyKeys);
        request.getParameterMap().forEach((key, values) -> {
            JsonNode schema = types.get(key);
            if ("array".equals(schema.path("type").asString())) {
                var array = JsonNodeFactory.instance.arrayNode();
                for (String value : values) {
                    array.add(queryValue(schema.path("items"), value));
                }
                validator.validateQueryValue(schema, array);
            } else {
                validator.validateQueryValue(schema, queryValue(schema, values[0]));
            }
        });
    }

    private static JsonNode queryValue(JsonNode schema, String raw) {
        var nodes = JsonNodeFactory.instance;
        try {
            return switch (schema.path("type").asString()) {
                case "integer" -> nodes.numberNode(ApiInput.intParameter(raw, 0, 0, Integer.MAX_VALUE));
                case "number" -> nodes.numberNode(new BigDecimal(raw));
                case "boolean" -> nodes.booleanNode(ApiInput.queryBoolean(raw));
                case "string" -> nodes.stringNode(raw);
                default -> throw new IllegalStateException("지원하지 않는 쿼리 파라미터 타입입니다.");
            };
        } catch (NumberFormatException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
