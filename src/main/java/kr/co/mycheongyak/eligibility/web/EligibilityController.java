package kr.co.mycheongyak.eligibility.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.eligibility.application.EligibilityResult;
import kr.co.mycheongyak.eligibility.application.EligibilityService;
import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

/**
 * 비회원 자격 분석 API({@code POST /api/v1/announcements/{id}/supplies/{id}/eligibility})입니다. 담당: 박상민(자격 분석).
 *
 * <h2>자격 분석</h2>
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
 * 비회원 입력과 같은 설정({@code my-cheongyak.guest.api-enabled})으로 열며, 인증된 회원 요청은 회원 분석 서비스로 전달합니다.
 */
@RestController
@ConditionalOnProperty(name = "my-cheongyak.guest.api-enabled", havingValue = "true")
public class EligibilityController {
    private final EligibilityService service;
    private final MemberEligibilityService members;

    public EligibilityController(EligibilityService service, MemberEligibilityService members) {
        this.service = service;
        this.members = members;
    }

    /**
     * 자격 분석 요청의 입력을 검증해 서비스에 넘깁니다.
     *
     * <p>입출력 예: {@code POST /api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101}.
     * housingModelId를 생략하면 null이 들어갑니다. ID가 숫자가 아니거나 0 이하면 400입니다.
     *
     * @param announcementId 경로의 공고 ID 문자열
     * @param supplyId 경로의 공급 ID 문자열
     * @param member 인증된 회원 또는 비회원 요청에서 null
     * @param token 임시 입력 쿠키(없으면 null)
     * @param request 주택형과 회원의 신청 명의(applicant)를 읽기 위한 요청
     * @return 조건별 근거와 종합 상태를 담은 분석 결과
     */
    @PostMapping("/api/v1/announcements/{announcementId}/supplies/{supplyId}/eligibility")
    public EligibilityResult analyzeGuestEligibility(@PathVariable String announcementId,
            @PathVariable String supplyId,
            @AuthenticationPrincipal AuthenticatedMember member,
            @CookieValue(name = GuestDraftService.COOKIE_NAME, required = false) String token,
            HttpServletRequest request) {
        ApiInput.queryKeys(request, member == null ? Set.of("housingModelId") : Set.of("housingModelId", "applicant"));
        String model = ApiInput.queryValue(request, "housingModelId");
        long noticeId = ApiInput.id(announcementId);
        long noticeSupplyId = ApiInput.id(supplyId);
        Long modelId = model == null ? null : ApiInput.id(model);
        if (member != null) {
            var role = switch (ApiInput.queryValue(request, "applicant")) {
                case null -> ApplicantRole.SELF;
                case "SELF" -> ApplicantRole.SELF;
                case "SPOUSE" -> ApplicantRole.SPOUSE;
                default -> throw ApiException.invalidRequest();
            };
            return members.analyzeSupply(new AnalysisIdentity.Member(member.memberId()), noticeId, noticeSupplyId,
                    modelId, role);
        }
        return service.analyze(noticeId, noticeSupplyId, modelId, token);
    }
}
