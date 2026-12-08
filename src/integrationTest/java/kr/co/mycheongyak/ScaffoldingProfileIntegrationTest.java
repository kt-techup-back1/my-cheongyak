package kr.co.mycheongyak;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class ScaffoldingProfileIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @ParameterizedTest
    @ValueSource(strings = {"", "development,demo"})
    void restrictsScaffoldingOutsideDevelopment(String profiles) throws Exception {
        try (var app = new SpringApplicationBuilder(MyCheongyakApplication.class).run(
                "--spring.profiles.active=" + profiles, "--server.port=0",
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.flyway.enabled=true", "--my-cheongyak.origin=http://localhost:8080");
             var client = HttpClient.newHttpClient()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            assertThat(get(client, port, "/api/v1/announcements/0").statusCode()).isEqualTo(400);
            assertThat(get(client, port, "/api/v1/announcements").statusCode()).isEqualTo(403);
            assertThat(get(client, port, "/api/v1/guest/draft").statusCode()).isEqualTo(403);
            assertThat(get(client, port, "/api/v1/announcements/1024/supplies/2050/eligibility").statusCode())
                    .isEqualTo(403);
            assertThat(get(client, port, "/error").statusCode()).isEqualTo(403);
            assertThat(get(client, port, "/api/v1/unknown").statusCode()).isEqualTo(404);
            var contract = get(client, port, "/dev/openapi");
            if (profiles.isEmpty()) {
                assertThat(contract.statusCode()).isEqualTo(403);
                assertThat(get(client, port, "/swagger-ui.html").statusCode()).isEqualTo(403);
            } else {
                assertThat(contract.statusCode()).isEqualTo(200);
                var paths = new JsonMapper().readTree(contract.body()).path("paths");
                assertThat(paths.propertyNames()).containsExactly("/announcements/{announcementId}");
                assertThat(get(client, port, "/swagger-ui/index.html").statusCode()).isEqualTo(200);
            }
        }
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
