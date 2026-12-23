package kr.co.mycheongyak.member.guest.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** 초안 요청 본문을 공용 JSON 검사에 통과시킨 뒤 요청의 v1·확장 답변 계약으로 검증합니다. */
@Component
class GuestAnswersRequest {
    private final GuestAnswersValidator validator;
    private final StrictJsonRequest json;
    private final ProfileAnswerValidator extended;

    GuestAnswersRequest(GuestAnswersValidator validator, StrictJsonRequest json, ProfileAnswerValidator extended) {
        this.validator = validator;
        this.json = json;
        this.extended = extended;
    }

    GuestAnswers read(HttpServletRequest request) {
        // TODO(심민승, #250): 초기·확장 검증기가 같은 표본에 같은 판정을 내리는지 매개변수화 테스트로 비교합니다.
        var answers = json.readObject(request);
        if (isFirstIntegrationShape(answers)) {
            return validator.validate(answers);
        }
        extended.validateGuest(answers);
        return new GuestAnswers(answers);
    }
    private static boolean isFirstIntegrationShape(JsonNode answers) {
        return Set.of("birthDate", "residence", "subscriptionAccount", "firstTimeBuyer").containsAll(answers.propertyNames())
                && Set.of("type", "qualifyingJoinedOn", "recognizedAmountWon")
                    .containsAll(answers.path("subscriptionAccount").propertyNames())
                && Set.of("current", "continuousSince", "overseasStayExceeded")
                    .containsAll(answers.path("residence").propertyNames());
    }
}
