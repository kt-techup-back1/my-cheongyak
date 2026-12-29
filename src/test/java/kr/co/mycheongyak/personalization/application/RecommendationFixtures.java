package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.DeferralCause;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.EvaluationBasis;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult.Applicant;
import kr.co.mycheongyak.eligibility.application.SupplyEligibilityResult.Check;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateComplex;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateModel;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateNotice;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateQuantity;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.CandidateSupply;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 맞춤 추천 단위 테스트가 함께 쓰는 공고와 자격 결과 대역입니다. 자격 규칙은 계산하지 않습니다. */
final class RecommendationFixtures {
    static final LocalDate TODAY = LocalDate.of(2026, 12, 24);
    static final LocalDate NOTICE_DATE = LocalDate.of(2026, 12, 20);

    private RecommendationFixtures() {
    }

    static NoticeBuilder notice(long id) {
        return new NoticeBuilder(id);
    }

    /** 공급 ID는 {@code 공고 ID × 10 + 순번}, 주택형은 공급마다 하나이고 ID는 공급 ID와 같습니다. */
    static final class NoticeBuilder {
        private final long id;
        private String title = "공고";
        private String region = "SEOUL";
        private LocalDate noticeDate = NOTICE_DATE;
        private HousingType housingType = HousingType.PRIVATE_APT;
        private RecruitmentType recruitmentType = RecruitmentType.MAIN;
        private String area = "59.9";
        private List<String> supplyTypes = List.of("GENERAL");
        private final List<OfficialSchedule> schedules = new ArrayList<>();
        private final List<CandidateComplex> complexes = new ArrayList<>();

        private NoticeBuilder(long id) {
            this.id = id;
        }

        NoticeBuilder title(String value) {
            title = value;
            return this;
        }

        NoticeBuilder region(String value) {
            region = value;
            return this;
        }

        NoticeBuilder noticeDate(LocalDate value) {
            noticeDate = value;
            return this;
        }

        NoticeBuilder housing(HousingType housing, RecruitmentType recruitment) {
            housingType = housing;
            recruitmentType = recruitment;
            return this;
        }

        NoticeBuilder area(String value) {
            area = value;
            return this;
        }

        NoticeBuilder supplies(String... types) {
            supplyTypes = List.of(types);
            return this;
        }

        NoticeBuilder receipt(LocalDate startsOn, LocalDate endsOn) {
            schedules.add(new OfficialSchedule(id, title, id * 100 + schedules.size(), null, "RECEIPT",
                    startsOn, endsOn, null, region));
            return this;
        }

        /** 좌표가 null이면 위치 미확인 단지입니다. */
        NoticeBuilder complex(long complexId, String name, String latitude, String longitude) {
            complexes.add(new CandidateComplex(complexId, name, null,
                    latitude == null ? null : new BigDecimal(latitude),
                    longitude == null ? null : new BigDecimal(longitude)));
            return this;
        }

        CandidateNotice build() {
            var supplies = new ArrayList<CandidateSupply>();
            var models = new ArrayList<CandidateModel>();
            for (int i = 0; i < supplyTypes.size(); i++) {
                long supplyId = supplyId(id, i);
                supplies.add(new CandidateSupply(supplyId, supplyTypes.get(i)));
                models.add(new CandidateModel(supplyId, null, area == null ? null : new BigDecimal(area), null,
                        List.of(new CandidateQuantity(supplyId, 10, "CONFIRMED"))));
            }
            return new CandidateNotice(id, 1, "fingerprint", region, noticeDate, title, "https://example.com/" + id,
                    "ACTIVE", "PRIVATE", null, recruitmentType == RecruitmentType.REMAINING ? "UNKNOWN" : null,
                    housingType, recruitmentType, supplies, models, schedules, complexes, null);
        }
    }

    static long supplyId(long noticeId, int index) {
        return noticeId * 10 + index;
    }

    static SupplyEligibilityResult met(long noticeId, int supply) {
        return result(noticeId, supply, Applicant.SELF, "MET", EvaluationBasis.CONFIRMED, List.of(), List.of());
    }

    static SupplyEligibilityResult notMet(long noticeId, int supply) {
        return result(noticeId, supply, Applicant.SELF, "NOT_MET", EvaluationBasis.CONFIRMED, List.of(), List.of());
    }

    static SupplyEligibilityResult review(long noticeId, int supply, DeferralCause... causes) {
        return result(noticeId, supply, Applicant.SELF, "NEEDS_REVIEW", EvaluationBasis.CONFIRMED,
                List.of(causes), List.of());
    }

    static SupplyEligibilityResult result(long noticeId, int supply, Applicant role, String status,
                                    EvaluationBasis basis, List<DeferralCause> causes, List<Check> checks) {
        long supplyId = supplyId(noticeId, supply);
        return new SupplyEligibilityResult(supplyId, supplyId, role, status, "FIXTURE", NOTICE_DATE, basis, causes,
                List.of(AssumedGroup.HOUSING), checks);
    }

    /** #316에서 합의한 수량 미확인 결과입니다. */
    static SupplyEligibilityResult quantityUnconfirmed(long noticeId, int supply, EvaluationBasis basis) {
        return new SupplyEligibilityResult(supplyId(noticeId, supply), supplyId(noticeId, supply), Applicant.SELF,
                "NEEDS_REVIEW", "SUPPLY_QUANTITY_UNCONFIRMED", NOTICE_DATE, basis,
                List.of(DeferralCause.NOTICE_DATA_MISSING), List.of(), List.of());
    }
}
