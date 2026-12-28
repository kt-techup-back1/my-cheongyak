package kr.co.mycheongyak;

import com.nimbusds.jwt.SignedJWT;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** SQL 주입 문자열을 실제 API로 보내 조회 조건과 저장 데이터가 바뀌지 않는지 확인합니다(#432). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class SqlInjectionDefenseIntegrationTest {
    private static final String ORIGIN = "http://localhost:8080";
    private static final String PASSWORD = "fixture-password";
    private static final JsonMapper JSON = new JsonMapper();
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.origin", () -> ORIGIN);
        properties.add("my-cheongyak.jwt.issuer", () -> "https://issuer.example.test");
        properties.add("my-cheongyak.jwt.audience", () -> "mycheongyak-sqli");
        properties.add("my-cheongyak.jwt.secret-base64", () -> TestJwtKey.BASE64);
        for (String policy : List.of("signup", "account", "auth", "read", "write", "global")) {
            properties.add("my-cheongyak.rate-limit.policies." + policy + ".requests", () -> 1000);
        }
    }

    @BeforeAll
    static void announcements(@Autowired DataSource dataSource) {
        FirstIntegrationTest.setupFixture(dataSource);
    }

    @Autowired
    JdbcTemplate jdbc;

    @LocalServerPort
    int port;

    @Test
    void validationRejectsInjectionInRegionNumbersAndIds() throws Exception {
        // Given: 공고 표본이 있고, 주입 문자열은 따옴표 우회·문장 덧붙이기·주석 형태다.
        var before = rowCounts();
        var notices = rows("announcement");
        List<String> paths = new ArrayList<>();
        for (String payload : List.of("SEOUL' OR '1'='1", "SEOUL'; DROP TABLE announcement; --", "SEOUL'--",
                "SEOUL' UNION SELECT email FROM member /*")) {
            paths.add("/announcements?region=" + encode(payload));
            paths.add("/announcements/map?region=" + encode(payload) + "&bbox=126&bbox=37&bbox=128&bbox=38");
        }
        for (String payload : List.of("1 OR 1=1", "1' OR '1'='1", "1--", "0 UNION SELECT 1")) {
            paths.add("/announcements?page=" + encode(payload));
            paths.add("/announcements?size=" + encode(payload));
            paths.add("/announcements/" + encode(payload).replace("+", "%20"));
            paths.add("/announcements/1024/complexes/" + encode(payload).replace("+", "%20") + "/facilities");
        }

        for (String path : paths) {
            // When: 검증이 있는 쿼리·경로 값으로 보낸다.
            var response = send(request(path).GET());

            // Then: 계약의 400이며 SQL·DB 오류 내용이 없다.
            assertThat(response.statusCode()).as(path).isEqualTo(400);
            assertThat(JSON.readTree(response.body()).path("code").asString()).as(path).isEqualTo("INVALID_REQUEST");
            assertNoDatabaseDetail(response);
        }
        assertThat(rowCounts()).isEqualTo(before);
        assertThat(rows("announcement")).isEqualTo(notices);
    }

    @Test
    void loginCannotBeBypassedByInjectedEmailOrPassword() throws Exception {
        // Given: 가입한 계정이 하나 있고 로그인한 적이 없다.
        String victim = "sqli-victim@example.test";
        assertThat(signUp(victim, PASSWORD).statusCode()).isEqualTo(201);
        var before = rowCounts();
        var members = rows("member");

        // When: 공백 없이 이메일 형식을 통과하는 주입 문자열과, 비밀번호 주입 문자열로 로그인한다.
        List<Map<String, String>> attempts = List.of(
                credentials(victim + "'--", "wrong-password"),
                credentials(victim + "'/*", "wrong-password"),
                credentials("'or'1'='1'--@example.test", "wrong-password"),
                credentials("'or/**/1=1;--@example.test", PASSWORD),
                credentials(victim, "' OR '1'='1"),
                credentials(victim, "'; DELETE FROM member; --"),
                credentials(victim, PASSWORD + "'--"));
        for (var attempt : attempts) {
            var response = post("/auth/login", JSON.writeValueAsString(attempt), null);

            // Then: 인증 실패이며 토큰과 세션이 생기지 않는다.
            assertThat(response.statusCode()).as(attempt.toString()).isEqualTo(401);
            assertThat(response.body()).doesNotContain("accessToken");
            assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
            assertNoDatabaseDetail(response);
        }
        assertThat(rowCounts()).isEqualTo(before);
        assertThat(rows("member")).isEqualTo(members);

        // 공백이 있는 이메일은 DB에 닿기 전에 400입니다.
        var spaced = post("/auth/login", JSON.writeValueAsString(
                credentials("' OR '1'='1@example.test", PASSWORD)), null);
        assertThat(spaced.statusCode()).isEqualTo(400);
        assertNoDatabaseDetail(spaced);
    }

    @Test
    void signUpStoresInjectionStringsLiterally() throws Exception {
        // Given: 기존 계정이 있다.
        String bystander = "sqli-bystander@example.test";
        assertThat(signUp(bystander, PASSWORD).statusCode()).isEqualTo(201);
        var bystanderRow = jdbc.queryForMap("select * from member where email = ?", bystander);
        long members = count("member");
        long settings = count("notification_setting");
        String email = "x','admin');drop/**/table/**/member;--@example.test";
        String password = "' OR '1'='1' --";

        // When: 주입 문자열로 가입한다.
        var response = signUp(email, password);

        // Then: 글자 그대로 일반 회원 한 명만 늘고 기존 행은 그대로다.
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(count("member")).isEqualTo(members + 1);
        assertThat(count("notification_setting")).isEqualTo(settings + 12);
        var created = jdbc.queryForMap("select * from member where email = ?", email);
        assertThat(created.get("role")).isEqualTo("USER");
        assertThat(jdbc.queryForMap("select * from member where email = ?", bystander)).isEqualTo(bystanderRow);

        // When·Then: 같은 문자열로만 그 계정에 로그인된다.
        assertThat(post("/auth/login", JSON.writeValueAsString(credentials(email, "' OR '1'='1")), null)
                .statusCode()).isEqualTo(401);
        var login = post("/auth/login", JSON.writeValueAsString(credentials(email, password)), null);
        assertThat(login.statusCode()).isEqualTo(200);
        var claims = SignedJWT.parse(JSON.readTree(login.body()).path("accessToken").asString()).getJWTClaimsSet();
        assertThat(claims.getSubject()).isEqualTo(created.get("id").toString());
        assertThat(claims.getStringClaim("role")).isEqualTo("USER");
    }

    @Test
    void importedKeysAndProfileStringsAreUsedOnlyAsValues() throws Exception {
        // Given: 다른 회원의 프로필이 있고, 프로필 저장은 서버가 발급하지 않은 식별 키를 거절한다.
        String other = member("sqli-other@example.test");
        var otherSaved = put("/members/me/profile", """
                {"clientSchemaVersion":2,"supportStatus":"NONE","ownedHomesComplete":true,
                 "household":[{"relationship":"OTHER"}],"ownedHomes":[{"ownerRole":"APPLICANT"}]}
                """, other);
        assertThat(otherSaved.statusCode()).as(otherSaved.body()).isEqualTo(200);
        var otherRows = profileRows(memberId("sqli-other@example.test"));
        String token = member("sqli-profile@example.test");
        long id = memberId("sqli-profile@example.test");
        String quoted = "' OR '1'='1";
        String stacked = "x'); DELETE FROM member; --";
        String commented = "a\",\"b}'/*";
        var forged = put("/members/me/profile", """
                {"clientSchemaVersion":2,"ownedHomes":[{"homeKey":"' OR '1'='1","ownerRole":"APPLICANT"}]}
                """, token);
        assertThat(forged.statusCode()).isEqualTo(400);
        assertNoDatabaseDetail(forged);
        assertThat(storedHomeKeys(id)).isEmpty();

        // When: 비회원 초안의 키와 자유 문자열에 주입 문자열을 넣고 회원 프로필로 옮긴다.
        var draft = post("/guest/draft", profile(null, "MARRIED", quoted, stacked,
                List.of(home(quoted), home(stacked), home(commented)), ""), null);
        assertThat(draft.statusCode()).as(draft.body()).isEqualTo(201);
        var imported = importDraft(token, draft);

        // Then: 응답과 DB에 글자 그대로 남는다.
        assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
        var saved = JSON.readTree(imported.body());
        assertThat(saved.path("supportStatus").asString()).isEqualTo(quoted);
        assertThat(saved.at("/winningHistory/0/type").asString()).isEqualTo(stacked);
        assertThat(saved.at("/household/0/memberKey").asString()).isEqualTo(stacked);
        assertThat(homeKeys(saved)).containsExactly(quoted, stacked, commented);
        assertThat(jdbc.queryForObject("select support_status from member_profile where member_id = ?",
                String.class, id)).isEqualTo(quoted);
        assertThat(jdbc.queryForList("select type from member_winning_record where member_id = ?",
                String.class, id)).containsExactly(stacked);
        assertThat(storedHomeKeys(id)).containsExactly(quoted, stacked, commented);

        // When: 순서를 바꾸고 하나를 지운다(키를 쓰는 native 갱신·삭제).
        var replaced = put("/members/me/profile", profile(0, "MARRIED", quoted, stacked,
                List.of(home(commented), home(quoted)), ""), token);

        // Then: 고른 키만 지워진다.
        assertThat(replaced.statusCode()).as(replaced.body()).isEqualTo(200);
        assertThat(storedHomeKeys(id)).containsExactly(commented, quoted);

        // Given: 혼인 관계를 끝내 공동 소유 주택 두 채가 재확인 대상이 된다.
        String joint = home(quoted).replace("APPLICANT", "JOINT_APPLICANT_SPOUSE");
        String kept = home(commented).replace("APPLICANT", "JOINT_APPLICANT_SPOUSE");
        var shared = put("/members/me/profile", profile(1, "MARRIED", quoted, stacked,
                List.of(kept, joint), ""), token);
        assertThat(shared.statusCode()).as(shared.body()).isEqualTo(200);
        var reset = put("/members/me/profile", profile(2, "DIVORCED", quoted, stacked,
                List.of(kept, joint), ",\"spouseResetConfirmed\":true"), token);
        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(200);
        assertThat(storedHomeKeys(id)).containsExactly(commented, quoted);

        // When: 저장된 주입 문자열 키 하나를 지정해 처분 처리한다(JdbcClient 조회).
        var disposed = put("/members/me/profile", profile(3, "DIVORCED", quoted, stacked,
                List.of(kept, joint.replace("}",
                        ",\"reconfirmationResolution\":\"DISPOSED\",\"reconfirmedDisposedOn\":\"2025-01-01\"}")),
                ""), token);

        // Then: 그 주택만 지워지고 다른 회원의 행은 그대로다.
        assertThat(disposed.statusCode()).as(disposed.body()).isEqualTo(200);
        assertThat(storedHomeKeys(id)).containsExactly(commented);
        assertThat(profileRows(memberId("sqli-other@example.test"))).isEqualTo(otherRows);
    }

    @Test
    void removingHouseholdMemberWithInjectedKeyDeletesOnlyThatMember() throws Exception {
        // Given: 다른 회원의 세대원과, 주입 문자열을 키로 가진 본인 세대원 셋을 둔다.
        String other = member("sqli-household-other@example.test");
        var otherSaved = put("/members/me/profile", """
                {"clientSchemaVersion":2,"household":[{"relationship":"OTHER","birthDate":"1960-01-01"},
                 {"relationship":"LINEAL_DESCENDANT"}]}
                """, other);
        assertThat(otherSaved.statusCode()).as(otherSaved.body()).isEqualTo(200);
        long otherId = memberId("sqli-household-other@example.test");
        var otherRows = profileRows(otherId);
        String token = member("sqli-household@example.test");
        long id = memberId("sqli-household@example.test");
        String stacked = "x'); DELETE FROM member; --";
        String commented = "a\",\"b}'/*";
        String bypass = "' OR '1'='1";
        String members = """
                {"memberKey":%s,"relationship":"LINEAL_ASCENDANT","birthDate":"1961-02-03"},
                {"memberKey":%s,"relationship":"LINEAL_DESCENDANT","birthDate":"2001-04-05"}"""
                .formatted(JSON.writeValueAsString(stacked), JSON.writeValueAsString(commented));
        // 남는 세대원과의 공동 소유 주택은 삭제 쿼리의 연결 해제 대상이 아니어야 한다.
        String homes = """
                "ownedHomesComplete":true,"ownedHomes":[
                 {"homeKey":"joint-home","ownerRole":"JOINT_WITH_HOUSEHOLD","ownerMemberKey":%s}]"""
                .formatted(JSON.writeValueAsString(stacked));
        var draft = post("/guest/draft", """
                {"household":[%s,{"memberKey":%s,"relationship":"OTHER"}],%s}
                """.formatted(members, JSON.writeValueAsString(bypass), homes), null);
        assertThat(draft.statusCode()).as(draft.body()).isEqualTo(201);
        var imported = importDraft(token, draft);
        assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
        assertThat(storedMemberKeys(id)).containsExactly(stacked, commented, bypass);
        var keptRows = householdRows(id).subList(0, 2);
        var homeRows = homeRows(id);

        // When: 조건 우회형 키의 세대원 하나를 뺀다.
        var removed = put("/members/me/profile", """
                {"clientSchemaVersion":2,"revision":0,"household":[%s],%s}
                """.formatted(members, homes), token);

        // Then: 그 한 명만 지워지고 남은 세대원·공동 소유 주택·다른 회원의 행은 그대로다.
        assertThat(removed.statusCode()).as(removed.body()).isEqualTo(200);
        assertThat(householdRows(id)).isEqualTo(keptRows);
        assertThat(homeRows(id)).isEqualTo(homeRows);
        assertThat(profileRows(otherId)).isEqualTo(otherRows);
    }

    @Test
    void guestDraftStringsAreStoredAsJsonValues() throws Exception {
        // Given: 전용 테스트 DB의 초안을 비우고 다른 비회원의 초안을 하나 만든다.
        jdbc.update("delete from guest_draft");
        var other = post("/guest/draft", """
                {"supportStatus":"NONE"}""", null);
        assertThat(other.statusCode()).isEqualTo(201);
        var otherRows = rows("guest_draft");
        String insert = "'); DELETE FROM guest_draft; --";
        String update = "' WHERE '1'='1' /*";

        // When: 주입 문자열로 초안을 만든다(native INSERT).
        var created = post("/guest/draft", JSON.writeValueAsString(Map.of("supportStatus", insert)), null);

        // Then: 새 행 하나에 글자 그대로 저장된다.
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        assertThat(rows("guest_draft")).hasSize(otherRows.size() + 1).containsAll(otherRows);
        String cookie = created.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        assertThat(cookie).startsWith(GuestDraftService.COOKIE_NAME + "=");
        assertThat(storedSupportStatuses()).containsExactlyInAnyOrder("NONE", insert);

        // When: 다른 주입 문자열로 교체한다(native UPDATE).
        var replaced = send(request("/guest/draft").header("Cookie", cookie)
                .PUT(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(Map.of("supportStatus", update)))));

        // Then: 본인 행만 바뀌고 다시 읽어도 같은 값이다.
        assertThat(replaced.statusCode()).as(replaced.body()).isEqualTo(200);
        var read = send(request("/guest/draft").header("Cookie", cookie).GET());
        assertThat(JSON.readTree(read.body()).at("/answers/supportStatus").asString()).isEqualTo(update);
        assertThat(storedSupportStatuses()).containsExactlyInAnyOrder("NONE", update);
        assertThat(rows("guest_draft")).containsAll(otherRows);
    }

    /** revision이 null이면 비회원 초안, 아니면 회원 프로필 교체 본문입니다. */
    private static String profile(Integer revision, String maritalStatus, String status, String text,
                                  List<String> homes, String extra) {
        String version = revision == null ? "" : "\"clientSchemaVersion\":2,\"revision\":" + revision + ",";
        return """
                {%s"maritalStatus":"%s"%s,"supportStatus":%s,
                 "winningHistory":[{"wonOn":"2018-01-01","type":%s}],
                 "household":[{"memberKey":%s,"relationship":"OTHER"}],
                 "ownedHomesComplete":true,"ownedHomes":[%s]}
                """.formatted(version, maritalStatus, extra, JSON.writeValueAsString(status),
                JSON.writeValueAsString(text), JSON.writeValueAsString(text), String.join(",", homes));
    }

    private static String home(String key) {
        return "{\"homeKey\":" + JSON.writeValueAsString(key) + ",\"ownerRole\":\"APPLICANT\"}";
    }

    private static List<String> homeKeys(JsonNode profile) {
        return profile.path("ownedHomes").valueStream().map(home -> home.path("homeKey").asString()).toList();
    }

    private List<String> storedHomeKeys(long memberId) {
        return jdbc.queryForList("select home_key from member_owned_home where member_id = ? order by sort_order",
                String.class, memberId);
    }

    private List<String> storedSupportStatuses() {
        return jdbc.queryForList("select answers ->> 'supportStatus' from guest_draft", String.class);
    }

    private List<String> profileRows(long memberId) {
        return jdbc.queryForList("""
                select row_to_json(p)::text from member_profile p where member_id = ?
                union all select row_to_json(h)::text from member_owned_home h where member_id = ?
                union all select row_to_json(m)::text from member_household_member m where member_id = ?
                """, String.class, memberId, memberId, memberId);
    }

    private List<String> householdRows(long memberId) {
        return jdbc.queryForList("""
                select row_to_json(m)::text from member_household_member m where member_id = ? order by sort_order
                """, String.class, memberId);
    }

    private List<String> homeRows(long memberId) {
        return jdbc.queryForList("""
                select row_to_json(h)::text from member_owned_home h where member_id = ? order by sort_order
                """, String.class, memberId);
    }

    private List<String> storedMemberKeys(long memberId) {
        return jdbc.queryForList("select member_key from member_household_member where member_id = ? order by sort_order",
                String.class, memberId);
    }

    private HttpResponse<String> importDraft(String token, HttpResponse<String> draft) throws Exception {
        return send(authorized("/members/me/profile/import-draft", token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .header("Cookie", draft.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0])
                .POST(HttpRequest.BodyPublishers.ofString("{\"consent\":true,\"overwriteExisting\":false}")));
    }

    private List<String> rows(String table) {
        return jdbc.queryForList("select row_to_json(t)::text from " + table + " t order by 1", String.class);
    }

    private Map<String, Long> rowCounts() {
        var counts = new TreeMap<String, Long>();
        jdbc.queryForList("select tablename from pg_tables where schemaname = 'public'", String.class)
                .forEach(table -> counts.put(table, count(table)));
        return counts;
    }

    private long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }

    private long memberId(String email) {
        return jdbc.queryForObject("select id from member where email = ?", Long.class, email);
    }

    private String member(String email) throws Exception {
        assertThat(signUp(email, PASSWORD).statusCode()).isEqualTo(201);
        var login = post("/auth/login", JSON.writeValueAsString(credentials(email, PASSWORD)), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return JSON.readTree(login.body()).path("accessToken").asString();
    }

    private static Map<String, String> credentials(String email, String password) {
        return Map.of("email", email, "password", password);
    }

    private HttpResponse<String> signUp(String email, String password) throws Exception {
        return post("/auth/signup", JSON.writeValueAsString(Map.of("email", email, "password", password,
                "notificationChoice", Map.of("inApp", true, "email", false))), null);
    }

    private HttpResponse<String> post(String path, String body, String token) throws Exception {
        return send(authorized(path, token).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResponse<String> put(String path, String body, String token) throws Exception {
        return send(authorized(path, token).PUT(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpRequest.Builder authorized(String path, String token) {
        var request = request(path);
        return token == null ? request : request.header("Authorization", "Bearer " + token);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1" + path))
                .header("Origin", ORIGIN).header("Content-Type", "application/json");
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void assertNoDatabaseDetail(HttpResponse<String> response) {
        assertThat(response.body().toLowerCase(Locale.ROOT))
                .doesNotContain("sql", "syntax", "postgres", "hibernate", "exception", "constraint", "relation");
    }
}
