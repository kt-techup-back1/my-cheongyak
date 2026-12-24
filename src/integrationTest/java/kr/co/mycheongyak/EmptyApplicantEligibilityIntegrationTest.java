package kr.co.mycheongyak;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 본인 항목이 하나도 없는 저장 프로필로 특별공급 5종을 분석합니다(#302).
 *
 * <p>프로필 저장 API를 거쳐야 본인 정보가 null인 상태가 그대로 재현되므로 HTTP로 저장하고 분석합니다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
class EmptyApplicantEligibilityIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        FirstIntegrationTest.configure(properties, POSTGRES, true);
    }

    @BeforeAll
    static void seed(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
        // 주택 유형이 UNKNOWN이면 판정 전에 끝나 결함이 가려집니다.
        new JdbcTemplate(dataSource).update("update announcement set housing_type = 'PRIVATE_APT' where id = 1024");
    }

    @LocalServerPort
    int port;

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"revision\":null}",
        "{\"revision\":null,\"maritalStatus\":\"SINGLE\",\"applyingWith\":\"ALONE\"}"
    })
    void emptyApplicantIsReportedAsNotAnswered(String profile, @Autowired JdbcTemplate jdbc)
            throws Exception {
        long id = jdbc.queryForObject(
                "insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        String token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var saved = send(token, "PUT", "/api/v1/members/me/profile", HttpRequest.BodyPublishers.ofString(profile));
        assertThat(saved.statusCode()).as(saved.body()).isEqualTo(200);

        var familyCodes = List.of("SP-MULTI", "SP-MARRY", "SP-ELDER", "SP-FIRST", "SP-NEW");
        for (int i = 0; i < familyCodes.size(); i++) {
            long supplyId = 2052 + i;
            var response = send(token, "POST",
                    "/api/v1/announcements/1024/supplies/" + supplyId + "/eligibility",
                    HttpRequest.BodyPublishers.noBody());
            assertThat(response.statusCode()).as("%d %s", supplyId, response.body()).isEqualTo(200);
            var statuses = statuses(MemberEligibilityResponseContract.success(response));
            String familyCode = familyCodes.get(i);
            assertThat(statuses).as("%d", supplyId)
                    .containsEntry(familyCode, "NOT_ANSWERED")
                    .containsEntry("HOUSEHOLD_HOMELESS", "NOT_ANSWERED")
                    .containsEntry("REWINNING_RESTRICTION", "NOT_ANSWERED")
                    .containsEntry("SPECIAL_SUPPLY_ONCE", "NOT_ANSWERED");
        }
    }

    private HttpResponse<String> send(String token, String method, String path, HttpRequest.BodyPublisher body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).header("Origin", ORIGIN)
                .header("Content-Type", "application/json")
                .method(method, body).build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static HashMap<String, String> statuses(JsonNode result) {
        var statuses = new HashMap<String, String>();
        for (var check : result.path("checks")) {
            statuses.put(check.path("conditionCode").asString(), check.path("status").asString());
        }
        return statuses;
    }
}
