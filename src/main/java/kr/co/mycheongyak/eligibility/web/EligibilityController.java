package kr.co.mycheongyak.eligibility.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.ApiInput;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * 비회원 자격 분석 API({@code POST /api/v1/announcements/{id}/supplies/{id}/eligibility}) 스캐폴딩입니다. 담당: 박상민(자격 분석).
 *
 * <h2>이 API가 하는 일(구현 목표)</h2>
 * 브라우저 쿠키로 찾은 비회원 임시 답변과, 공고·공급의 공식 정보를 비교해 조건별로
 * MET(충족)·NOT_MET(미충족)·NOT_ANSWERED(미답변)·UNKNOWN(판단 불가)을 알려 줍니다.
 * 1차 통합에서 종합 status는 항상 {@code NEEDS_REVIEW}(최종 판단은 사용자가 공식 공고로 확인)입니다.
 *
 * <h2>잘못된 판정을 막는 핵심 원칙</h2>
 * <ul>
 *   <li>근거가 없거나 입력이 모호하면 NOT_MET이 아니라 UNKNOWN입니다. "자격 없음"으로 잘못 단정하면
 *       사용자가 신청 기회를 놓칠 수 있어, 모를 때는 모른다고 말합니다.</li>
 *   <li>사용자가 답하지 않은 항목(생략)은 NOT_ANSWERED, 값이 null로 온 항목은 UNKNOWN입니다(06 청약 규칙 151행 근거).</li>
 *   <li>판단 기준일은 사용자가 요청한 날짜가 아니라 공식 공고일(EligibilitySource.noticeDate)입니다.
 *       예: S03 공고일 2026-11-13 기준, 서울 거주 시작일 2024-11-13과 그다음 날의 결과가 달라지는지 확인합니다.</li>
 *   <li>공고가 공식 취소되었으면 reason은 NOTICE_CANCELED, 그 밖의 출처 미확인은 조건을 평가하지 않고
 *       MISSING_NOTICE_EVIDENCE입니다(OpenAPI reason 설명, S06 기대값).</li>
 * </ul>
 *
 * <h2>지금 상태</h2>
 * 경로 ID와 쿼리 키 검증, 그리고 보안 필터(Origin·CSRF·no-store)는 동작하고, 분석 자체는 501입니다.
 * 개발 프로필에서만 켜지는 이유는 {@code AnnouncementListController} 설명과 같습니다.
 */
@RestController
@Profile(ScaffoldingProfiles.DEVELOPMENT)
public class EligibilityController {
    /**
     * 자격 분석 요청의 입력을 검증해 {@link Query}를 만든 뒤 분석을 요청합니다.
     *
     * <p>입출력 예: {@code POST /api/v1/announcements/1024/supplies/2048/eligibility?housingModelId=4096}
     * → Query(1024, 2048, 4096). housingModelId를 생략하면 null이 들어갑니다. ID가 숫자가 아니거나 0 이하면 400입니다.
     *
     * @param announcementId 경로의 공고 ID 문자열
     * @param supplyId 경로의 공급 ID 문자열
     * @param request 쿼리 문자열(housingModelId)을 읽기 위한 요청
     * @return 조건별 분석 결과. 현재는 구현 전이라 항상 예외
     * @throws ApiException 잘못된 입력은 400, 올바르면 현재 501
     *
     * TODO [자격 1] 분석 요청을 GuestDraftService → AnnouncementQueryService 순서로 검증한다.
     * TODO [자격 2] 공고 상태·개정·검증된 규칙으로 조건별 Result를 조립한다.
     * GuidedFixtureContractTest의 fixtures/s03.json 기대값을 바탕으로 신규 EligibilityEvaluatorTest·EligibilityApiTest를 작성해 실제 평가기를 연결한다.
     */
    @PostMapping("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility")
    public Result analyzeGuestEligibility(@PathVariable String announcementId, @PathVariable String supplyId,
                                          HttpServletRequest request) {
        ApiInput.queryKeys(request, Set.of("housingModelId"));
        String model = request.getParameter("housingModelId");
        var query = new Query(ApiInput.id(announcementId), ApiInput.id(supplyId),
                model == null ? null : ApiInput.id(model));
        return analyze(query);
    }

