package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.EligibilityEvaluator;
import kr.co.mycheongyak.eligibility.domain.OptionalTestCatalog;
import kr.co.mycheongyak.eligibility.domain.RuleSetCatalog;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.HousingType;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.EligibilitySource;
import kr.co.mycheongyak.housing.application.EligibilitySource.RegulationStatus;
import kr.co.mycheongyak.housing.application.EligibilitySource.RemainingSupplyKind;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RemainingNoticeEvidenceTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Path FIXTURES = Path.of("fixtures");

    record Evidence(String scope, String profile, List<Notice> notices) {
    }

    record Notice(String number, String name, String date, String url, String sample, String section,
                  String region, String lawKey, String noticeKey, String basis, String assumption,
                  RegulationStatus speculative, RegulationStatus adjustment, List<Scenario> cases) {
        @Override
        public String toString() {
            return number + " " + name;
        }
    }

    record Scenario(String sido, boolean ownsHome, boolean householder, String status, String reason,
                    Map<String, String> checks) {
    }

    static List<Notice> notices() {
        return JSON.readValue(FIXTURES.resolve("remaining-notice-evidence.json").toFile(), Evidence.class).notices();
    }

    @Test
    void coversAllFiveCollectedNoticesExactlyOnce() {
        assertThat(notices()).extracting(Notice::number).containsExactlyInAnyOrder(
                "2026940007", "2026940273", "2026940275", "2026910314", "2026930047");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("notices")
    void comparesCollectedNoticeAndApplicationChecks(Notice notice) {
        var raw = JSON.readTree(FIXTURES.resolve(notice.sample()).toFile()).required(notice.section())
                .required("announcement");
        assertThat(raw.required("PBLANC_NO").asString()).isEqualTo(notice.number());
        assertThat(raw.required("HOUSE_NM").asString()).isEqualTo(notice.name());
        assertThat(raw.required("PBLANC_URL").asString()).isEqualTo(notice.url());
        assertThat(raw.required("RCRIT_PBLANC_DE").asString().replace("-", ""))
                .isEqualTo(notice.date().replace("-", ""));
        var regions = Map.of("서울", "SEOUL", "경기", "GYEONGGI", "인천", "INCHEON");
        assertThat(regions.get(raw.required("SUBSCRPT_AREA_CODE_NM").asString())).isEqualTo(notice.region());
        assertThat(notice.basis()).isNotBlank();
        assertThat(notice.assumption()).isNotBlank();
        assertThat(notice.cases()).isNotEmpty();

        var kind = switch (raw.required("HOUSE_SECD").asString()) {
            case "11" -> RemainingSupplyKind.OPTIONAL_SUPPLY;
            case "04" -> RemainingSupplyKind.POST_UNRANKED;
            case "06" -> RemainingSupplyKind.ILLEGAL_RESUPPLY;
            default -> throw new AssertionError(notice.number());
        };
        var source = source(notice, kind, 1, "original");
        var rules = new RuleSetCatalog();
        if (kind == RemainingSupplyKind.OPTIONAL_SUPPLY) {
            var example = notice.cases().getFirst();
            assertUnverified(evaluate(source, rules, example));
            rules = OptionalTestCatalog.registered(source, notice.number(), notice.noticeKey(),
                    notice.lawKey().replace(":REMAIN-OPTIONAL", ""));
            assertUnverified(evaluate(source(notice, kind, 2, "original"), rules, example));
            assertUnverified(evaluate(source(notice, kind, 1, "corrected"), rules, example));
        }
        for (var example : notice.cases()) {
            var result = evaluate(source, rules, example);
            assertThat(result.lawRuleSetKey()).isEqualTo(notice.lawKey());
            assertThat(result.noticeRuleSetKey()).isEqualTo(notice.noticeKey());
            assertThat(result.status()).isEqualTo(example.status());
            assertThat(result.reason()).isEqualTo(example.reason());
            assertThat(result.checks().stream().collect(Collectors.toMap(
                    ConditionCheck::conditionCode, ConditionCheck::status))).isEqualTo(example.checks());
            assertThat(result.checks()).filteredOn(check -> "UNKNOWN".equals(check.status()))
                    .allSatisfy(check -> assertThat(check.unknownCause()).isEqualTo(switch (check.conditionCode()) {
                        case "SUPPLY_ORDER_RESTRICTION" -> "OUT_OF_INPUT_SCOPE";
                        case "APPLICATION_RESIDENCE" -> "SOURCE_MISSING";
                        case "REWINNING_RESTRICTION" -> "RULE_NOT_VERIFIED";
                        default -> throw new AssertionError(check.conditionCode());
                    }));
            assertThat(result.receiptRouteScheduleIds()).isEmpty();
        }
    }

    private static void assertUnverified(EligibilityResult result) {
        assertThat(result.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.reason()).isEqualTo("RULE_NOT_VERIFIED");
        assertThat(result.noticeRuleSetKey()).isNull();
        assertThat(result.checks()).isEmpty();
    }

    private static EligibilitySource source(Notice notice, RemainingSupplyKind kind, long version, String fingerprint) {
        // 원본에 없는 민영 분류와 정정 버전은 판정 경계 검증에만 사용한다.
        return new EligibilitySource(1, version, "test-only:" + notice.number() + ":" + fingerprint,
                LocalDate.parse(notice.date()), notice.url(), notice.region(), "ACTIVE", "PRIVATE", null, 2,
                "GENERAL", null, List.of(), new EligibilitySource.Recruitment(
                        EligibilitySource.RecruitmentType.REMAINING, kind), HousingType.PRIVATE_APT,
                new EligibilitySource.RegulatedArea(notice.speculative(), notice.adjustment()));
    }

    private static EligibilityResult evaluate(EligibilitySource source, RuleSetCatalog rules, Scenario example) {
        var date = source.noticeDate();
        var applicant = mock(ProfileAnswersSnapshot.Applicant.class);
        when(applicant.birthDate()).thenReturn(LocalDate.of(1995, 1, 1));
        when(applicant.isHouseholder()).thenReturn(example.householder());
        when(applicant.ownsHome()).thenReturn(example.ownsHome());
        when(applicant.householdOwnedHomeCount()).thenReturn((short) (example.ownsHome() ? 1 : 0));
        when(applicant.householdMembersComplete()).thenReturn(true);
        when(applicant.ownedHomesComplete()).thenReturn(true);
        when(applicant.hasWinningHistory()).thenReturn(false);
        when(applicant.hasDisqualifiedWinCancellation()).thenReturn(false);
        when(applicant.ownedHomePreviously()).thenReturn(false);
        var dates = new ProfileAnswersSnapshot.ConfirmationDates(null, date, date, null, date, null, null);
        var residence = new ProfileAnswersSnapshot.Residence(example.sido(), null,
                ProfileAnswersSnapshot.OverseasStay.NO, null, true, null, null, null, null);
        var profile = new ProfileAnswersSnapshot(ProfileAnswersSnapshot.ApplyingWith.ALONE,
                ProfileAnswersSnapshot.MaritalStatus.SINGLE, applicant, dates, residence, null, null,
                List.of(), List.of(), List.of());
        var clock = Clock.fixed(date.atStartOfDay().toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        var service = new MemberEligibilityService(mock(AnnouncementQueryService.class), mock(ProfileAnswerReader.class),
                rules, new EligibilityEvaluator(rules), clock);
        return service.evaluate(source, profile, ApplicantRole.SELF, date, true);
    }
}
