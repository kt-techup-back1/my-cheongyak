package kr.co.mycheongyak;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.answer.application.ProfileAnswerValidator;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestAnswersValidator;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.application.MemberProfileService.DraftImport;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImport;
import kr.co.mycheongyak.member.profile.persistence.ProfileDraftImportRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class GuestDraftImportIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final String ORIGIN = "http://localhost:8080";
    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "mycheongyak-integration";
    private static final String OVERWRITE = """
            {"consent":true,"overwriteExisting":true,"revision":0}
            """;

    private static final String CREATE = """
            {"consent":true,"overwriteExisting":false}
            """;
    private static final JsonNode ANSWERS = JSON.readTree("""
            {"ownsHome":false,"preferences":{"preferredRegions":["SEOUL"],
            "facilityCategories":["PARK"],"preferredHousingTypes":["PRIVATE_APT"]}}
            """);

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.privacy.family-profile-collection-enabled", () -> false);
        properties.add("my-cheongyak.privacy.sensitive-profile-collection-enabled", () -> false);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        properties.add("my-cheongyak.jwt.issuer", () -> ISSUER);
        properties.add("my-cheongyak.jwt.audience", () -> AUDIENCE);
        properties.add("my-cheongyak.jwt.secret-base64", () -> TestJwtKey.BASE64);
    }

    @BeforeAll
    static void setupAnnouncement(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
    }

    @LocalServerPort
    int port;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ProfileAnswerValidator validator;
    @Autowired
    GuestAnswersValidator guestValidator;
    @MockitoSpyBean
    GuestDraftService drafts;
    @MockitoSpyBean
    MemberAccountAccess accounts;
    @MockitoSpyBean
    ProfileDraftImportRepository imports;

    // MANDATORY 서비스의 검증·실패 주입은 트랜잭션 프록시 내부의 spy에만 적용합니다.
    private GuestDraftService draftSpy;
    private MemberAccountAccess accountSpy;

    private final UUID key = UUID.randomUUID();

    @BeforeEach
    void prepare() {
        draftSpy = AopTestUtils.getUltimateTargetObject(drafts);
        accountSpy = AopTestUtils.getUltimateTargetObject(accounts);
        jdbc.update("delete from guest_draft");
    }

    static Stream<JsonNode> scenarios() throws IOException {
        try (var input = GuestDraftImportIntegrationTest.class.getResourceAsStream("/fixtures/s07-profile-import.json")) {
            var cases = JSON.readTree(input).path("scenarios");
            assertThat(cases.size()).isEqualTo(8);
            return cases.valueStream();
        }
    }

    @ParameterizedTest
    @MethodSource("scenarios")
    void draftImportMatchesS07(JsonNode scenario) throws Exception {
        var member = member();
        var before = scenario.path("profileRevisionBefore");
        if (before.isIntegralNumber()) {
            seedProfile(member, before.longValue());
        }
        var completed = scenario.path("completedBodyForSameKey");
        if (completed.isObject()) {
            var request = new DraftImport(completed.path("overwriteExisting").asBoolean(),
                    completed.path("revision").isIntegralNumber() ? completed.path("revision").longValue() : null);
            jdbc.update("""
                    insert into profile_draft_import(member_id, idempotency_key, request_hash, completed_at)
                    values (?, ?, ?, now())
                    """, member.id(), key.toString(), request.requestHash());
        }
        String token = scenario.path("draftExists").asBoolean() ? draft() : null;
        var original = state(member);
        var response = send(member, token, scenario.path("body").toString());
        var expected = scenario.path("expected");
        assertThat(response.statusCode()).as(scenario.path("id").asString()).isEqualTo(expected.path("status").asInt());
        assertCookie(response, expected.path("expireCookie").asBoolean());
        var body = JSON.readTree(response.body());
        if (expected.has("error")) {
            assertThat(body.path("code").asString()).isEqualTo(expected.path("error").asString());
        } else {
            assertThat(body.required("revision").longValue()).isEqualTo(revision(member));
        }
        if (expected.has("profileRevisionAfter")) {
            assertThat(revision(member)).isEqualTo(expected.path("profileRevisionAfter").longValue());
        }
        if (expected.path("writes").asInt() == 0) {
            assertThat(state(member)).isEqualTo(original);
        } else {
            assertSaved(member, before.isIntegralNumber());
            var order = inOrder(accountSpy, imports, draftSpy);
            order.verify(accountSpy).lock(member.id());
            order.verify(imports).findByMemberIdAndIdempotencyKey(member.id(), key.toString());
            order.verify(draftSpy).requireActiveAnswersForImport(token);
            order.verify(imports).save(any(ProfileDraftImport.class));
            order.verify(draftSpy).deleteImportedDraft(token);
        }
        if (completed.isObject()) {
            verify(draftSpy, never()).requireActiveAnswersForImport(any());
        }
        assertThat(draftCount()).isEqualTo(expected.path("draftExists").asBoolean() ? 1 : 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unbornChildCount", "householdSize"})
    void blockedDraftIsRejectedBeforeOverwriteConflict(String field) throws Exception {
        var member = member();
        seedProfile(member, 0);
        // 수집 설정이 변경되기 전에 보관된 초안을 재현합니다.
        var answers = JSON.createObjectNode().put(field, 1);
        String token = drafts.create(new GuestAnswers(answers), null).token();
        var before = state(member);

        var response = send(member, token, CREATE);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
        assertCookie(response, false);
        assertThat(state(member)).isEqualTo(before);
        var order = inOrder(accountSpy, imports, draftSpy);
        order.verify(accountSpy).lock(member.id());
        order.verify(imports).findByMemberIdAndIdempotencyKey(member.id(), key.toString());
        order.verify(draftSpy).requireActiveAnswersForImport(token);
    }

    @Test
    void automaticImportRequiresExplicitConsent() throws Exception {
        var member = member();
        var token = draft();
        var before = state(member);
        var response = send(member, token, """
                {"consent":false,"overwriteExisting":false}
                """);
        assertThat(response.statusCode()).isEqualTo(400);
        assertCookie(response, false);
        assertThat(state(member)).isEqualTo(before);
        verify(accountSpy, never()).lock(member.id());
    }

    @Test
    void missingDraftWithoutCompletionIsNotAReplay() throws Exception {
        var member = member();
        var response = send(member, null, CREATE);
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
        assertCookie(response, false);
        assertThat(state(member)).isEmpty();
    }

    @Test
    void replayPreservesNewDraftAndReturnsCurrentProfile() throws Exception {
        var member = member();
        var first = send(member, draft(), CREATE);
        assertThat(first.statusCode()).isEqualTo(200);
        assertCookie(first, true);
        jdbc.update("update member_profile set revision = revision + 1 where member_id = ?", member.id());
        String fresh = draft();
        var before = state(member);
        var replay = send(member, fresh, CREATE);
        assertThat(replay.statusCode()).isEqualTo(200);
        assertCookie(replay, false);
        assertThat(JSON.readTree(replay.body()).path("revision").longValue()).isEqualTo(revision(member));
        assertThat(state(member)).isEqualTo(before);
        assertThat(drafts.get(fresh).answers().json()).isEqualTo(ANSWERS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void concurrentImportsCommitOnce(boolean sameMember) throws Exception {
        var first = member();
        var second = sameMember ? first : member();
        String token = draft();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var calls = Stream.of(first, second).map(user -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return send(user, token, CREATE);
            })).toList();
            var a = calls.get(0).get(30, TimeUnit.SECONDS);
            var b = calls.get(1).get(30, TimeUnit.SECONDS);
            assertThat(List.of(a.statusCode(), b.statusCode())).containsExactlyInAnyOrder(200, sameMember ? 200 : 404);
            boolean firstCommitted = a.headers().firstValue("Set-Cookie").isPresent();
            var winner = firstCommitted ? first : second;
            assertCookie(a, firstCommitted);
            assertCookie(b, !firstCommitted);
            assertSaved(winner, false);
            assertThat(revision(winner)).isZero();
            assertThat(draftCount()).isZero();
            if (!sameMember) {
                var loser = winner == first ? second : first;
                assertThat(state(loser)).isEmpty();
                var error = winner == first ? b : a;
                assertThat(JSON.readTree(error.body()).path("code").asString()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failureRollsBackProfilePreferencesCompletionAndDraft(boolean deletionFailure) throws Exception {
        var member = member();
        seedProfile(member, 0);
        String token = draft();
        var before = state(member);
        if (deletionFailure) {
            doThrow(ApiException.stateConflict()).when(draftSpy).deleteImportedDraft(token);
        } else {
            doThrow(ApiException.stateConflict()).when(imports).save(any(ProfileDraftImport.class));
        }
        var response = send(member, token, OVERWRITE);
        assertThat(response.statusCode()).isEqualTo(409);
        assertCookie(response, false);
        verify(imports).save(any(ProfileDraftImport.class));
        if (deletionFailure) {
            verify(draftSpy).deleteImportedDraft(token);
        }
        assertThat(state(member)).isEqualTo(before);
        assertThat(drafts.get(token).answers().json()).isEqualTo(ANSWERS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{\"qualifyingIncomeTaxPaymentYears\":5}"})
    void overwriteAcceptsLegacyFirstTimeBuyer(String firstTimeBuyer) throws Exception {
        var member = member();
        seedProfile(member, 0);
        var answers = JSON.readTree("""
                {"birthDate":"1990-01-01","firstTimeBuyer":%s}
                """.formatted(firstTimeBuyer));
        var token = drafts.create(new GuestAnswers(answers), null).token();

        var response = send(member, token, OVERWRITE);

        assertThat(response.statusCode()).isEqualTo(200);
        var profile = JSON.readTree(response.body());
        assertThat(profile.has("firstTimeBuyer")).isFalse();
        assertThat(profile.path("birthDate").asString()).isEqualTo("1990-01-01");
        assertThat(revision(member)).isOne();
        assertThat(draftCount()).isZero();
        assertCookie(response, true);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void confirmationDateWithoutFactsLeavesDraftUntouched(boolean existing) throws Exception {
        assertRejectedImportPreservesState(existing, JSON.readTree("""
                {"factConfirmationDates":{"housingConfirmedOn":"2026-01-01"}}
                """));
    }

    static Stream<Arguments> legacyOutOfRangeDrafts() {
        return Stream.of(
                "{\"birthDate\":\"0000-01-01\"}",
                "{\"birthDate\":\"-0001-01-01\"}",
                "{\"subscriptionAccount\":{\"qualifyingJoinedOn\":\"0000-01-01\"}}",
                "{\"subscriptionAccount\":{\"qualifyingJoinedOn\":\"+10000-01-01\"}}",
                "{\"firstTimeBuyer\":{\"qualifyingIncomeTaxPaymentYears\":2147483648}}")
                .flatMap(body -> Stream.of(Arguments.of(false, body), Arguments.of(true, body)));
    }

    @ParameterizedTest
    @MethodSource("legacyOutOfRangeDrafts")
    void rejectsLegacyOutOfRangeDraftWithoutConsumingIt(boolean existing, String body) throws Exception {
        var answers = (ObjectNode) JSON.readTree(body);
        answers.put("ownsHome", false);
        assertRejectedImportPreservesState(existing, answers);
    }

    private void assertRejectedImportPreservesState(boolean existing, JsonNode answers) throws Exception {
        var member = member();
        if (existing) {
            seedProfile(member, 0);
        }
        // 저장된 초안의 이관 검증을 위해 새 요청의 입력 검사를 거치지 않습니다.
        var token = drafts.create(new GuestAnswers(answers), null).token();
        var before = state(member);

        var response = send(member, token, existing ? OVERWRITE : CREATE);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("INVALID_REQUEST");
        assertThat(state(member)).isEqualTo(before);
        assertThat(drafts.get(token).answers().json()).isEqualTo(answers);
        assertCookie(response, false);
        verify(imports, never()).save(any());
        verify(draftSpy, never()).deleteImportedDraft(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ",\"preferredHousingTypes\":[]"})
    void overwriteRetainsHousingTypesWhenOmittedOrEmpty(String housingTypes) throws Exception {
        var member = member();
        seedProfile(member, 0);
        jdbc.update("insert into member_preferred_housing_type(member_id, housing_type) values (?, 'PUBLIC_SALE')",
                member.id());
        var answers = JSON.readTree("""
                {"preferences":{"preferredRegions":["SEOUL"],"facilityCategories":["PARK"]%s}}
                """.formatted(housingTypes));
        var token = drafts.create(new GuestAnswers(answers), null).token();

        var response = send(member, token, OVERWRITE);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(revision(member)).isOne();
        assertThat(jdbc.queryForList("select housing_type from member_preferred_housing_type where member_id = ?",
                String.class, member.id())).containsExactly("PUBLIC_SALE");
        assertThat(jdbc.queryForList("select region from member_preferred_region where member_id = ?",
                String.class, member.id())).containsExactly("GYEONGGI");
        assertThat(jdbc.queryForList("select category from member_preferred_facility where member_id = ?",
                String.class, member.id())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"preferences\":{\"preferredRegions\":[],\"facilityCategories\":[]}}",
            "{\"preferences\":{\"preferredRegions\":[],\"facilityCategories\":[],\"preferredHousingTypes\":[]}}"})
    void absentHousingTypesLeaveAllPreferencesUntouched(String input) throws Exception {
        var member = member();
        jdbc.update("insert into member_preference(member_id, updated_at) values (?, now())", member.id());
        jdbc.update("insert into member_preferred_housing_type(member_id, housing_type) values (?, 'PUBLIC_SALE')", member.id());
        var savedAt = jdbc.queryForObject("select updated_at from member_preference where member_id = ?",
                java.sql.Timestamp.class, member.id());
        var token = drafts.create(new GuestAnswers(JSON.readTree(input)), null).token();
        assertThat(send(member, token, CREATE).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select updated_at from member_preference where member_id = ?",
                java.sql.Timestamp.class, member.id())).isEqualTo(savedAt);
        assertThat(jdbc.queryForList("select housing_type from member_preferred_housing_type where member_id = ?",
                String.class, member.id())).containsExactly("PUBLIC_SALE");
    }

    @Test
    void importRetainsExistingRegionAndFacility() throws Exception {
        var member = member();
        jdbc.update("insert into member_preference(member_id, updated_at) values (?, now())", member.id());
        jdbc.update("insert into member_preferred_region(member_id, region) values (?, 'GYEONGGI')", member.id());
        jdbc.update("insert into member_preferred_facility(member_id, category) values (?, 'SUBWAY')", member.id());
        assertThat(send(member, draft(), CREATE).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForList("select region from member_preferred_region where member_id = ?",
                String.class, member.id())).containsExactly("GYEONGGI");
        assertThat(jdbc.queryForList("select category from member_preferred_facility where member_id = ?",
                String.class, member.id())).containsExactly("SUBWAY");
        assertThat(jdbc.queryForList("select housing_type from member_preferred_housing_type where member_id = ?",
                String.class, member.id())).containsExactly("PRIVATE_APT");
    }

    @Test
    void profileCreatedWhileAutomaticImportWaitsRequiresConfirmation(@Autowired TransactionTemplate transactions)
            throws Exception {
        var member = member();
        var token = draft();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = transactions.execute(status -> {
                accounts.lock(member.id());
                seedProfile(member, 0);
                var call = pool.submit(() -> send(member, token, CREATE));
                verify(accountSpy, timeout(10000).times(2)).lock(member.id());
                assertThat(call.isDone()).isFalse();
                return call;
            });
            var response = waiting.get(30, TimeUnit.SECONDS);
            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("PROFILE_EXISTS");
            assertCookie(response, false);
            assertThat(revision(member)).isZero();
            assertThat(drafts.get(token).answers().json()).isEqualTo(ANSWERS);
            verify(imports, never()).save(any());
        }
    }

    @Test
    void lostResponseCanBeRetriedWithConsumedCookie() throws Exception {
        var member = member();
        String token = draft();
        assertThat(send(member, token, CREATE).statusCode()).isEqualTo(200);
        var saved = state(member);
        var response = send(member, token, CREATE);
        assertThat(response.statusCode()).isEqualTo(200);
        assertCookie(response, false);
        assertThat(state(member)).isEqualTo(saved);
        assertSaved(member, false);
        verify(draftSpy).deleteImportedDraft(token);
    }

    @Test
    void overwriteKeepsPendingHomeWhenHomesAreOmitted() throws Exception {
        var member = member();
        seedPendingHome(member);
        var token = drafts.create(new GuestAnswers(JSON.readTree("{}")), null).token();

        var response = send(member, token, OVERWRITE);

        assertThat(response.statusCode()).isEqualTo(200);
        var homes = JSON.readTree(response.body()).path("ownedHomes");
        assertThat(homes.size()).isOne();
        assertThat(homes.at("/0/homeKey").asString()).isEqualTo("pending");
        assertThat(homes.at("/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("select ownership_needs_reconfirmation from member_owned_home where member_id = ?",
                Boolean.class, member.id())).isTrue();
    }

    private void seedPendingHome(Member member) {
        seedProfile(member, 0);
        jdbc.update("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, ownership_needs_reconfirmation)
                values (?, 'pending', 0, 'JOINT_APPLICANT_SPOUSE', true)
                """, member.id());
    }

    @Test
    void pendingHomeCannotBeRemovedByDraft() throws Exception {
        var member = member();
        seedPendingHome(member);
        var token = drafts.create(new GuestAnswers(JSON.readTree("{\"ownedHomes\":[]}")), null).token();
        var original = state(member);
        var response = send(member, token, OVERWRITE);
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(JSON.readTree(response.body()).path("code").asString()).isEqualTo("STATE_CONFLICT");
        assertThat(state(member)).isEqualTo(original);
        assertThat(jdbc.queryForObject("select ownership_needs_reconfirmation from member_owned_home where member_id = ?",
                Boolean.class, member.id())).isTrue();
        assertCookie(response, false);
    }

    /**
     * 비회원 첫 통합 답변에는 통장 보유 여부가 없으므로 이관할 때 종류로 정합니다(#347).
     * 교체할 때는 기존 프로필의 값을 반대로 두어, 이전 값이 남지 않는지도 확인합니다.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"type":"HOUSING_SUBSCRIPTION_SAVINGS"} | true
            {"type":"SUBSCRIPTION_DEPOSIT"}         | true
            {"type":"SUBSCRIPTION_INSTALLMENT"}     | true
            {"type":"NONE"}                         | false
            {"type":null}                           |
            {"qualifyingJoinedOn":"2020-01-01"}     |
            """)
    void importDecidesAccountOwnershipFromType(String account, Boolean expected) throws Exception {
        for (boolean existing : new boolean[] {false, true}) {
            var member = member();
            if (existing) {
                seedProfile(member, 0);
                jdbc.update("update member_profile set account_has_account = ? where member_id = ?",
                        !Boolean.TRUE.equals(expected), member.id());
            }
            var answers = JSON.createObjectNode().set("subscriptionAccount", JSON.readTree(account));

            var response = send(member, guestDraft(answers), existing ? OVERWRITE : CREATE);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(accountOwnership(member)).as("기존 프로필: %s", existing).isEqualTo(expected);
        }
    }

    /** 통장 질문 자체에 답하지 않으면 새 프로필은 미입력이고, 교체는 회원이 저장해 둔 값을 유지합니다. */
    @Test
    void importWithoutAccountAnswerDoesNotDecideOwnership() throws Exception {
        var answers = JSON.readTree("""
                {"birthDate":"1990-01-01"}
                """);
        var created = member();
        assertThat(send(created, guestDraft(answers), CREATE).statusCode()).isEqualTo(200);
        assertThat(accountOwnership(created)).isNull();

        var replaced = member();
        seedProfile(replaced, 0);
        jdbc.update("update member_profile set account_has_account = true where member_id = ?", replaced.id());
        assertThat(send(replaced, guestDraft(answers), OVERWRITE).statusCode()).isEqualTo(200);
        assertThat(accountOwnership(replaced)).isTrue();
    }

    /** 답변에 보유 여부가 이미 있으면 종류와 달라도 바꾸지 않습니다. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void importKeepsSubmittedAccountOwnership(boolean existing) throws Exception {
        var member = member();
        if (existing) {
            seedProfile(member, 0);
        }
        var answers = JSON.readTree("""
                {"subscriptionAccount":{"hasAccount":false,"type":"HOUSING_SUBSCRIPTION_SAVINGS"}}
                """);
        var token = drafts.create(new GuestAnswers(answers), null).token();

        assertThat(send(member, token, existing ? OVERWRITE : CREATE).statusCode()).isEqualTo(200);

        assertThat(accountOwnership(member)).isFalse();
    }

    /** 이관한 통장 종류와 가입일을 회원 자격 분석이 실제로 읽는지 확인합니다(#347). */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void memberAnalysisReadsImportedAccount(boolean existing) throws Exception {
        var member = member();
        if (existing) {
            seedProfile(member, 0);
        }
        var token = guestDraft(JSON.readTree("""
                {"birthDate":"1990-01-01",
                 "residence":{"current":{"sidoCode":"11","sigunguCode":"11560"},"overseasStayExceeded":"NO",
                    "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "subscriptionAccount":{"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2020-01-01",
                    "recognizedAmountWon":3000000}}
                """));
        assertThat(send(member, token, existing ? OVERWRITE : CREATE).statusCode()).isEqualTo(200);

        var analysis = analyze(member);

        assertThat(status(analysis, "SUBSCRIPTION_ACCOUNT_TYPE")).isEqualTo("MET");
        assertThat(status(analysis, "SUBSCRIPTION_ACCOUNT_PERIOD")).isEqualTo("MET");
        // 당첨 사용 여부와 통장 확인일은 비회원에게 묻지 않으므로 추정하지 않고 미입력으로 둡니다.
        assertThat(status(analysis, "SUBSCRIPTION_ACCOUNT_AVAILABLE")).isEqualTo("NOT_ANSWERED");
        // 회원 분석은 예치금(depositWon)을 읽습니다. 계약에서 뜻이 다른 인정 금액을 예치금으로 옮기지 않습니다.
        assertThat(status(analysis, "SUBSCRIPTION_ACCOUNT_AMOUNT")).isEqualTo("NOT_ANSWERED");
        assertThat(jdbc.queryForObject("select account_recognized_amount_won from member_profile where member_id = ?",
                Long.class, member.id())).isEqualTo(3_000_000L);
    }

    /**
     * 비회원 기본 질문에는 시·군·구와 통장 가입일이 없어 회원 프로필은 그 확인일을 받지 않습니다(#394).
     * 그래서 화면은 옮기기 전에 확인일만 뺍니다. 빼지 않으면 거절되고, 빼면 답변은 그대로 옮겨집니다.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void basicAnswersImportOnlyWithoutTheirConfirmationDate(boolean existing) throws Exception {
        var member = member();
        if (existing) {
            seedProfile(member, 0);
        }
        var answers = (ObjectNode) JSON.readTree("""
                {"residence":{"current":{"sidoCode":"11"},"overseasStayExceeded":"NO",
                    "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2020-01-01"}]},
                 "subscriptionAccount":{"type":"HOUSING_SUBSCRIPTION_SAVINGS","qualifyingJoinedOn":"2020-01-01",
                    "depositWon":3000000},
                 "factConfirmationDates":{"subscriptionConfirmedOn":"2026-11-13"}}
                """);
        validator.validateGuest(answers);
        var confirmed = drafts.create(new GuestAnswers(answers), null).token();

        var rejected = send(member, confirmed, existing ? OVERWRITE : CREATE);

        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(draftCount()).isOne();

        answers.remove("factConfirmationDates");
        var response = send(member, drafts.create(new GuestAnswers(answers), null).token(), existing ? OVERWRITE : CREATE);

        assertThat(response.statusCode()).isEqualTo(200);
        var profile = JSON.readTree(response.body());
        assertThat(profile.at("/subscriptionAccount/depositWon").longValue()).isEqualTo(3_000_000);
        assertThat(profile.at("/factConfirmationDates/subscriptionConfirmedOn").isMissingNode()).isTrue();
    }

    private JsonNode analyze(Member member) throws Exception {
        var response = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101"))
                .timeout(Duration.ofSeconds(20)).header("Origin", ORIGIN)
                .header("Authorization", "Bearer " + member.jwt())
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    private static String status(JsonNode analysis, String code) {
        return analysis.path("checks").valueStream().filter(check -> code.equals(check.path("conditionCode").asString()))
                .findFirst().orElseThrow().path("status").asString();
    }

    /** 비회원 API와 같은 검증을 거친 초안을 만듭니다. */
    private String guestDraft(JsonNode answers) {
        return drafts.create(guestValidator.validate(answers), null).token();
    }

    private Boolean accountOwnership(Member member) {
        return jdbc.queryForObject("select account_has_account from member_profile where member_id = ?",
                Boolean.class, member.id());
    }

    private void seedProfile(Member member, long revision) {
        jdbc.update("insert into member_profile(member_id, revision, updated_at) values (?, ?, now())",
                member.id(), revision);
        jdbc.update("insert into member_preference(member_id, updated_at) values (?, now())", member.id());
        jdbc.update("insert into member_preferred_region(member_id, region) values (?, 'GYEONGGI')", member.id());
    }

    private String draft() {
        validator.validateGuest(ANSWERS);
        return drafts.create(new GuestAnswers(ANSWERS), null).token();
    }

    private int draftCount() {
        return jdbc.queryForObject("select count(*) from guest_draft", Integer.class);
    }

    private long revision(Member member) {
        return jdbc.queryForObject("select revision from member_profile where member_id = ?", Long.class, member.id());
    }

    private List<String> state(Member member) {
        return jdbc.queryForList("""
                select row_to_json(p)::text from member_profile p where member_id = ?
                union all select row_to_json(s)::text from member_preference s where member_id = ?
                union all select row_to_json(r)::text from member_preferred_region r where member_id = ?
                union all select row_to_json(f)::text from member_preferred_facility f where member_id = ?
                union all select row_to_json(h)::text from member_preferred_housing_type h where member_id = ?
                union all select row_to_json(i)::text from profile_draft_import i where member_id = ?
                union all select row_to_json(d)::text from guest_draft d order by 1
                """, String.class, member.id(), member.id(), member.id(), member.id(), member.id(), member.id());
    }

    private void assertSaved(Member member, boolean existing) {
        assertThat(jdbc.queryForList("select idempotency_key from profile_draft_import where member_id = ?",
                String.class, member.id())).containsExactly(key.toString());
        assertThat(jdbc.queryForList("select region from member_preferred_region where member_id = ?",
                String.class, member.id())).containsExactlyElementsOf(existing ? List.of("GYEONGGI") : List.of());
        assertThat(jdbc.queryForList("select category from member_preferred_facility where member_id = ?",
                String.class, member.id())).isEmpty();
        assertThat(jdbc.queryForList("select housing_type from member_preferred_housing_type where member_id = ?",
                String.class, member.id())).containsExactly("PRIVATE_APT");
        assertThat(jdbc.queryForObject("select owns_home from member_profile where member_id = ?",
                Boolean.class, member.id())).isFalse();
    }

    private static void assertCookie(HttpResponse<String> response, boolean expire) {
        var cookies = response.headers().allValues("Set-Cookie");
        if (expire) {
            assertThat(cookies).singleElement().asString().startsWith(GuestDraftService.COOKIE_NAME + "=;")
                    .contains("Max-Age=0");
        } else {
            assertThat(cookies).isEmpty();
        }
    }

    private HttpResponse<String> send(Member member, String token, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile/import-draft"))
                .timeout(Duration.ofSeconds(20)).header("Origin", ORIGIN).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + member.jwt()).header("Idempotency-Key", key.toString());
        if (token != null) {
            request.header("Cookie", GuestDraftService.COOKIE_NAME + "=" + token);
        }
        return HTTP.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private Member member() throws Exception {
        long id = jdbc.queryForObject("""
                insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id
                """, Long.class);
        UUID session = jdbc.queryForObject("""
                insert into member_session (member_id, auth_method, refresh_hash, created_at, expires_at)
                values (?, 'PASSWORD', ?, now(), now() + interval '14 days') returning id
                """, UUID.class, id, new SecureRandom().generateSeed(32));
        var now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).audience(AUDIENCE)
                .subject(Long.toString(id)).claim("sid", session.toString()).claim("role", "USER")
                .issueTime(Date.from(now.minusSeconds(5))).expirationTime(Date.from(now.plusSeconds(900))).build();
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(Base64.getDecoder().decode(TestJwtKey.BASE64)));
        return new Member(id, jwt.serialize());
    }

    private record Member(long id, String jwt) {
        @Override
        public String toString() {
            return "Test member";
        }
    }
}
