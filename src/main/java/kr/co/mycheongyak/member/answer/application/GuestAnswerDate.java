package kr.co.mycheongyak.member.answer.application;

import kr.co.mycheongyak.common.ApiException;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** 비회원 생년월일과 청약통장 가입 기준일은 초기·확장 입력 모두 0001~9999년만 받습니다. */
public final class GuestAnswerDate {
    private GuestAnswerDate() {
    }

    public static LocalDate parse(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isString() || !value.asString().matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw ApiException.invalidRequest();
        }
        try {
            LocalDate date = LocalDate.parse(value.asString());
            if (date.getYear() == 0) {
                throw ApiException.invalidRequest();
            }
            return date;
        } catch (DateTimeParseException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