    // 구현 안내(근거: docs/TEAM_PREPARATION.md 작업 표 "자격 분석", 06 청약 규칙, OpenAPI analyzeGuestEligibility)
    //  관련 클래스(신규): eligibility/application/EligibilityService, eligibility/domain/EligibilityEvaluator, RuleSetCatalog
    //  다른 도메인 사용 규칙: GuestDraftService·AnnouncementQueryService 같은 application 계층만 부른다(Repository 직접 사용 금지, ArchitectureTest).
    //  [자격 1] 순서가 중요한 이유: 개인 데이터부터 확인해야 "남의 공고 정보만 보고 응답"하는 일이 없다.
    //   1) 쿠키로 유효한 임시 답변을 찾는다. 없거나 만료면 GuestDraftService의 404(GUEST_DRAFT_NOT_FOUND)를 그대로 따른다.
    //   2) requireEligibilitySource로 공고·공급(·주택형) 소속과 revision·기준일을 받는다. 다른 공고 소속이면 404.
    //   3) 공식 취소·출처 미확인이면 조건 평가 없이 분기한다(출처 미확인은 빈 checks).
    //  [자격 2]
    //   4) 공고 기준일과 지문(fingerprint)으로 검증된 규칙 집합(lawRuleSetKey·noticeRuleSetKey)을 고른다. 검증 안 된 조건은 켜지 않는다.
    //   5) 답변 상태(생략/null/값)와 공고 근거로 조건별 ConditionCheck를 만든다. 근거 부족은 UNKNOWN + unknownCause.
    //   6) OpenAPI reason 설명의 우선순위(미지원 공급 → 공고 근거 누락 → 검증 규칙 없음 → 필수 입력 부족 → 부분 검증)로 reason을 고르고, announcementRevision에 분석에 쓴 공고 버전을 기록한다(같은 버전 반복 요청은 같은 결과).
    //  처음에는 EligibilitySource·GuestAnswers 가상 값(Mock)으로 평가기를 먼저 개발하고, 제공자 구현이 끝나면 실제 연결로 바꾼다.
    //  작성할 테스트: EligibilityEvaluatorTest(단위, 경계값), EligibilityServiceTest(Mock), EligibilityApiTest(통합)
    //   - S03: 서울 거주 시작일 경계, 예치금 3,000,000원/2,999,999원, 종합 NEEDS_REVIEW·순위 UNKNOWN·후보 빈 배열
    //   - 최신 답변 반영, 같은 버전 반복, 출처 미확인 빈 checks, 잘못된 공급 소속 404
    //  완료 기준: 위 테스트 통과 + GuidedFixtureContractTest의 [자격 2] 표시 자리 연결.
    private Result analyze(Query query) {
        throw ApiException.notImplemented();
    }

    /** 검증된 분석 요청. housingModelId는 선택이라 null을 허용하는 {@code Long}(대문자)입니다. */
    public record Query(long announcementId, long supplyId, Long housingModelId) { }

    /**
     * 분석 응답. 필드 이름과 의미는 OpenAPI의 응답 스키마와 1:1로 맞춥니다.
     * 1차 통합 계약에서 score는 항상 null, rankGroup은 UNKNOWN입니다(가점 계산은 범위 밖). 0점과 "계산 안 함"은 다른 뜻이라 0으로 채우지 않습니다.
     */
    public record Result(String announcementId, String supplyId, String housingModelId,
                         List<String> receiptRouteScheduleIds, LocalDate referenceDate, String officialUrl,
                         String status, String reason, List<ConditionCheck> checks, long announcementRevision,
                         String lawRuleSetKey, String noticeRuleSetKey, String rankGroup, String priorityGroup,
                         Integer score) { }

    /** 조건 하나의 판정. status가 UNKNOWN이면 unknownCause에 왜 판단할 수 없었는지 적습니다. */
    public record ConditionCheck(String conditionCode, String label, String scope, String status, String reason,
                                 String evidenceUrl, String unknownCause) { }
}
