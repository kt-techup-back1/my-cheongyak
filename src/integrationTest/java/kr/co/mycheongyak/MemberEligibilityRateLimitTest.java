package kr.co.mycheongyak;

import org.junit.jupiter.api.Test;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "my-cheongyak.rate-limit.policies.compute.requests=2",
        "my-cheongyak.rate-limit.policies.compute.period=1h"
})
@ActiveProfiles("test")
@Testcontainers
class MemberEligibilityRateLimitTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        FirstIntegrationTest.configure(properties, POSTGRES, true);
    }

    @Test
    void changingApplicantDoesNotResetComputeLimit(@LocalServerPort int port, @Autowired JdbcTemplate jdbc) throws Exception {
        HouseholdEligibilityIntegrationTest.seed(jdbc.getDataSource());
        long id = jdbc.queryForObject("insert into member (role, created_at, updated_at) values ('USER', now(), now()) returning id",
                Long.class);
        var token = FirstIntegrationTest.sessionToken(jdbc, id, "USER");
        var client = HttpClient.newHttpClient();
        var url = "http://localhost:" + port + "/api/v1/announcements/1024/supplies/2050/eligibility?applicant=";
        var request = HttpRequest.newBuilder().header("Origin", "http://localhost:8080")
                .header("Authorization", "Bearer " + token).POST(HttpRequest.BodyPublishers.noBody());
        for (String role : java.util.List.of("SELF", "SPOUSE")) {
            var response = client.send(request.uri(URI.create(url + role)).build(), HttpResponse.BodyHandlers.ofString());
            var result = MemberEligibilityResponseContract.success(response);
            assertThat(result.required("applicant").asString()).isEqualTo(role);
        }
        var limited = client.send(request.uri(URI.create(url + "SELF")).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(MemberEligibilityResponseContract.errorCode(limited, 429)).isEqualTo("RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After").orElseThrow()).matches("[1-9][0-9]*");
    }
}
