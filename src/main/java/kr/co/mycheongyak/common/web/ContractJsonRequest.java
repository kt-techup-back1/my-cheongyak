package kr.co.mycheongyak.common.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 검증된 JSON 객체를 기능에 필요한 입력 타입으로 변환합니다. */
@Component
public class ContractJsonRequest {
    private final StrictJsonRequest input;
    private final RequestSchemaValidator schemas;
    private final JsonMapper mapper;

    public ContractJsonRequest(StrictJsonRequest input, RequestSchemaValidator schemas, JsonMapper mapper) {
        this.input = input;
        this.schemas = schemas;
        this.mapper = mapper;
    }

    public <T> T read(HttpServletRequest request, Class<T> schema) {
        var object = input.readObject(request);
        schemas.validate(schema.getSimpleName(), object);
        try {
            return mapper.treeToValue(object, schema);
        } catch (JacksonException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
