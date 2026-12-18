package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.AnalysisCounts;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ProfileScore;
import kr.co.mycheongyak.eligibility.application.EligibilityMvpContract.ScoreResult;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** 회원·비회원 공통 분석의 구현 시작점입니다. 기존 비회원 v1 평가 경로와 분리합니다. */
@Service
public class MemberEligibilityService {
    private final AnnouncementQueryService announcements;
    private final ProfileAnswerReader answers;
    private final Clock clock;

    public MemberEligibilityService(AnnouncementQueryService announcements, ProfileAnswerReader answers,
                                    Clock clock) {
        this.announcements = announcements;
        this.answers = answers;
        this.clock = clock;
    }

    /** #192 회원 공급별 분석의 진입점으로 공고·공급·주택형 소속을 먼저 검증합니다. */
    public EligibilityResult analyzeSupply(AnalysisIdentity.Member member, long announcementId, long supplyId,
                                           Long housingModelId) {
        announcements.requireEligibilitySource(announcementId, supplyId, housingModelId);
        // TODO(박상민, #192): 로그인한 회원의 프로필로 선택한 공급 유형의 신청 자격을 판정합니다.
        //   - 입력: ProfileAnswerReader.findMemberAnswers의 회원 답변과 announcements.requireEligibilitySource가 돌려주는 값. 공고 Entity·Repository는 직접 읽지 않습니다.
        //   - 순서: 06-1 판단표로 정답 사례를 먼저 쓴 뒤, 공고일 기준 사실 → 가족 요건 → 배우자 명의를 붙입니다.
        //   - 정보 부족·근거 부족·미지원은 '자격 미충족'과 구분합니다. 기존 비회원 분석 결과는 바뀌면 안 됩니다.
        //   - 확인: ReferenceDateAcceptanceTest를 하나씩 활성화합니다.
        throw ApiException.notImplemented();
    }

    public AnalysisCounts summarize(AnalysisIdentity identity) {
        // TODO(박상민, #191): 지원할 수 있는 공고 수를 요약합니다.
        //   - 활성 공고를 나눠 읽고 본인·배우자 명의와 공급별 결과를 모읍니다. 공급이 여러 개여도 같은 공고는 한 번만 셉니다.
        //   - 미래 기준일 공고(PROJECTED_FUTURE)는 확정 후보와 따로 셉니다.
        //   - 판정 규칙은 #192를 다시 씁니다. 공고일 이후 처분은 보류, 현재 상태로 가정한 값은 '추정' 표시, 잔여세대 등 모집 유형과 가족 요건은 확인된 범위까지만 판정합니다.
        throw ApiException.notImplemented();
    }

    /** 대시보드(#194)가 쓰는 기본 가점의 공개 계약입니다. 공고를 읽지 않습니다. */
    public ProfileScore profileScore(AnalysisIdentity identity) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of("Asia/Seoul")));
        var profile = identity instanceof AnalysisIdentity.Member member
                ? answers.findMemberAnswers(member.memberId()).orElse(null) : null;
        return ProfileScoreCalculator.calculate(profile, today);
    }

    public ScoreResult score(AnalysisIdentity identity, long announcementId, long supplyId) {
        announcements.requireEligibilitySource(announcementId, supplyId, null);
        // TODO(박상민, #191): 선택한 공고·공급의 가점을 계산합니다(무주택 기간·부양가족·통장 가입기간).
        //   - 모든 항목이 확인되면 totalPoints만, 일부만 확인되면 partialConfirmedPoints만 채웁니다. 모르는 값을 0점으로 치지 않습니다.
        //   - 기혼자가 본인만 신청(ALONE)해도 배우자 통장 가산(50%)은 반영합니다.
        //   - 현재 상태로 가정한 항목은 assumedCurrentStateGroups에, 부족한 정보는 결과의 근거에 남깁니다.
        //   - 가점제를 적용하지 않는 공급은 NOT_APPLICABLE과 이유(notApplicableReason)를 돌려줍니다.
        //   - #194 대시보드가 쓸 profileScore(공고 없이 프로필만으로 계산)를 먼저 만들고 같은 계산을 씁니다. 2026-12-17 #191 합의이며 계약 문서는 아직 반영 전입니다.
        throw ApiException.notImplemented();
    }
}
