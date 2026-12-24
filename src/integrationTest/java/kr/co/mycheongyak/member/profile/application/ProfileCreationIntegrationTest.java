package kr.co.mycheongyak.member.profile.application;

import com.nimbusds.jwt.SignedJWT;
import jakarta.persistence.EntityManager;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.guest.application.GuestAnswers;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouseRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecordRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 회원 최초 저장과 교체 트랜잭션을 검증합니다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class ProfileCreationIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-12-17T01:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.privacy.family-profile-collection-enabled", () -> true);
        properties.add("my-cheongyak.privacy.sensitive-profile-collection-enabled", () -> false);
    }

    private static final String FAMILY = """
            {"revision":null,"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"ALONE",
             "childCount":0,"ownsHome":false,"isHouseholder":null,"paidIncomeTaxForFiveYears":false,
             "birthDate":null,"marriagePlannedOn":null,"householdSize":3,"unbornChildCount":null,
             "isSingleParentHousehold":null,"householdMembersComplete":true,
             "spouse":{"paidIncomeTaxForFiveYears":true,"subscriptionAccount":{"hasAccount":false},
                       "birthDate":null,"marriedOn":"2019-01-01","isHouseholder":null,"sameResidentRegisterAsApplicant":false},
             "household":[{"relationship":"OTHER","ownsHomePreviously":true,
                           "birthDate":"2000-01-01","joinedHouseholdOn":null,"sameResidentRegister":true,"registeredWith":null,
                           "actuallyResidingTogether":null,"isUnmarried":null,"overseasStayExceeded":null,
                           "isAdopted":null,"adoptedOn":null,
                           "winningHistory":[{"wonOn":"2021-01-01"}]}],
             "ownedHomes":[{"ownerRole":"HOUSEHOLD_MEMBER","householdMemberIndex":0}],
             "factConfirmationDates":{"householdConfirmedOn":"2025-01-01","housingConfirmedOn":null,
                                      "incomeReferenceYear":2024,"assetReferenceYear":2025}}
            """;

    @Autowired MemberProfileService service;
    @Autowired MemberAccountRepository members;
    @Autowired MemberProfileRepository profiles;
    @Autowired MemberProfileSpouseRepository spouses;
    @Autowired MemberHouseholdMemberRepository households;
    @Autowired MemberOwnedHomeRepository homes;
    @Autowired MemberWinningRecordRepository winnings;
    @Autowired JsonMapper json;
    @Autowired RequestSchemaValidator schemas;

    @Autowired TransactionTemplate transactions;
    @Autowired EntityManager entityManager;

    @Test
    void identicalTimestampReturnsCommittedVersionEvenBeforeCommit(@Autowired MemberAuthService auth,
                                                                  @LocalServerPort int port) throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String password = UUID.randomUUID().toString();
        auth.signUp(email, password, false, false);
        String token = auth.login(email, password).token().accessToken();
        long id = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        service.createProfile(id, json.readTree("{\"ownsHome\":false}"));
        var same = json.readTree("{\"revision\":0,\"ownsHome\":false}");
        var original = service.profile(id);
        transactions.executeWithoutResult(status -> {
            var response = service.updateProfile(id, same);
            assertThat(response.path("revision").longValue()).isOne();
            assertThat(databaseRevision(id)).isOne();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(original);
        var committed = transactions.execute(status -> {
            var result = service.updateProfile(id, same);
            assertThat(result.path("revision").longValue()).isOne();
            assertThat(databaseRevision(id)).isOne();
            return result;
        });
        assertThat(profiles.findById(id).orElseThrow().revision()).isOne();
        var get = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Authorization", "Bearer " + token).GET().build();
        var http = HttpClient.newHttpClient().send(get, HttpResponse.BodyHandlers.ofString());
        assertThat(http.statusCode()).isEqualTo(200);
        assertThat(json.readTree(http.body())).isEqualTo(json.readTree(json.writeValueAsString(committed)));
        var changed = service.updateProfile(id, json.readTree("{\"revision\":1,\"ownsHome\":true}"));
        assertThat(changed.path("revision").longValue()).isEqualTo(2L);
        assertThat(service.profile(id)).isEqualTo(changed);
    }

    @Test
    void oldProfileCannotReplaceVersionTwoOwnership(@Autowired MemberAuthService auth,
                                                    @LocalServerPort int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var api = profileHttp(auth, port, client);
            var input = (ObjectNode) json.readTree(FAMILY);
            input.put("applyingWith", "SPOUSE").put("hasDisqualifiedWinCancellation", false);
            ((ObjectNode) input.get("spouse")).put("hasDisqualifiedWinCancellation", true)
                    .put("disqualifiedWonOn", "2025-01-01");
            var profile = api.put(input.toString(), 200);
            assertThat(profile.at("/ownedHomes/0/ownerMemberKey")).isEqualTo(profile.at("/household/0/memberKey"));
            assertThat(profile.path("hasDisqualifiedWinCancellation").booleanValue()).isFalse();
            assertThat(profile.at("/spouse/disqualifiedWonOn").asString()).isEqualTo("2025-01-01");
            for (var body : List.of("""
                    {"revision":0,"clientSchemaVersion":1,"household":[{"relationship":"OTHER"}]}
                    """, """
                    {"revision":0,"clientSchemaVersion":2,"applyingWith":"ALONE"}
                    """)) {
                api.put(body, 409);
            }
            var get = client.send(api.request().GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(get.statusCode()).isEqualTo(200);
            assertThat(json.readTree(get.body())).isEqualTo(profile);
            assertThat(databaseRevision(api.memberId())).isZero();
        }
    }

    private record ProfileHttp(long memberId, HttpClient client, HttpRequest.Builder request, JsonMapper mapper) {
        private JsonNode put(String body, int expected) throws Exception {
            var response = client.send(request.PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(expected);
            var result = mapper.readTree(response.body());
            if (expected == 400 || expected == 409) {
                assertThat(result.path("code").asString()).isEqualTo(expected == 400 ? "INVALID_REQUEST" : "STATE_CONFLICT");
            }
            return result;
        }
    }

    private ProfileHttp profileHttp(MemberAuthService auth, int port, HttpClient client) throws Exception {
        var email = UUID.randomUUID() + "@example.test";
        var password = UUID.randomUUID().toString();
        auth.signUp(email, password, false, false);
        var token = auth.login(email, password).token().accessToken();
        long id = Long.parseLong(SignedJWT.parse(token).getJWTClaimsSet().getSubject());
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/members/me/profile"))
                .header("Authorization", "Bearer " + token).header("Origin", "http://localhost:8080")
                .header("Content-Type", "application/json");
        return new ProfileHttp(id, client, request, json);
    }

    @Test
    void rejectsForeignDuplicateAndDeletedKeysOverHttp(@Autowired MemberAuthService auth,
                                                       @LocalServerPort int port) throws Exception {
        long other = newMember();
        var foreign = service.createProfile(other, json.readTree(FAMILY));
        try (var client = HttpClient.newHttpClient()) {
            var api = profileHttp(auth, port, client);
            long id = api.memberId();
            var created = api.put(FAMILY, 200);
            var original = service.profile(id);
            String row = "{\"relationship\":\"OTHER\",\"memberKey\":\"%s\"}";
            String own = row.formatted(created.at("/household/0/memberKey").asString());
            String someone = row.formatted(foreign.at("/household/0/memberKey").asString());
            String body = "{\"clientSchemaVersion\":2,\"revision\":%d,\"maritalStatus\":\"MARRIED\",\"household\":[%s]}";
            api.put(body.formatted(0, someone), 400);
            api.put(body.formatted(0, own + "," + own), 400);
            assertThat(service.profile(id)).isEqualTo(original);
            var cleared = api.put(body.formatted(0, ""), 200);
            assertThat(cleared.path("household").isEmpty()).isTrue();
            api.put(body.formatted(1, own), 400);
            assertThat(databaseRevision(id)).isOne();
            assertThat(service.profile(other)).isEqualTo(foreign);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"maritalStatus\":null,"})
    void legacyAloneRejectsUnknownMaritalStatusOverHttp(String status, @Autowired MemberAuthService auth,
                                                       @LocalServerPort int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var api = profileHttp(auth, port, client);
            api.put("""
                    {"applyingWith":"SPOUSE","spouse":{"ownsHome":true,"hasDisqualifiedWinCancellation":true,
                     "disqualifiedWonOn":"2025-01-01"}}
                    """, 200);
            var before = service.profile(api.memberId());
            assertThat(before.at("/spouse/ownsHome").asBoolean()).isTrue();
            assertThat(before.at("/spouse/hasDisqualifiedWinCancellation").asBoolean()).isTrue();
            assertThat(before.at("/spouse/disqualifiedWonOn").asString()).isEqualTo("2025-01-01");
            api.put("""
                    {"revision":0,"clientSchemaVersion":1,%s"applyingWith":"ALONE"}
                    """.formatted(status), 409);
            var after = service.profile(api.memberId());
            assertThat(after.path("spouse")).isEqualTo(before.path("spouse"));
            assertThat(after).isEqualTo(before);
            assertThat(databaseRevision(api.memberId())).isZero();
        }
    }

    @Test
    void jointHomeSurvivesRejectedReplacementAndDisposalOverHttp(@Autowired MemberAuthService auth,
                                                                 @LocalServerPort int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var api = profileHttp(auth, port, client);
            var initial = api.put("""
                    {"clientSchemaVersion":2,"maritalStatus":"MARRIED","spouse":{"ownsHome":true},
                     "ownedHomesComplete":true,"ownsHome":true,"householdOwnedHomeCount":1,
                     "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE"}]}
                    """, 200);
            var original = service.profile(api.memberId());
            for (String status : List.of("", "\"maritalStatus\":null,", "\"maritalStatus\":\"SINGLE\",")) {
                api.put("""
                        {"revision":0,"clientSchemaVersion":2,%s"spouseResetConfirmed":true,"spouse":{"ownsHome":false}}
                        """.formatted(status), 400);
                assertThat(service.profile(api.memberId())).isEqualTo(original);
            }
            api.put("""
                    {"revision":0,"clientSchemaVersion":2,"applyingWith":"ALONE","maritalStatus":null}
                    """, 409);
            api.put("""
                    {"revision":0,"clientSchemaVersion":2,"maritalStatus":"MARRIED","ownedHomes":[]}
                    """, 409);
            assertThat(service.profile(api.memberId())).isEqualTo(original);
            String disposal = """
                    {"revision":0,"clientSchemaVersion":2,"maritalStatus":"DIVORCED","ownedHomesComplete":true,
                     "ownedHomePreviously":%s,"ownedHomes":[{"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE",
                     "reconfirmationResolution":"DISPOSED","reconfirmedDisposedOn":"2025-03-01"}]}
                    """;
            String key = initial.at("/ownedHomes/0/homeKey").asString();
            api.put(disposal.formatted(false, key), 400);
            assertThat(service.profile(api.memberId())).isEqualTo(original);
            var result = api.put(disposal.formatted(true, key), 200);
            assertThat(result.path("revision").longValue()).isOne();
            assertThat(result.path("ownedHomes").size()).isZero();
            assertThat(result.path("disposedHomeOn").asString()).isEqualTo("2025-03-01");
            assertThat(result.path("ownedHomePreviously")).isEqualTo(json.readTree("true"));
            assertThat(result.path("ownsHome")).isEqualTo(json.readTree("false"));
            assertThat(result.path("householdOwnedHomeCount")).isEqualTo(json.readTree("0"));
            assertThat(json.readTree(json.writeValueAsString(service.profile(api.memberId())))).isEqualTo(result);
        }
    }

    private long databaseRevision(long id) {
        return entityManager.createQuery("select p.revision from MemberProfile p where p.memberId = :id", Long.class)
                .setParameter("id", id).getSingleResult();
    }

    @Test
    void identicalWritesCompeteForOneForcedIncrement() throws Exception {
        long id = newMember();
        service.createProfile(id, json.readTree("{\"ownsHome\":true}"));
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> compete(id, start, true));
            var second = pool.submit(() -> compete(id, start, true));
            assertThat(first.get(20, TimeUnit.SECONDS)).isNotEqualTo(second.get(20, TimeUnit.SECONDS));
        }
        assertThat(profiles.findById(id).orElseThrow().revision()).isOne();
        assertThat(service.profile(id).path("revision").longValue()).isOne();
    }

    private void rejectUpdate(long id, String body, int status) {
        var before = service.profile(id);
        assertThatThrownBy(() -> service.updateProfile(id, json.readTree(body)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(status));
        assertThat(service.profile(id)).isEqualTo(before);
    }

    @Test
    void replacesOncePerRequestIncludingIdenticalAndChildOnlyWrites() {
        long id = newMember();
        service.createProfile(id, json.readTree("{}"));
        var first = service.updateProfile(id, json.readTree("{\"revision\":0,\"ownsHome\":false}"));
        assertThat(first.path("revision").longValue()).isOne();
        assertThat(first.path("ownsHome").equals(json.readTree("false"))).isTrue();
        for (String body : new String[]{"{}", "{\"revision\":null}", "{\"revision\":0}"}) {
            rejectUpdate(id, body, 409);
        }
        var same = service.updateProfile(id, json.readTree("{\"revision\":1,\"ownsHome\":false}"));
        assertThat(same.path("revision").longValue()).isEqualTo(2);
        var child = service.updateProfile(id, json.readTree("""
                {"revision":2,"clientSchemaVersion":2,"ownsHome":false,"household":[{"relationship":"OTHER"}]}
                """));
        assertThat(child.path("revision").longValue()).isEqualTo(3);
        assertThat(child.at("/household/0/memberKey").asString()).isNotBlank();
        assertThat(service.profile(id)).isEqualTo(child);
    }

    @Test
    void concurrentReplacementsHaveOneWinner() throws Exception {
        long id = newMember();
        service.createProfile(id, json.readTree("{}"));
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> compete(id, start, true));
            var second = pool.submit(() -> compete(id, start, false));
            boolean firstWon = first.get(20, TimeUnit.SECONDS);
            assertThat(second.get(20, TimeUnit.SECONDS)).isNotEqualTo(firstWon);
            var saved = profiles.findById(id).orElseThrow();
            assertThat(saved.revision()).isOne();
            assertThat(saved.facts().ownsHome()).isEqualTo(firstWon);
        }
    }

    private boolean compete(long id, CyclicBarrier start, boolean value) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            service.updateProfile(id, json.createObjectNode().put("revision", 0).put("ownsHome", value));
            return true;
        } catch (ApiException ex) {
            assertThat(ex.status()).isEqualTo(409);
            return false;
        }
    }

    @Test
    void legacyPreservesExtensionsAndV2CanClearOrdinaryRelations() {
        long id = newMember();
        var original = service.createProfile(id, json.readTree(FAMILY));
        var key = original.at("/household/0/memberKey").asString();
        var home = original.at("/ownedHomes/0/homeKey").asString();
        rejectUpdate(id, "{\"revision\":0,\"household\":[{\"relationship\":\"OTHER\"}]}", 409);
        rejectUpdate(id, "{\"clientSchemaVersion\":1,\"revision\":0,\"winningHistory\":[]}", 409);
        var legacy = service.updateProfile(id, json.readTree("""
                {"revision":0,"childCount":0,"householdSize":3,"ownsHome":false,"paidIncomeTaxForFiveYears":false,"spouse":{"ownsHome":true,"marriedOn":"2019-01-01"}}
                """));
        assertThat(legacy.path("household")).isEqualTo(original.path("household"));
        assertThat(legacy.path("ownedHomes")).isEqualTo(original.path("ownedHomes"));
        assertThat(legacy.at("/spouse/paidIncomeTaxForFiveYears").asBoolean()).isTrue();
        assertThat(legacy.at("/spouse/subscriptionAccount/hasAccount").equals(json.readTree("false"))).isTrue();
        assertThat(legacy.path("factConfirmationDates")).isEqualTo(original.path("factConfirmationDates"));
        String memberBody = """
                {"revision":0,"clientSchemaVersion":2,"household":[{"relationship":"OTHER","memberKey":"%s"}]}
                """.formatted(key);
        String homeBody = """
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[{"ownerRole":"APPLICANT","homeKey":"%s"}]}
                """.formatted(home);
        long other = newMember();
        service.createProfile(other, json.readTree("{}"));
        rejectUpdate(other, memberBody, 400);
        rejectUpdate(other, homeBody, 400);
        var cleared = service.updateProfile(id, json.readTree("""
                {"revision":1,"clientSchemaVersion":2,"maritalStatus":"MARRIED","ownsHome":false,"childCount":null,
                 "household":[],"ownedHomes":null}
                """));
        assertThat(cleared.path("household").size()).isZero();
        assertThat(cleared.path("ownedHomes").size()).isZero();
        assertThat(cleared.path("spouse")).isEqualTo(legacy.path("spouse"));
        assertThat(cleared.path("childCount").isNull()).isTrue();
        assertThat(cleared).isEqualTo(service.profile(id));
        assertThat(profiles.findById(id).orElseThrow().facts().childCount()).isNull();
        assertThat(winnings.findByMemberIdOrderById(id)).isEmpty();
        rejectUpdate(id, memberBody.replace("\"revision\":0", "\"revision\":2"), 400);
        rejectUpdate(id, homeBody.replace("\"revision\":0", "\"revision\":2"), 400);
    }

    @Test
    void endingMarriageRemovesOnlySpouseDataAndMarksJointOwnershipPending() {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","spouse":{"ownsHome":true,"winningHistory":[{"wonOn":"2021-01-01"}]},
                 "ownedHomes":[{"ownerRole":"SPOUSE"},{"ownerRole":"JOINT_APPLICANT_SPOUSE"},{"ownerRole":"APPLICANT"}]}
                """));
        var after = service.updateProfile(id, json.readTree("""
                {"clientSchemaVersion":2,"revision":0,"maritalStatus":"DIVORCED","spouseResetConfirmed":true}
                """));
        assertThat(after.has("spouse")).isFalse();
        assertThat(winnings.findByMemberIdOrderById(id)).isEmpty();
        assertThat(after.path("ownedHomes").size()).isEqualTo(2);
        assertThat(after.at("/ownedHomes/0/homeKey")).isEqualTo(before.at("/ownedHomes/1/homeKey"));
        assertThat(after.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(after.at("/ownedHomes/1")).isEqualTo(before.at("/ownedHomes/2"));
        assertThat(after.path("revision").longValue()).isOne();
    }

    @Test
    void partialConfirmationRollsBackAndChangingOneGroupClearsOnlyItsDate() {
        long id = newMember();
        service.createProfile(id, json.readTree(FAMILY));
        rejectUpdate(id, """
                {"revision":0,"childCount":1,"factConfirmationDates":{"householdConfirmedOn":"2025-02-01"}}
                """, 400);
        var after = service.updateProfile(id, json.readTree("""
                {"revision":0,"childCount":1,"paidIncomeTaxForFiveYears":false}
                """));
        assertThat(after.at("/factConfirmationDates/householdConfirmedOn").isNull()).isTrue();
        assertThat(after.at("/factConfirmationDates/incomeReferenceYear").intValue()).isEqualTo(2024);
        assertThat(after.at("/factConfirmationDates/assetReferenceYear").intValue()).isEqualTo(2025);
    }

    @Test
    void disposesLastTwoHomesOnlyAfterEveryChangeIsSupported() {
        long id = pendingHomes();
        var before = service.profile(id);
        String first = before.at("/ownedHomes/0/homeKey").asString();
        String second = before.at("/ownedHomes/1/homeKey").asString();
        String both = """
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[
                {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"DISPOSED",
                 "reconfirmedDisposedOn":"2025-02-01"},
                {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"DISPOSED",
                 "reconfirmedDisposedOn":"2025-01-01"}]}
                """;
        transactions.executeWithoutResult(status -> {
            var reversed = service.updateProfile(id, json.readTree(both.formatted(second, first)));
            assertThat(reversed.path("ownedHomes").size()).isZero();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(before);
        rejectUpdate(id, both.formatted(first, second).replace("\"2025-01-01\"", "\"2025-01-01\",\"builtYear\":2000"), 400);
        var disposal = (ObjectNode) json.readTree(both.formatted(first, second));
        for (var value : List.of("\"ownedHomePreviously\":false", "\"ownedHomePreviously\":null",
                "\"disposedHomeOn\":\"2023-12-31\"", "\"disposedHomeOn\":null", "\"ownsHome\":true")) {
            rejectUpdate(id, disposal.toString().replaceFirst("\\{", "{" + value + ","), 400);
        }
        transactions.executeWithoutResult(status -> {
            var partial = service.updateProfile(id, disposal.deepCopy().put("ownedHomesComplete", false));
            assertThat(partial.path("ownsHome").asBoolean()).isTrue();
            assertThat(partial.path("ownedHomesComplete").asBoolean()).isFalse();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(before);
        var result = service.updateProfile(id, json.readTree(both.formatted(first, second)));
        assertThat(result.path("ownedHomes").size()).isZero();
        assertThat(result.path("disposedHomeOn").asString()).isEqualTo("2025-02-01");
        assertThat(result.path("ownsHome")).isEqualTo(json.readTree("false"));
        assertThat(result.path("householdOwnedHomeCount").intValue()).isZero();
        assertThat(result.path("revision").longValue()).isOne();
        assertThat(service.profile(id)).isEqualTo(result);
    }

    @Test
    void keepsJointTermsAndLeavesUncertainHomeUntouched() {
        long id = pendingHomes();
        var before = service.profile(id);
        var result = service.updateProfile(id, json.readTree("""
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[
                {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"KEEP_AS_JOINT",
                 "ownershipSharePercent":50,"hasDifferingCoOwnerTerms":true},
                {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"STILL_UNCERTAIN"}]}
                """.formatted(before.at("/ownedHomes/0/homeKey").asString(), before.at("/ownedHomes/1/homeKey").asString())));
        assertThat(result.at("/ownedHomes/0/ownershipSharePercent").decimalValue()).isEqualByComparingTo("50");
        assertThat(result.at("/ownedHomes/0/hasDifferingCoOwnerTerms").asBoolean()).isTrue();
        assertThat(result.at("/ownedHomes/0/ownershipNeedsReconfirmation")).isEqualTo(json.readTree("false"));
        assertThat(result.at("/ownedHomes/1")).isEqualTo(before.at("/ownedHomes/1"));
        assertThat(result.path("revision").longValue()).isOne();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void newSpouseCannotInheritFormerSpouseData(int version) {
        long id = newMember();
        var old = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","spouse":{"monthlyIncomeWon":1234,"ownsHome":true,
                 "subscriptionAccount":{"hasAccount":true},"winningHistory":[{"wonOn":"2021-01-01"}]},
                 "ownedHomes":[{"ownerRole":"SPOUSE"},{"ownerRole":"JOINT_APPLICANT_SPOUSE","builtYear":1998},
                               {"ownerRole":"APPLICANT"}]}
                """));
        var input = json.readTree("""
                {"revision":0,"clientSchemaVersion":%d,"maritalStatus":"MARRIED","spouseResetConfirmed":true,
                 "spouse":{"ownsHome":false,"winningHistory":[{"wonOn":"2025-01-02"}]}}
                """.formatted(version));
        transactions.executeWithoutResult(status -> {
            var changed = service.updateProfile(id, input);
            assertThat(changed.path("revision").longValue()).isOne();
            assertThat(databaseRevision(id)).isOne();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(old);
        var result = service.updateProfile(id, input);
        assertThat(result.path("revision").longValue()).isOne();
        assertThat(result.at("/spouse/ownsHome")).isEqualTo(json.readTree("false"));
        assertThat(result.at("/spouse/monthlyIncomeWon").isNull()).isTrue();
        assertThat(result.at("/spouse/subscriptionAccount").isMissingNode()).isTrue();
        assertThat(result.at("/spouse/winningHistory").size()).isOne();
        assertThat(result.at("/spouse/winningHistory/0/wonOn").asString()).isEqualTo("2025-01-02");
        assertThat(winnings.findByMemberIdOrderById(id)).hasSize(1);
        assertThat(result.path("ownedHomes").size()).isEqualTo(2);
        assertThat(result.at("/ownedHomes/0/homeKey")).isEqualTo(old.at("/ownedHomes/1/homeKey"));
        assertThat(result.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1998);
        assertThat(result.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(result.at("/ownedHomes/1")).isEqualTo(old.at("/ownedHomes/2"));
        assertThat(service.profile(id)).isEqualTo(result);
    }

    @Test
    void keepsServerOwnershipAndAppliesGeneralFactsBeforeResolving() {
        long id = pendingHomes();
        var old = service.profile(id);
        String body = """
                {"revision":0,"clientSchemaVersion":2,"ownsHome":true,"householdOwnedHomeCount":2,
                 "ownedHomesComplete":true,"ownedHomes":[
                 {"homeKey":"%s","ownerRole":"APPLICANT","builtYear":1999,
                  "reconfirmationResolution":"KEEP_AS_SOLE_APPLICANT"},
                 {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","officialPriceWon":123000,
                  "ownershipSharePercent":40,"hasDifferingCoOwnerTerms":true,"reconfirmationResolution":"KEEP_AS_JOINT"}]}
                """.formatted(old.at("/ownedHomes/0/homeKey").asString(), old.at("/ownedHomes/1/homeKey").asString());
        rejectUpdate(id, body.replace("\"builtYear\":1999", "\"ownershipNeedsReconfirmation\":false"), 400);
        rejectUpdate(id, body.replace("\"revision\":0", "\"revision\":0,\"unbornChildCount\":0"), 400);
        rejectUpdate(id, body.replace("\"revision\":0", "\"revision\":0,\"factConfirmationDates\":{\"housingConfirmedOn\":\"2025-01-01\"}"), 400);
        var result = service.updateProfile(id, json.readTree(body));
        assertThat(result.path("revision").longValue()).isOne();
        assertThat(result.path("householdOwnedHomeCount").intValue()).isEqualTo(2);
        for (int i = 0; i < 2; i++) {
            var row = result.path("ownedHomes").get(i);
            assertThat(row.path("homeKey")).isEqualTo(old.path("ownedHomes").get(i).path("homeKey"));
            assertThat(row.path("ownershipNeedsReconfirmation")).isEqualTo(json.readTree("false"));
        }
        assertThat(result.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1999);
        assertThat(result.at("/ownedHomes/0/ownerRole").asString()).isEqualTo("APPLICANT");
        assertThat(result.at("/ownedHomes/0/ownershipSharePercent").decimalValue()).isEqualByComparingTo("100");
        assertThat(result.at("/ownedHomes/1/officialPriceWon").longValue()).isEqualTo(123000);
        assertThat(result.at("/ownedHomes/1/ownershipSharePercent").decimalValue()).isEqualByComparingTo("40");
        assertThat(result.at("/ownedHomes/1/hasDifferingCoOwnerTerms").asBoolean()).isTrue();
        assertThat(service.profile(id)).isEqualTo(result);
    }

    @Test
    void spouseResetKeepsOldJointKeyAndIssuesNewSpouseHomeKey() {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","spouse":{"ownsHome":true},
                 "ownedHomes":[{"ownerRole":"SPOUSE"},{"ownerRole":"JOINT_APPLICANT_SPOUSE","builtYear":1998}]}
                """));
        var jointKey = before.at("/ownedHomes/1/homeKey").asString();
        String input = """
                {"revision":0,"clientSchemaVersion":2,"maritalStatus":"MARRIED","spouseResetConfirmed":true,
                 "spouse":{"ownsHome":true},"ownedHomes":[{"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE"},
                 {"ownerRole":"SPOUSE","builtYear":2010}]}
                """.formatted(jointKey);
        rejectUpdate(id, input.replace("JOINT_APPLICANT_SPOUSE", "APPLICANT"), 400);
        var after = service.updateProfile(id, json.readTree(input));
        assertThat(after.at("/ownedHomes/0/homeKey").asString()).isEqualTo(jointKey);
        assertThat(after.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(after.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1998);
        assertThat(after.at("/ownedHomes/1/homeKey").asString()).isNotBlank()
                .isNotIn(jointKey, before.at("/ownedHomes/0/homeKey").asString());
        assertThat(after.at("/ownedHomes/1/builtYear").intValue()).isEqualTo(2010);
        assertThat(after.at("/ownedHomes/1/ownershipNeedsReconfirmation")).isEqualTo(json.readTree("false"));
        assertThat(service.profile(id)).isEqualTo(after);
    }

    @Test
    void disposalWithOrdinaryEditInvalidatesHousingAndRejectsConflictingCounts() {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"clientSchemaVersion":2,"ownsHome":true,"ownedHomePreviously":false,"disposedHomeOn":null,
                 "hasWinningHistory":false,"winningHistory":[],"ownedHomesComplete":true,"householdOwnedHomeCount":2,
                 "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE","assetKind":"HOUSE","housingKind":"APARTMENT"},
                               {"ownerRole":"APPLICANT","builtYear":1995,"assetKind":"HOUSE","housingKind":"APARTMENT"}],
                 "factConfirmationDates":{"housingConfirmedOn":"2024-12-01","incomeReferenceYear":2024}}
                """));
        transactions.executeWithoutResult(status -> assertThat(homes.preserveJointHomesForReconfirmation(id)).isOne());
        String body = """
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[
                 {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"DISPOSED",
                  "reconfirmedDisposedOn":"2025-03-10"},
                 {"homeKey":"%s","ownerRole":"APPLICANT","builtYear":2001}]}
                """.formatted(before.at("/ownedHomes/0/homeKey").asString(), before.at("/ownedHomes/1/homeKey").asString());
        rejectUpdate(id, body.replace("\"revision\":0", "\"revision\":0,\"householdOwnedHomeCount\":5"), 400);
        var conflict = (ObjectNode) json.readTree(body);
        conflict.put("disposedHomeOn", "2025-02-01").put("householdOwnedHomeCount", 5);
        rejectUpdate(id, conflict.toString(), 400);
        conflict.put("householdOwnedHomeCount", 1).put("ownsHome", false);
        rejectUpdate(id, conflict.toString(), 400);
        var result = service.updateProfile(id, json.readTree(body));
        assertThat(result.path("revision").longValue()).isOne();
        assertThat(result.path("ownedHomes").size()).isOne();
        assertThat(result.at("/ownedHomes/0/homeKey")).isEqualTo(before.at("/ownedHomes/1/homeKey"));
        assertThat(result.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(2001);
        assertThat(result.path("disposedHomeOn").asString()).isEqualTo("2025-03-10");
        assertThat(result.path("householdOwnedHomeCount").intValue()).isOne();
        assertThat(result.path("ownsHome").asBoolean()).isTrue();
        assertThat(result.at("/factConfirmationDates/housingConfirmedOn").isNull()).isTrue();
        assertThat(result.at("/factConfirmationDates/incomeReferenceYear").intValue()).isEqualTo(2024);
        assertThat(service.profile(id)).isEqualTo(result);
    }

    @Test
    void retainedJointHomeCountsTowardsTheOpenApiLimit() {
        long id = newMember();
        var old = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE"}]}
                """));
        var input = json.createObjectNode().put("revision", 0).put("clientSchemaVersion", 2)
                .put("maritalStatus", "MARRIED").put("spouseResetConfirmed", true);
        input.putObject("spouse").put("ownsHome", true);
        var added = input.putArray("ownedHomes");
        for (int i = 0; i < 10; i++) {
            added.addObject().put("ownerRole", "SPOUSE");
        }
        rejectUpdate(id, input.toString(), 400);
        added.remove(9);
        var after = service.updateProfile(id, input);
        assertThat(after.path("ownedHomes").size()).isEqualTo(10);
        assertThat(after.at("/ownedHomes/0/homeKey")).isEqualTo(old.at("/ownedHomes/0/homeKey"));
        assertThat(after.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(after.path("revision").longValue()).isOne();
    }

    private Long homeId(long memberId, String key) {
        return transactions.execute(status -> entityManager.createQuery(
                "select h.id from MemberOwnedHome h where h.memberId = :id and h.homeKey = :key", Long.class)
                .setParameter("id", memberId).setParameter("key", key).getSingleResult());
    }

    @Test
    void replacesAndReordersAtBothLimitsPreservingIdsAndOwnerLinks() {
        long id = newMember();
        var input = json.createObjectNode().put("clientSchemaVersion", 2);
        var people = input.putArray("household");
        var properties = input.putArray("ownedHomes");
        for (int i = 0; i < 30; i++) {
            people.addObject().put("relationship", "OTHER").put("ownsHomePreviously", i % 2 == 0);
        }
        for (int i = 0; i < 10; i++) {
            properties.addObject().put("ownerRole", "HOUSEHOLD_MEMBER").put("householdMemberIndex", i);
        }
        var before = service.createProfile(id, input);
        String person = before.at("/household/9/memberKey").asString();
        String home = before.at("/ownedHomes/9/homeKey").asString();
        var pk = households.findByMemberIdAndMemberKey(id, person).orElseThrow().id();
        var propertyId = homeId(id, home);
        var next = json.createObjectNode().put("clientSchemaVersion", 2).put("revision", 0);
        var rows = next.putArray("household");
        var buildings = next.putArray("ownedHomes");
        for (int i = 29; i >= 0; i--) {
            if (i == 15) {
                rows.addObject().put("relationship", "OTHER").putNull("ownsHomePreviously");
            } else {
                rows.addObject().put("relationship", "OTHER")
                        .put("memberKey", before.path("household").get(i).path("memberKey").asString())
                        .put("ownsHomePreviously", i % 2 == 0);
            }
        }
        for (int i = 9; i >= 0; i--) {
            var row = buildings.addObject().put("ownerRole", "HOUSEHOLD_MEMBER");
            if (i == 5) {
                row.put("householdMemberIndex", 14);
            } else {
                var saved = before.path("ownedHomes").get(i);
                row.set("homeKey", saved.path("homeKey"));
                row.set("ownerMemberKey", saved.path("ownerMemberKey"));
            }
        }
        rejectUpdate(id, next.toString().replace(person, before.at("/household/8/memberKey").asString()), 400);
        rejectUpdate(id, next.toString().replace(home, before.at("/ownedHomes/8/homeKey").asString()), 400);
        transactions.executeWithoutResult(status -> {
            assertThat(service.updateProfile(id, next).path("revision").longValue()).isOne();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(before);
        var after = service.updateProfile(id, next);
        assertThat(after.path("household").size()).isEqualTo(30);
        assertThat(after.path("ownedHomes").size()).isEqualTo(10);
        assertThat(after.at("/household/14/ownsHomePreviously").isNull()).isTrue();
        assertThat(after.at("/household/14/memberKey")).isNotEqualTo(before.at("/household/15/memberKey"));
        assertThat(after.at("/ownedHomes/4/homeKey")).isNotEqualTo(before.at("/ownedHomes/5/homeKey"));
        assertThat(after.at("/ownedHomes/4/ownerMemberKey")).isEqualTo(after.at("/household/14/memberKey"));
        assertThat(after.at("/household/20/memberKey").asString()).isEqualTo(person);
        assertThat(after.at("/household/20/ownsHomePreviously")).isEqualTo(json.readTree("false"));
        assertThat(after.at("/household/21/ownsHomePreviously")).isEqualTo(json.readTree("true"));
        assertThat(after.at("/ownedHomes/0/homeKey").asString()).isEqualTo(home);
        assertThat(homeId(id, home)).isEqualTo(propertyId);
        assertThat(households.findByMemberIdAndMemberKey(id, person).orElseThrow().id()).isEqualTo(pk);
        assertThat(homes.findByMemberIdAndHomeKey(id, home).orElseThrow().householdMemberId()).isEqualTo(pk);
        assertThat(after.path("revision").longValue()).isOne();
        assertThat(service.profile(id)).isEqualTo(after);
    }

    @Test
    void removesOnlyRequestedRelationsAndPreservesJointHome() {
        long id = newMember();
        var old = service.createProfile(id, json.readTree("""
                {"household":[{"relationship":"OTHER","winningHistory":[{"wonOn":"2021-01-01"}]}],
                 "ownedHomes":[{"ownerRole":"HOUSEHOLD_MEMBER","householdMemberIndex":0},
                   {"ownerRole":"JOINT_WITH_HOUSEHOLD","householdMemberIndex":0,"builtYear":1990}]}
                """));
        String joint = old.at("/ownedHomes/1/homeKey").asString();
        Long pk = homeId(id, joint);
        String body = """
                {"revision":0,"clientSchemaVersion":2,"household":[],"ownedHomes":[]}
                """;
        transactions.executeWithoutResult(status -> {
            var saved = service.updateProfile(id, json.readTree(body));
            assertThat(saved.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(old);
        var saved = service.updateProfile(id, json.readTree(body));
        assertThat(saved.path("revision").longValue()).isOne();
        assertThat(saved.path("household").size()).isZero();
        assertThat(winnings.findByMemberIdOrderById(id)).isEmpty();
        assertThat(saved.path("ownedHomes").size()).isOne();
        assertThat(saved.at("/ownedHomes/0/homeKey").asString()).isEqualTo(joint);
        assertThat(homeId(id, joint)).isEqualTo(pk);
        assertThat(saved.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1990);
        assertThat(saved.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(homes.findByMemberIdAndHomeKey(id, joint).orElseThrow().householdMemberId()).isNull();
        rejectUpdate(id, "{\"revision\":1,\"clientSchemaVersion\":2}", 409);
        assertThat(service.profile(id)).isEqualTo(saved);
    }

    @Test
    void uncertainFactsCanChangeButOwnershipCannotAndMissingIsDifferentFromNull() {
        long id = pendingHomes();
        var old = service.profile(id);
        String body = """
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[
                  {"ownerRole":"JOINT_APPLICANT_SPOUSE","homeKey":"%s","builtYear":1991,"officialPriceWon":20000,
                   "reconfirmationResolution":"STILL_UNCERTAIN"},
                  {"ownerRole":"JOINT_APPLICANT_SPOUSE","homeKey":"%s"}]}
                """.formatted(old.at("/ownedHomes/0/homeKey").asString(), old.at("/ownedHomes/1/homeKey").asString());
        rejectUpdate(id, body.replace("\"builtYear\":1991", "\"ownershipSharePercent\":40"), 400);
        var first = service.updateProfile(id, json.readTree(body));
        assertThat(first.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1991);
        var second = service.updateProfile(id, json.readTree(body.replace("\"revision\":0", "\"revision\":1")
                .replace("\"builtYear\":1991,\"officialPriceWon\":20000", "\"officialPriceWon\":null")));
        assertThat(second.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1991);
        assertThat(second.at("/ownedHomes/0/officialPriceWon").isNull()).isTrue();
        assertThat(second.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(service.profile(id)).isEqualTo(second);
    }

    @Test
    void divorceRejectsReassignmentToFormerSpouseButKeepsUnresolvedJointHome() {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","spouse":{"ownsHome":true},
                 "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE","builtYear":1990}]}
                """));
        String key = before.at("/ownedHomes/0/homeKey").asString();
        String body = """
                {"revision":0,"clientSchemaVersion":2,"maritalStatus":"DIVORCED","spouseResetConfirmed":true,
                 "ownedHomes":[%s]}
                """;
        rejectUpdate(id, body.formatted("""
                {"ownerRole":"SPOUSE"}
                """), 400);
        rejectUpdate(id, body.formatted("""
                {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"KEEP_AS_JOINT",
                 "ownershipSharePercent":50,"hasDifferingCoOwnerTerms":false}
                """.formatted(key)), 400);
        var saved = service.updateProfile(id, json.readTree(body.formatted("")));
        assertThat(saved.at("/ownedHomes/0/homeKey").asString()).isEqualTo(key);
        assertThat(saved.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1990);
        assertThat(saved.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(saved.path("revision").longValue()).isOne();
        assertThat(service.profile(id)).isEqualTo(saved);
    }

    @Test
    void resetsPartnerAndResolvesPreviousJointOwnershipInOneWrite() {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","spouse":{"ownsHome":true},
                 "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE","builtYear":1990}]}
                """));
        String key = before.at("/ownedHomes/0/homeKey").asString();
        var saved = service.updateProfile(id, json.readTree("""
                {"revision":0,"clientSchemaVersion":2,"maritalStatus":"DIVORCED","spouseResetConfirmed":true,
                 "ownedHomes":[{"homeKey":"%s","ownerRole":"APPLICANT","reconfirmationResolution":"KEEP_AS_SOLE_APPLICANT"}]}
                """.formatted(key)));
        assertThat(saved.has("spouse")).isFalse();
        assertThat(saved.at("/ownedHomes/0/homeKey").asString()).isEqualTo(key);
        assertThat(saved.at("/ownedHomes/0/ownerRole").asString()).isEqualTo("APPLICANT");
        assertThat(saved.at("/ownedHomes/0/builtYear").intValue()).isEqualTo(1990);
        assertThat(saved.at("/ownedHomes/0/ownershipNeedsReconfirmation")).isEqualTo(json.readTree("false"));
        assertThat(saved.path("revision").longValue()).isOne();
        assertThat(service.profile(id)).isEqualTo(saved);
    }

    private long pendingHomes() {
        long id = newMember();
        service.createProfile(id, json.readTree("""
                {"ownsHome":true,"ownedHomesComplete":true,"householdOwnedHomeCount":2,"disposedHomeOn":"2023-12-31",
                 "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE"},{"ownerRole":"JOINT_APPLICANT_SPOUSE"}]}
                """));
        transactions.executeWithoutResult(status -> assertThat(homes.preserveJointHomesForReconfirmation(id)).isEqualTo(2));
        return id;
    }

    @Test
    void resolvesTwoHomesAndGeneralFactsOnceAndRollsBackAllOnFailure() {
        long id = pendingHomes();
        var before = service.profile(id);
        var first = before.at("/ownedHomes/0/homeKey").asString();
        var second = before.at("/ownedHomes/1/homeKey").asString();
        rejectUpdate(id, "{\"clientSchemaVersion\":2,\"revision\":0}", 409);
        rejectUpdate(id, "{\"clientSchemaVersion\":2,\"revision\":0,\"ownedHomes\":[]}", 409);
        rejectUpdate(id, """
                {"clientSchemaVersion":2,"revision":0,"ownedHomes":[{"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE"}]}
                """.formatted(first), 409);
        var input = json.readTree("""
                {"revision":0,"clientSchemaVersion":2,"childCount":1,"ownedHomes":[
                 {"homeKey":"%s","ownerRole":"JOINT_APPLICANT_SPOUSE","reconfirmationResolution":"DISPOSED",
                  "reconfirmedDisposedOn":"2022-01-01"},
                 {"homeKey":"%s","ownerRole":"APPLICANT","reconfirmationResolution":"KEEP_AS_SOLE_APPLICANT"}]}
                """.formatted(first, second));
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            var changed = service.updateProfile(id, input);
            assertThat(changed.path("revision").longValue()).isOne();
            assertThat(changed.path("ownedHomes").size()).isOne();
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("rollback");
        assertThat(service.profile(id)).isEqualTo(before);
        var saved = service.updateProfile(id, input);
        assertThat(saved.path("childCount").intValue()).isOne();
        assertThat(saved.path("revision").longValue()).isOne();
        assertThat(saved.path("ownedHomePreviously").asBoolean()).isTrue();
        assertThat(saved.path("disposedHomeOn").asString()).isEqualTo("2023-12-31");
        assertThat(saved.path("ownsHome").asBoolean()).isTrue();
        assertThat(saved.path("householdOwnedHomeCount").intValue()).isOne();
        assertThat(saved.at("/ownedHomes/0/homeKey").asString()).isEqualTo(second);
        assertThat(saved.at("/ownedHomes/0/ownershipNeedsReconfirmation").equals(json.readTree("false"))).isTrue();
        assertThat(saved.at("/ownedHomes/0/ownerRole").asString()).isEqualTo("APPLICANT");
        assertThat(service.profile(id)).isEqualTo(saved);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bulkSwapSucceedsButIndividualUpdatesStillViolateUniqueOrder(boolean household) {
        long id = newMember();
        var before = service.createProfile(id, json.readTree("""
                {"household":[{"relationship":"OTHER"},{"relationship":"OTHER"}],
                 "ownedHomes":[{"ownerRole":"APPLICANT"},{"ownerRole":"APPLICANT"}]}
                """));
        String reversed = household ? """
                {"revision":0,"clientSchemaVersion":2,"household":[
                 {"memberKey":"%s","relationship":"OTHER"},{"memberKey":"%s","relationship":"OTHER"}]}
                """.formatted(before.at("/household/1/memberKey").asString(), before.at("/household/0/memberKey").asString())
                : """
                {"revision":0,"clientSchemaVersion":2,"ownedHomes":[
                 {"homeKey":"%s","ownerRole":"APPLICANT"},{"homeKey":"%s","ownerRole":"APPLICANT"}]}
                """.formatted(before.at("/ownedHomes/1/homeKey").asString(), before.at("/ownedHomes/0/homeKey").asString());
        transactions.executeWithoutResult(status -> {
            var swapped = service.updateProfile(id, json.readTree(reversed));
            String field = household ? "household" : "ownedHomes";
            assertThat(swapped.path(field).get(0)).isEqualTo(before.path(field).get(1));
            assertThat(swapped.path(field).get(1)).isEqualTo(before.path(field).get(0));
            assertThat(swapped.path("revision").longValue()).isOne();
            status.setRollbackOnly();
        });
        assertThat(service.profile(id)).isEqualTo(before);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            if (household) {
                var rows = households.findByMemberIdOrderBySortOrder(id);
                rows.get(0).apply((short) 1, rows.get(0).facts());
                rows.get(1).apply((short) 0, rows.get(1).facts());
            } else {
                var rows = homes.findByMemberIdOrderBySortOrder(id);
                for (int i = 0; i < 2; i++) {
                    var row = rows.get(i);
                    row.apply((short) (1 - i), row.ownerRole(), row.householdMemberId(), row.facts());
                }
            }
            entityManager.flush();
        })).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class, sql -> {
            assertThat(sql.getSQLState()).isEqualTo("23505");
            assertThat(sql.getMessage()).contains("sort_order");
        });
        assertThat(service.profile(id)).isEqualTo(before);
    }

    @Test
    void overwriteAssignsNewKeysAndResolvesOnlyDraftOwners(@Autowired GuestDraftService drafts) {
        long id = newMember();
        var initial = drafts.create(new GuestAnswers(json.readTree("{}")), null);
        var created = service.importDraft(id, UUID.randomUUID(),
                new MemberProfileService.DraftImport(false, null), initial.token());
        var family = json.readTree("""
                {"household":[{"relationship":"OTHER"}],
                 "ownedHomes":[{"ownerRole":"HOUSEHOLD_MEMBER","householdMemberIndex":0}]}
                """);
        var draft = drafts.create(new GuestAnswers(family), null);
        var saved = service.importDraft(id, UUID.randomUUID(),
                new MemberProfileService.DraftImport(true, created.profile().required("revision").longValue()), draft.token());
        var memberKey = saved.profile().at("/household/0/memberKey").asString("");
        assertThat(memberKey).isNotBlank();
        assertThat(saved.profile().at("/ownedHomes/0/homeKey").asString("")).isNotBlank();
        assertThat(saved.profile().at("/ownedHomes/0/ownerMemberKey").asString()).isEqualTo(memberKey);

        var invalid = json.readTree("""
                {"ownedHomes":[{"ownerRole":"HOUSEHOLD_MEMBER","ownerMemberKey":"%s"}]}
                """.formatted(memberKey));
        var other = drafts.create(new GuestAnswers(invalid), null);
        var overwrite = new MemberProfileService.DraftImport(true, saved.profile().required("revision").longValue());
        var key = UUID.randomUUID();
        assertThatThrownBy(() -> service.importDraft(id, key, overwrite, other.token()))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(400));
        assertThat(service.profile(id)).isEqualTo(saved.profile());
        assertThat(drafts.get(other.token()).answers().json()).isEqualTo(invalid);
    }

    @Test
    void importPreservesFamilyKeysAndRejectsAmbiguousOrLossyReplacement(@Autowired GuestDraftService drafts) {
        long id = newMember();
        var family = json.readTree("""
                {"household":[{"memberKey":"source-member-key","relationship":"LINEAL_ASCENDANT",
                    "registeredWith":"APPLICANT","winningHistory":[{"wonOn":"2020-01-01"}]}],
                 "ownedHomes":[{"homeKey":"source-home-key","ownerRole":"HOUSEHOLD_MEMBER",
                    "ownerMemberKey":"source-member-key","assetKind":"HOUSE","housingKind":"MULTI_USER"}]}
                """);
        var token = drafts.create(new GuestAnswers(family), null).token();
        var saved = service.importDraft(id, UUID.randomUUID(), new MemberProfileService.DraftImport(false, null), token);
        var person = saved.profile().at("/household/0");
        assertThat(person.path("memberKey").asString()).isEqualTo("source-member-key");
        assertThat(person.path("registeredWith").asString()).isEqualTo("APPLICANT");
        assertThat(person.at("/winningHistory/0/wonOn").asString()).isEqualTo("2020-01-01");
        assertThat(saved.profile().at("/ownedHomes/0/homeKey").asString()).isEqualTo("source-home-key");
        assertThat(saved.profile().at("/ownedHomes/0/ownerMemberKey").asString()).isEqualTo("source-member-key");
        var overwrite = new MemberProfileService.DraftImport(true, saved.profile().required("revision").longValue());
        for (var input : List.of(family, json.readTree("{\"household\":[]}"),
                json.readTree("{\"ownedHomes\":[{\"homeKey\":\"source-home-key\",\"ownerRole\":\"APPLICANT\"}]}"))) {
            var other = drafts.create(new GuestAnswers(input), null).token();
            var key = UUID.randomUUID();
            assertThatThrownBy(() -> service.importDraft(id, key, overwrite, other))
                    .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.error().code()).isEqualTo("STATE_CONFLICT"));
            assertThat(service.profile(id)).isEqualTo(saved.profile());
            assertThat(drafts.get(other).answers().json()).isEqualTo(input);
        }
    }

    private long newMember() {
        return members.save(new MemberAccount(null, null, OffsetDateTime.now())).id();
    }

    @Test
    void createsMemberProfileWithGeneratedKeysAndPreservesInputFacts() {
        long id = newMember();
        var input = json.readTree(FAMILY);
        var created = service.createProfile(id, input);
        assertThat(input).isEqualTo(json.readTree(FAMILY));
        schemas.validateResponse("Profile", created);
        assertThat(service.profile(id)).isEqualTo(created);
        assertThat(profiles.findById(id).orElseThrow().revision()).isZero();
        assertThat(created.path("revision").longValue()).isZero();
        assertThat(created.path("applyingWith").asString()).isEqualTo("ALONE");
        assertThat(created.path("childCount")).isEqualTo(json.readTree("0"));
        assertThat(created.path("ownsHome")).isEqualTo(json.readTree("false"));
        assertThat(created.path("isHouseholder").isNull()).isTrue();
        assertThat(created.path("paidIncomeTaxForFiveYears")).isEqualTo(json.readTree("false"));
        assertThat(created.at("/spouse/paidIncomeTaxForFiveYears")).isEqualTo(json.readTree("true"));
        assertThat(created.at("/spouse/subscriptionAccount/hasAccount")).isEqualTo(json.readTree("false"));
        assertThat(created.at("/household/0/ownsHomePreviously")).isEqualTo(json.readTree("true"));
        assertThat(created.at("/household/0/winningHistory/0/wonOn").asString()).isEqualTo("2021-01-01");
        assertThat(created.at("/factConfirmationDates/householdConfirmedOn").asString()).isEqualTo("2025-01-01");
        assertThat(created.at("/factConfirmationDates/housingConfirmedOn").isNull()).isTrue();
        assertThat(created.at("/factConfirmationDates/incomeReferenceYear").intValue()).isEqualTo(2024);
        assertThat(created.at("/factConfirmationDates/assetReferenceYear").intValue()).isEqualTo(2025);
        String key = created.at("/household/0/memberKey").asString();
        String homeKey = created.at("/ownedHomes/0/homeKey").asString();
        assertThat(key).isNotBlank();
        assertThat(homeKey).isNotBlank();
        assertThat(created.at("/ownedHomes/0/ownerMemberKey").asString()).isEqualTo(key);
        var member = households.findByMemberIdAndMemberKey(id, key).orElseThrow();
        assertThat(homes.findByMemberIdAndHomeKey(id, homeKey).orElseThrow().householdMemberId()).isEqualTo(member.id());
        assertThat(winnings.findByMemberIdOrderById(id)).singleElement()
                .satisfies(win -> assertThat(win.householdMemberId()).isEqualTo(member.id()));
    }

    @Test
    void omittedRevisionCreatesOnceAndCannotOverwriteExistingData() {
        long id = newMember();
        var original = service.createProfile(id, json.readTree("{\"ownsHome\":true}"));
        assertThat(original.path("revision").longValue()).isZero();
        for (String body : new String[]{"{}", "{\"revision\":null}", "{\"revision\":0}", "{\"revision\":1}"}) {
            assertRejected(id, body, 409);
            assertThat(service.profile(id)).isEqualTo(original);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"revision\":0}", "{\"revision\":1}"})
    void numericRevisionCannotCreate(String body) {
        long id = newMember();
        assertRejected(id, body, 409);
        assertThat(profiles.findById(id)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"revision\":-1}", "{\"revision\":\"0\"}", "{\"applyingWith\":null}",
            "{\"maritalStatus\":\"SINGLE\",\"applyingWith\":\"SPOUSE\"}",
            "{\"unbornChildCount\":0}", "{\"household\":[{\"relationship\":\"OTHER\",\"name\":\"test\"}]}",
            "{\"household\":[{\"relationship\":\"OTHER\",\"memberKey\":\"foreign\"}]}",
            "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"homeKey\":\"foreign\"}]}",
            "{\"ownedHomes\":[{\"ownerRole\":\"APPLICANT\",\"ownershipNeedsReconfirmation\":false}]}"
    })
    void rejectsInvalidMemberInputBeforeWriting(String body) {
        long id = newMember();
        assertRejected(id, body, 400);
        assertThat(profiles.findById(id)).isEmpty();
    }

    private void assertRejected(long id, String body, int status) {
        assertThatThrownBy(() -> service.createProfile(id, json.readTree(body)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(status));
    }

    @Test
    void emptyFactsMatchCommittedReadAfterCreationAndClearingTheLastAnswer() {
        long id = newMember();
        var created = service.createProfile(id, json.readTree("{}"));
        assertThat(created).isEqualTo(service.profile(id));
        service.updateProfile(id, json.readTree("{\"revision\":0,\"childCount\":0}"));
        var cleared = service.updateProfile(id, json.readTree(
                "{\"revision\":1,\"clientSchemaVersion\":2,\"childCount\":null}"));
        assertThat(profiles.findById(id).orElseThrow().facts()).isNull();
        assertThat(cleared).isEqualTo(service.profile(id));
        assertThat(cleared.path("revision").longValue()).isEqualTo(2);
    }

    @Test
    void aloneRejectsSubmittedSpouseCancellationBeforeAnyWrite(@Autowired MemberAuthService auth,
                                                              @LocalServerPort int port) throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var api = profileHttp(auth, port, client);
            for (String mode : List.of("", "\"applyingWith\":\"ALONE\",")) {
                for (String answer : List.of("\"hasDisqualifiedWinCancellation\":false",
                        "\"hasDisqualifiedWinCancellation\":true", "\"disqualifiedWonOn\":\"2025-01-01\"")) {
                    api.put("""
                            {%s"maritalStatus":"MARRIED","spouse":{%s}}
                            """.formatted(mode, answer), 400);
                    assertThat(service.profile(api.memberId()).isEmpty()).isTrue();
                }
            }
            var created = api.put("""
                    {"maritalStatus":"MARRIED","hasDisqualifiedWinCancellation":true,"disqualifiedWonOn":"2025-01-01",
                     "spouse":{"ownsHome":false,"hasDisqualifiedWinCancellation":null,"disqualifiedWonOn":null}}
                    """, 200);
            assertThat(created.path("applyingWith").asString()).isEqualTo("ALONE");
            assertThat(created.path("hasDisqualifiedWinCancellation").asBoolean()).isTrue();
            var original = service.profile(api.memberId());
            for (int version : List.of(1, 2)) {
                api.put("""
                        {"revision":0,"clientSchemaVersion":%d,"maritalStatus":"MARRIED",
                         "spouse":{"hasDisqualifiedWinCancellation":false}}
                        """.formatted(version), 400);
                assertThat(service.profile(api.memberId())).isEqualTo(original);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"SPOUSE", "FIANCE"})
    void legacyOmissionKeepsModeAndAloneClearsOnlyPartnerCancellation(String mode,
                                                                    @Autowired ProfileAnswerReader reader) {
        long id = newMember();
        String status = "SPOUSE".equals(mode) ? "MARRIED" : "PRE_MARRIED";
        var input = (ObjectNode) json.readTree("""
                {"clientSchemaVersion":2,"maritalStatus":"%s","applyingWith":"%s","ownsHome":false,
                 "ownedHomePreviously":false,"householdOwnedHomeCount":1,"hasWinningHistory":false,
                 "hasDisqualifiedWinCancellation":true,"disqualifiedWonOn":"2024-01-01",
                 "spouse":{"ownsHome":true,"hasDisqualifiedWinCancellation":true,"disqualifiedWonOn":"2024-02-01",
                           "subscriptionAccount":{"hasAccount":false}},
                 "factConfirmationDates":{"housingConfirmedOn":"2025-01-01"}}
                """.formatted(status, mode));
        if ("SPOUSE".equals(mode)) {
            ((ObjectNode) input.get("spouse")).put("marriedOn", "2020-01-01");
        }
        var created = service.createProfile(id, input);
        input.remove("applyingWith");
        input.remove("spouse");
        input.remove("factConfirmationDates");
        input.put("clientSchemaVersion", 1).put("revision", 0);
        var retained = service.updateProfile(id, input);
        assertThat(retained.path("applyingWith").asString()).isEqualTo(mode);
        assertThat(retained.path("spouse")).isEqualTo(created.path("spouse"));
        assertThat(retained.at("/factConfirmationDates/housingConfirmedOn").asString()).isEqualTo("2025-01-01");

        input.put("revision", 1).put("clientSchemaVersion", 2);
        var invalid = input.deepCopy();
        invalid.putObject("spouse").put("hasDisqualifiedWinCancellation", false);
        rejectUpdate(id, invalid.toString(), 400);
        if ("SPOUSE".equals(mode)) {
            input.put("applyingWith", "ALONE");
            input.putObject("spouse").putNull("hasDisqualifiedWinCancellation").putNull("disqualifiedWonOn");
        }
        var alone = service.updateProfile(id, input);
        assertThat(alone.path("applyingWith").asString()).isEqualTo("ALONE");
        assertThat(alone.path("revision").longValue()).isEqualTo(2);
        var expected = (ObjectNode) created.path("spouse").deepCopy();
        expected.putNull("hasDisqualifiedWinCancellation").putNull("disqualifiedWonOn");
        assertThat(alone.path("spouse")).isEqualTo(expected);
        assertThat(service.profile(id)).isEqualTo(alone);
        var snapshot = reader.findMemberAnswers(id).orElseThrow();
        assertThat(snapshot.spouse().facts().hasDisqualifiedWinCancellation()).isNull();
        assertThat(snapshot.spouse().facts().disqualifiedWonOn()).isNull();
        assertThat(snapshot.applicant().hasDisqualifiedWinCancellation()).isTrue();
        assertThat(snapshot.applicant().disqualifiedWonOn()).isEqualTo(java.time.LocalDate.of(2024, 1, 1));
        assertThat(snapshot.confirmationDates().housingConfirmedOn()).isEqualTo(java.time.LocalDate.of(2025, 1, 1));
    }

    @Test
    void explicitLegacyAloneStillInvalidatesHousingWhenOtherHousingFactsChange() {
        long id = newMember();
        service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","applyingWith":"SPOUSE","ownsHome":false,"ownedHomePreviously":false,
                 "hasWinningHistory":false,"householdOwnedHomeCount":0,
                 "spouse":{"ownsHome":false,"hasDisqualifiedWinCancellation":false},
                 "factConfirmationDates":{"housingConfirmedOn":"2025-01-01"}}
                """));
        var result = service.updateProfile(id, json.readTree("""
                {"clientSchemaVersion":1,"revision":0,"applyingWith":"ALONE","ownsHome":true,
                 "ownedHomePreviously":false,"hasWinningHistory":false}
                """));
        assertThat(result.at("/spouse/hasDisqualifiedWinCancellation").isNull()).isTrue();
        assertThat(result.at("/spouse/ownsHome")).isEqualTo(json.readTree("false"));
        assertThat(result.has("factConfirmationDates")).isFalse();
    }

    @Test
    void cancellationAndTaxAnswersAreIndependentOfConfirmationDates(@Autowired ProfileAnswerReader reader) {
        long id = newMember();
        var created = service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
                 "paidIncomeTaxForFiveYears":true,"hasDisqualifiedWinCancellation":false,
                 "spouse":{"paidIncomeTaxForFiveYears":false,"hasDisqualifiedWinCancellation":true,
                           "disqualifiedWonOn":"2025-01-01"}}
                """));
        assertThat(service.profile(id)).isEqualTo(created);
        assertThat(created.at("/spouse/disqualifiedWonOn").asString()).isEqualTo("2025-01-01");
        var answers = reader.findMemberAnswers(id).orElseThrow();
        assertThat(answers.applicant().hasDisqualifiedWinCancellation()).isFalse();
        assertThat(answers.applicant().disqualifiedWonOn()).isNull();
        assertThat(answers.spouse().facts().hasDisqualifiedWinCancellation()).isTrue();
        assertThat(answers.spouse().facts().disqualifiedWonOn()).isEqualTo(java.time.LocalDate.of(2025, 1, 1));
        assertThat(answers.applicant().paidIncomeTaxForFiveYears()).isTrue();
        assertThat(answers.spouse().facts().paidIncomeTaxForFiveYears()).isFalse();
        assertThat(answers.confirmationDates()).isNull();
        rejectUpdate(id, "{\"revision\":0,\"disqualifiedWonOn\":\"2025-01-01\"}", 400);
        service.updateProfile(id, json.readTree("""
                {"revision":0,"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
                 "hasDisqualifiedWinCancellation":true,
                 "disqualifiedWonOn":"2024-02-29","spouse":{"ownsHome":false,"hasDisqualifiedWinCancellation":null}}
                """));
        var updated = reader.findMemberAnswers(id).orElseThrow();
        assertThat(updated.applicant().hasDisqualifiedWinCancellation()).isTrue();
        assertThat(updated.applicant().disqualifiedWonOn()).isEqualTo(java.time.LocalDate.of(2024, 2, 29));
        assertThat(updated.spouse().facts().hasDisqualifiedWinCancellation()).isNull();
        assertThat(updated.spouse().facts().disqualifiedWonOn()).isNull();
    }

    @Test
    void ambiguousSpouseChangesPreserveOriginalProfileAndJointOwnership() {
        long id = newMember();
        service.createProfile(id, json.readTree("""
                {"maritalStatus":"MARRIED","applyingWith":"SPOUSE","spouse":{"hasDisqualifiedWinCancellation":true},
                 "ownedHomes":[{"ownerRole":"JOINT_APPLICANT_SPOUSE"}]}
                """));
        for (var status : List.of("", "\"maritalStatus\":null,", "\"maritalStatus\":\"SINGLE\",")) {
            rejectUpdate(id, """
                    {"revision":0,"clientSchemaVersion":2,%s"spouseResetConfirmed":true,"spouse":{"ownsHome":true}}
                    """.formatted(status), 400);
        }
        for (var status : List.of("", "\"maritalStatus\":null,", "\"maritalStatus\":\"MARRIED\",")) {
            rejectUpdate(id, """
                    {"revision":0,"clientSchemaVersion":2,%s"applyingWith":"ALONE","ownedHomes":[]}
                    """.formatted(status), 409);
        }
        var changed = service.updateProfile(id, json.readTree("""
                {"revision":0,"clientSchemaVersion":2,"maritalStatus":"MARRIED","spouseResetConfirmed":true,
                 "spouse":{"ownsHome":false}}
                """));
        assertThat(changed.at("/spouse/hasDisqualifiedWinCancellation").isNull()).isTrue();
        assertThat(changed.at("/ownedHomes/0/ownershipNeedsReconfirmation").asBoolean()).isTrue();
        assertThat(changed.path("revision").longValue()).isOne();
    }

    @Test
    void housingDateTracksCancellationChangesForEachApplicant(@Autowired ProfileAnswerReader reader) {
        for (boolean spouse : List.of(false, true)) {
            long id = newMember();
            var input = (ObjectNode) json.readTree("""
                    {"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
                     "ownsHome":false,"ownedHomePreviously":false,
                     "hasWinningHistory":false,"householdOwnedHomeCount":0,"hasDisqualifiedWinCancellation":false,
                     "spouse":{"hasDisqualifiedWinCancellation":false},
                     "factConfirmationDates":{"housingConfirmedOn":"2025-01-01"}}
                    """);
            service.createProfile(id, input);
            service.updateProfile(id, input.put("revision", 0));
            var saved = reader.findMemberAnswers(id).orElseThrow();
            assertThat(saved.confirmationDates().housingConfirmedOn()).isEqualTo(java.time.LocalDate.of(2025, 1, 1));
            var person = spouse ? (ObjectNode) input.get("spouse") : input;
            person.put("hasDisqualifiedWinCancellation", true);
            service.updateProfile(id, input.put("revision", 1));
            var changed = reader.findMemberAnswers(id).orElseThrow();
            assertThat(changed.confirmationDates()).isNull();
            assertThat(changed.applicant().hasDisqualifiedWinCancellation()).isEqualTo(!spouse);
            assertThat(changed.spouse().facts().hasDisqualifiedWinCancellation()).isEqualTo(spouse);
        }
    }

    @Test
    void taxAnswersPersistWhenOnlyIncomeDateIsCleared(@Autowired ProfileAnswerReader reader) {
        long id = newMember();
        var input = (ObjectNode) json.readTree("""
                {"clientSchemaVersion":2,"maritalStatus":"MARRIED","paidIncomeTaxForFiveYears":false,
                 "spouse":{"paidIncomeTaxForFiveYears":true},"monthlyHouseholdIncomeWon":0,"householdAssetsWon":0,
                 "realEstateAssetsWon":0,"carValueWon":0,"factConfirmationDates":{"incomeAssetConfirmedOn":"2025-02-01",
                 "incomeReferenceYear":2024,"assetReferenceYear":2024}}
                """);
        service.createProfile(id, input);
        var initial = reader.findMemberAnswers(id).orElseThrow();
        assertThat(initial.confirmationDates().incomeAssetConfirmedOn()).isEqualTo(java.time.LocalDate.of(2025, 2, 1));
        ((ObjectNode) input.get("factConfirmationDates")).putNull("incomeAssetConfirmedOn");
        service.updateProfile(id, input.put("revision", 0));
        var result = reader.findMemberAnswers(id).orElseThrow();
        assertThat(result.confirmationDates()).isNull();
        assertThat(result.applicant().paidIncomeTaxForFiveYears()).isFalse();
        assertThat(result.spouse().facts().paidIncomeTaxForFiveYears()).isTrue();
    }

    @Test
    void legacyDateCannotReappearAfterExplicitClearOrHousingChange(@Autowired ProfileAnswerReader reader) {
        for (var change : List.of("\"factConfirmationDates\":{\"housingConfirmedOn\":null}",
                "\"hasDisqualifiedWinCancellation\":true")) {
            long id = newMember();
            service.createProfile(id, json.readTree("""
                    {"factAsOfDate":"2025-01-01","hasDisqualifiedWinCancellation":false}
                    """));
            var dates = reader.findMemberAnswers(id).orElseThrow().confirmationDates();
            assertThat(dates.factAsOfDate()).isEqualTo(java.time.LocalDate.of(2025, 1, 1));
            assertThat(dates.housingConfirmedOn()).isNull();
            service.updateProfile(id, json.readTree("{\"revision\":0," + change + "}"));
            assertThat(reader.findMemberAnswers(id).orElseThrow().confirmationDates()).isNull();
        }
    }

    @Test
    void simultaneousFirstWritesKeepOnlyTheWinner() throws Exception {
        long id = newMember();
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> attempt(id, start, true));
            var second = pool.submit(() -> attempt(id, start, false));
            boolean firstWon = first.get(20, TimeUnit.SECONDS);
            assertThat(second.get(20, TimeUnit.SECONDS)).isNotEqualTo(firstWon);
            var saved = profiles.findById(id).orElseThrow();
            assertThat(saved.revision()).isZero();
            assertThat(saved.facts().ownsHome()).isEqualTo(firstWon);
        }
    }

    private boolean attempt(long id, CyclicBarrier start, boolean ownsHome) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            service.createProfile(id, json.createObjectNode().put("ownsHome", ownsHome));
            return true;
        } catch (ApiException ex) {
            assertThat(ex.status()).isEqualTo(409);
            return false;
        }
    }

    @Test
    void rollbackRemovesProfileAndEveryDependentRow(@Autowired TransactionTemplate transaction,
                                                    @Autowired EntityManager entities) {
        long id = newMember();
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            service.createProfile(id, json.readTree(FAMILY));
            entities.flush();
            entities.clear();
            assertThat(homes.findByMemberIdOrderBySortOrder(id)).hasSize(1);
            assertThat(winnings.findByMemberIdOrderById(id)).hasSize(1);
            throw new IllegalStateException("rollback after profile flush");
        })).isInstanceOf(IllegalStateException.class).hasMessage("rollback after profile flush");
        assertThat(profiles.findById(id)).isEmpty();
        assertThat(spouses.findById(id)).isEmpty();
        assertThat(households.findByMemberIdOrderBySortOrder(id)).isEmpty();
        assertThat(homes.findByMemberIdOrderBySortOrder(id)).isEmpty();
        assertThat(winnings.findByMemberIdOrderById(id)).isEmpty();
        assertThat(service.createProfile(id, json.readTree("{}")).path("revision").longValue()).isZero();
    }
}
