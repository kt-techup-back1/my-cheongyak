package kr.co.mycheongyak;

import kr.co.mycheongyak.eligibility.application.MemberEligibilityService;
import kr.co.mycheongyak.member.guest.application.AnalysisIdentity;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class AnnouncementScoreIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        FirstIntegrationTest.configure(registry, POSTGRES, true);
    }

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
        new JdbcTemplate(dataSource).update("update announcement set housing_type = 'PRIVATE_APT' where id = 1024");
    }

    @LocalServerPort int port;
    @MockitoSpyBean Clock clock;
    @Autowired JdbcTemplate jdbc;
    @Autowired MemberEligibilityService service;

    @Test
    void scoreSeparatesConfirmedTotalAndPartialPoints() throws Exception {
        // Given: 문래 공고일에 무주택 6년, 부양가족 0명이고 통장 인정 가입일만 미확인이다.
        at("2026-12-18T15:00:00Z");
        long member = insertMember();
        jdbc.update("update member_profile set account_qualifying_joined_on = null where member_id = ?", member);

        // When: 다른 회원의 완전한 프로필이 있어도 요청자의 답변만 사용한다.
        long other = insertMember();
        var result = score(member, 1024, 2050, 200);

        // Then: 무주택 14점과 부양가족 5점만 확인된다.
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").asInt()).isEqualTo(19);
        assertThat(result.required("scoreCompleteness").asString()).isEqualTo("PARTIAL");
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-ACCOUNT");
        assertThat(result.required("assumedCurrentStateGroups").values()).extracting(JsonNode::asString)
                .contains("HOUSEHOLD").doesNotContain("SUBSCRIPTION");
        assertThat(result.required("improvementHints").values()).extracting(n -> n.required("conditionCode").asString())
                .contains("POINT-ACCOUNT");
        assertThat(score(other, 1024, 2050, 200).required("totalPoints").asInt()).isEqualTo(26);
    }

    @Test
    void usesNoticeDateAndKeepsProfileScoreIndependent() throws Exception {
        at("2026-12-18T15:00:00Z");
        long member = insertMember();
        var caller = new AnalysisIdentity.Member(member);
        var basic = service.profileScore(caller);
        assertThat(basic.totalPoints()).isEqualTo(27);

        var general = score(member, 1024, 2050, 200);
        assertThat(general.required("referenceDate").asString()).isEqualTo("2026-11-13");
        assertThat(general.required("totalPoints").asInt()).isEqualTo(26);
        assertThat(general.required("scoreCompleteness").asString()).isEqualTo("CONFIRMED");
        assertThat(general.required("partialConfirmedPoints").isNull()).isTrue();
        assertThat(general.required("officialUrl").asString()).startsWith("https://");
        assertThat(general.required("ruleVersion").asString()).isNotBlank();
        assertThat(general.required("assumedCurrentStateGroups").values()).extracting(JsonNode::asString)
                .contains("HOUSEHOLD", "SUBSCRIPTION");

        var multiChild = score(member, 1024, 2052, 200);
        assertThat(multiChild.required("status").asString()).isEqualTo("NOT_APPLICABLE");
        assertThat(multiChild.required("notApplicableReason").asString()).isNotBlank();
        assertThat(multiChild.required("totalPoints").isNull()).isTrue();
        assertThat(multiChild.required("items").values()).isEmpty();
        assertThat(service.profileScore(caller)).isEqualTo(basic);
    }

    @Test
    void rejectsSupplyFromAnotherAnnouncement() throws Exception {
        score(insertMember(), 1026, 2050, 404);
    }

    @Test
    void futureNoticeNeedsReviewEvenWhenAllPointsCanBeCalculated() throws Exception {
        at("2026-11-12T14:59:59Z");
        var result = score(insertMember(), 1024, 2050, 200);
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("scoreCompleteness").asString()).isEqualTo("CONFIRMED");
        assertThat(result.required("rank").asString()).isEqualTo("UNKNOWN");
        assertThat(result.required("improvementHints").values()).extracting(h -> h.required("conditionCode").asString())
                .contains("FUTURE_REFERENCE_DATE");
    }

    @Test
    void reportsCommonRankAndVerifiedDepositGap() throws Exception {
        at("2026-11-12T15:00:00Z");
        long member = insertMember();
        jdbc.update("""
                update member_profile set household_confirmed_on='2026-11-13', housing_confirmed_on='2026-11-13',
                    subscription_confirmed_on='2026-11-13' where member_id=?
                """, member);
        var first = score(member, 1024, 2050, 200);
        assertThat(first.required("rank").asString()).isEqualTo("FIRST");
        assertThat(first.required("status").asString()).isEqualTo("AVAILABLE");

        jdbc.update("update member_profile set account_deposit_won=2999999 where member_id=?", member);
        var second = score(member, 1024, 2050, 200);
        assertThat(second.required("rank").asString()).isEqualTo("SECOND");
        assertThat(second.required("improvementHints").values())
                .filteredOn(h -> "SUBSCRIPTION_ACCOUNT_AMOUNT".equals(h.required("conditionCode").asString()))
                .singleElement().satisfies(h -> {
                    assertThat(h.required("currentValue").asString()).isEqualTo("2999999");
                    assertThat(h.required("targetValue").asString()).isEqualTo("3000000");
                    assertThat(h.required("summary").asString()).contains("1원");
                });
    }

    @Test
    void acceptsValidatedGuestButRejectsAnonymousCaller(@Autowired GuestDraftService drafts,
                                                       @Autowired GuestAnswersValidator validator) throws Exception {
        at("2026-11-12T15:00:00Z");
        var draft = drafts.create(validator.validate(new JsonMapper().readTree("{}")), null);
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + "/api/v1/announcements/1024/supplies/2050/score"))
                .header("Origin", "http://localhost:8080").POST(HttpRequest.BodyPublishers.noBody());
        var client = HttpClient.newHttpClient();
        assertThat(client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);

        var response = client.send(request.header("Cookie", GuestDraftService.COOKIE_NAME + "=" + draft.token()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        var result = new JsonMapper().readTree(response.body());
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").isNull()).isTrue();
        assertThat(result.required("missingItemCodes").values()).hasSize(3);
    }

    @Test
    void doesNotScoreCanceledNotice() throws Exception {
        var result = score(insertMember(), 1025, 2059, 200);
        assertThat(result.required("status").asString()).isEqualTo("NEEDS_REVIEW");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("officialUrl").isNull()).isTrue();
    }

    @Test
    void elderSupplyKeepsParentAndExcludesSpouseAccountBonus() throws Exception {
        at("2026-11-12T15:00:00Z");
        long member = insertMember();
        jdbc.update("update member_profile set marital_status='MARRIED', household_size=3 where member_id=?", member);
        jdbc.update("""
                insert into member_profile_spouse (member_id, married_on, same_resident_register_as_applicant,
                    birth_date, owns_home, owned_home_previously, has_winning_history, account_has_account,
                    account_type, account_qualifying_joined_on, account_opened_on, account_was_used_for_winning)
                values (?, '2021-01-01', true, '1991-01-01', false, false, false, true,
                    'HOUSING_SUBSCRIPTION_SAVINGS', '2024-11-13', '2024-11-13', false)
                """, member);
        jdbc.update("""
                insert into member_household_member (member_id, member_key, sort_order, relationship, birth_date,
                    owns_home, owns_home_previously, joined_household_on, same_resident_register, registered_with,
                    actually_residing_together, is_unmarried, spouse_owns_home, overseas_stay_exceeded)
                values (?, 'parent', 0, 'LINEAL_ASCENDANT', '1956-01-01', false, false, '2023-11-13',
                    true, 'APPLICANT', true, true, false, 'NO')
                """, member);

        // 무주택 14점, 배우자와 부모 1명 15점, 통장 7점. 일반공급에만 배우자 3점 가산.
        assertThat(score(member, 1024, 2054, 200).required("totalPoints").asInt()).isEqualTo(36);
        assertThat(score(member, 1024, 2050, 200).required("totalPoints").asInt()).isEqualTo(39);
    }

    @Test
    void holdsHomeScoreWhenDisposalWasAfterNotice() throws Exception {
        at("2026-12-18T15:00:00Z");
        long member = insertMember();
        jdbc.update("update member_profile set owned_home_previously=true, disposed_home_on='2026-11-14' where member_id=?",
                member);
        var result = score(member, 1024, 2050, 200);
        assertThat(result.required("missingItemCodes").values()).extracting(JsonNode::asString)
                .containsExactly("POINT-HOME");
        assertThat(result.required("totalPoints").isNull()).isTrue();
        assertThat(result.required("partialConfirmedPoints").asInt()).isEqualTo(12);
    }

    private void at(String instant) {
        var zone = ZoneId.of("Asia/Seoul");
        doReturn(Clock.fixed(Instant.parse(instant), zone)).when(clock).withZone(zone);
    }

    private long insertMember() {
        long id = jdbc.queryForObject("insert into member (created_at, updated_at) values (now(), now()) returning id",
                Long.class);
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at, marital_status, applying_with, birth_date,
                    is_householder, owns_home, owned_home_previously, household_members_complete, household_owned_home_count,
                    owned_homes_complete, household_confirmed_on, housing_confirmed_on, subscription_confirmed_on,
                    current_sido_code, continuous_sido_code, continuous_sido_since, overseas_stay_exceeded,
                    account_has_account, account_type, account_qualifying_joined_on, account_opened_on,
                    account_deposit_won, account_was_used_for_winning, has_winning_history, household_size, child_count)
                values (?, 0, now(), 'SINGLE', 'ALONE', '1990-01-01', true, false, false, true, 0, true,
                    '2026-11-12', '2026-11-12', '2026-11-12', '11', '11', '2020-01-01', 'NO',
                    true, 'HOUSING_SUBSCRIPTION_SAVINGS', '2020-12-01', '2020-12-01', 3000000, false, false, 1, 0)
                """, id);
        return id;
    }

    private JsonNode score(long member, long notice, long supply, int expectedStatus) throws Exception {
        String token = FirstIntegrationTest.sessionToken(jdbc, member, "USER");
        var url = "http://localhost:" + port + "/api/v1/announcements/" + notice + "/supplies/" + supply + "/score";
        var request = HttpRequest.newBuilder(URI.create(url)).header("Origin", "http://localhost:8080")
                .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.noBody()).build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(expectedStatus);
        assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-store");
        return new JsonMapper().readTree(response.body());
    }
}
