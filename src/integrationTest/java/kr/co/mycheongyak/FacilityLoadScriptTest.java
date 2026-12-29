package kr.co.mycheongyak;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 시설 적재 스크립트({@code scripts/facility/load.sql})를 최신 스키마에 psql로 그대로 실행합니다(#257). */
@Testcontainers
class FacilityLoadScriptTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    private static final String HEADER = "source,source_key,category,region,name,latitude,longitude,fetched_at";
    private static final String SNAPSHOT = """
            select id, source, source_key, category, name, latitude, longitude, fetched_at, xmin::text
            from facility order by id
            """;

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        var dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(dataSource).load().migrate();
        jdbc = new JdbcTemplate(dataSource);
        POSTGRES.copyFileToContainer(MountableFile.forHostPath("scripts/facility/load.sql"), "/load.sql");
    }

    @BeforeEach
    void clear() {
        jdbc.update("delete from walking_route_cache");
        jdbc.update("delete from facility");
    }

    @Test
    void munraeSampleLoadsEveryListedCategoryAndRerunningChangesNothing() throws Exception {
        var sample = Files.readAllLines(Path.of("fixtures/facilities-munrae.csv"));

        assertSucceeds(load(sample));
        var first = jdbc.queryForList(SNAPSHOT);
        assertSucceeds(load(sample));

        // xmin까지 같으므로 두 번째 실행은 행을 다시 쓰지도 않았습니다.
        assertThat(jdbc.queryForList(SNAPSHOT)).isEqualTo(first).hasSize(sample.size() - 1);
        assertThat(jdbc.queryForList("select distinct category from facility", String.class))
                .containsExactlyInAnyOrder("SUBWAY", "BUS_STOP", "CONVENIENCE_STORE", "SUPERMARKET", "MEDICAL",
                        "ELEMENTARY_SCHOOL", "GYM", "PARK");
    }

    @Test
    void changedRowsKeepTheirIdAndOtherSourcesAreUntouched() throws Exception {
        assertSucceeds(load(rows(park("1", "서울", "옛 이름", "37.5", "126.9"), park("2", "경기", "나", "37.4", "127.1"),
                row("bus", "1", "BUS_STOP", "서울", "정류장", "37.5", "126.9"),
                row("bus", "2", "BUS_STOP", "경기", "정류장", "37.4", "127.1"))));
        long id = id("1");

        var result = load(rows(park("1", "서울", "새 이름", "37.51", "126.91"), park("2", "경기", "나", "37.4", "127.1")));

        assertSucceeds(result);
        assertThat(id("1")).isEqualTo(id);
        assertThat(jdbc.queryForMap("select name, latitude::text, longitude::text from facility where id = ?", id))
                .isEqualTo(Map.of("name", "새 이름", "latitude", "37.510000", "longitude", "126.910000"));
        assertThat(count("bus")).isEqualTo(2);
    }

    @Test
    void excludesUnusableRowsWithReasonsAndKeepsFacilitiesSharingAPoint() throws Exception {
        var result = load(rows(
                park("1", "서울", "가", "37.5", "126.9"), park("2", "서울", "같은 건물", "37.5", "126.9"),
                park("3", "경기", "나", "37.4", "127.1"), park("3", "경기", "나 중복", "37.4", "127.1"),
                park("4", "서울", "좌표 없음", "", "126.9"), park("5", "서울", "숫자 아님", "NaN", "126.9"),
                park("6", "경기", "광주광역시 좌표", "35.16", "126.88"), park("7", "서울", "뒤바뀜", "126.9", "37.5"),
                park("8", "", "부산", "35.1", "129.0"), park("9", "서울", "", "37.5", "126.9")));

        assertSucceeds(result);
        assertThat(jdbc.queryForList("select source_key || name from facility order by 1", String.class))
                .containsExactly("1가", "2같은 건물", "3나");
        assertThat(result.getStdout()).contains("park|서울·경기 밖|1", "park|좌표 없음|2",
                "park|범위 밖 좌표|2", "park|이름 없음|1", "park|같은 키 중복|1");
    }

    @Test
    void emptyTruncatedOrRenamedInputKeepsExistingRows() throws Exception {
        assertSucceeds(load(valid(1, 10)));
        var before = jdbc.queryForList(SNAPSHOT);

        for (var broken : List.of(List.<String>of(), List.of(HEADER), List.of(HEADER, "park,1,PARK,서울,가"),
                List.of(HEADER.replace("name", "title"), park("1", "서울", "가", "37.5", "126.9")),
                rows(park("1", "부산", "가", "35.1", "129.0")))) {
            assertThat(load(broken).getExitCode()).as(broken.toString()).isNotZero();
            assertThat(jdbc.queryForList(SNAPSHOT)).isEqualTo(before);
        }
    }

    @Test
    void failsWhenACategoryHasOnlyOneRegion() throws Exception {
        var result = load(rows(park("1", "서울", "가", "37.5", "126.9"), park("2", "서울", "나", "37.5", "126.9"),
                park("3", "경기", "좌표 없음", "", "")));

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("한 지역이 0건", "PARK 서울 2건·경기 0건");
        assertThat(count("park")).isZero();
    }

    @Test
    void preservesExistingFacilityAndCacheWhenItsKeyStillAppearsWithInvalidCoordinates() throws Exception {
        assertSucceeds(load(valid(1, 20)));
        long preservedId = id("1");
        long removedId = id("2");
        jdbc.update("""
                insert into walking_route_cache (complex_id, facility_id, distance_meters, duration_seconds,
                    provider, fetched_at, expires_at)
                select ?, id, 1, 1, 'KAKAO_WALK', now(), now() from facility where id in (?, ?)
                """, complex("preserved-facility"), preservedId, removedId);
        var before = jdbc.queryForMap("select * from facility where id = ?", preservedId);

        var refresh = valid(3, 20);
        refresh.add(park("1", "경기", "좌표가 빠진 새 입력", "", "127.1"));
        refresh.add(park("21", "경기", "새 공원", "37.4", "127.1"));
        var result = load(refresh);

        assertSucceeds(result);
        assertThat(result.getStdout()).contains("park|좌표 없음|1");
        assertThat(jdbc.queryForMap("select * from facility where id = ?", preservedId)).isEqualTo(before);
        assertThat(jdbc.queryForList("select facility_id from walking_route_cache", Long.class))
                .containsExactly(preservedId);
        assertThat(jdbc.queryForList("select id from facility where id = ?", Long.class, removedId)).isEmpty();
        assertThat(id("21")).isPositive();
    }

    @Test
    void refusesSnapshotWithWhitespaceOnlyIdentifierAndKeepsExistingRows() throws Exception {
        assertSucceeds(load(valid(1, 10)));
        var before = jdbc.queryForList(SNAPSHOT);
        var snapshot = valid(2, 10);
        snapshot.add(park("  ", "경기", "식별자를 잃은 공원", "37.4", "127.1"));

        var result = load(snapshot);

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("원본 식별자");
        assertThat(jdbc.queryForList(SNAPSHOT)).isEqualTo(before);
    }

    @Test
    void preservesPreviouslyImportedParkKeysThatRequireManualReconciliation() throws Exception {
        String source = "data.go.kr/15012890";
        jdbc.update("""
                insert into facility (source, source_key, category, name, latitude, longitude, fetched_at)
                values (?, '123-1#마루', 'PARK', '마루', 37.4, 127.1, now()),
                       (?, '456-2', 'PARK', '공원', 37.5, 126.9, now())
                """, source, source);
        var before = jdbc.queryForList(SNAPSHOT);

        var result = load(rows(row(source, "123-1", "PARK", "경기", "마루", "37.4", "127.1"),
                row(source, "456-2", "PARK", "서울", "공원", "37.5", "126.9"),
                row("bus", "1", "BUS_STOP", "서울", "정류장", "37.5", "126.9"),
                row("bus", "2", "BUS_STOP", "경기", "정류장", "37.4", "127.1")), "-v", "allow_shrink=1");

        assertSucceeds(result);
        assertThat(result.getStderr()).contains("이전 방식의 공원 키");
        assertThat(jdbc.queryForList(SNAPSHOT)).filteredOn(row -> source.equals(row.get("source"))).isEqualTo(before);
        assertThat(count("bus")).isEqualTo(2);
    }

    /** 10%까지는 폐업·이전으로 보고 지웁니다. 행이 적으면 한 행도 10%를 넘으므로 사람이 확인하게 합니다. */
    @Test
    void removesVanishedFacilitiesUpToTenPercentOnly() throws Exception {
        assertSucceeds(load(valid(1, 20)));
        long complex = complex("vanished-facilities");
        jdbc.update("""
                insert into walking_route_cache (complex_id, facility_id, distance_meters, duration_seconds,
                    provider, fetched_at, expires_at)
                select ?, id, 1, 1, 'KAKAO_WALK', now(), now() from facility
                """, complex);

        var tooMany = load(valid(4, 20));
        assertThat(tooMany.getExitCode()).isNotZero();
        assertThat(tooMany.getStderr()).contains("park PARK 20건 중 3건");
        assertThat(count("park")).isEqualTo(20);

        assertSucceeds(load(valid(3, 20)));
        assertThat(count("park")).isEqualTo(18);
        assertThat(jdbc.queryForObject("select count(*) from walking_route_cache", Integer.class)).isEqualTo(18);

        assertSucceeds(load(valid(3, 20), "-v", "allow_shrink=1"));
        assertSucceeds(load(valid(15, 20), "-v", "allow_shrink=1"));
        assertThat(count("park")).isEqualTo(6);
        assertThat(load(valid(16, 20)).getExitCode()).as("6건 중 1건").isNotZero();
        assertThat(count("park")).isEqualTo(6);
    }

    /** 한 원본에서 한 카테고리만 사라져도 원본 전체 비율에 묻히지 않습니다. */
    @Test
    void shrinkIsCheckedPerCategory() throws Exception {
        var shops = new ArrayList<>(valid(1, 30));
        shops.add(row("park", "g1", "GYM", "서울", "헬스", "37.5", "126.9"));
        shops.add(row("park", "g2", "GYM", "경기", "헬스", "37.4", "127.1"));
        assertSucceeds(load(shops));

        var result = load(valid(1, 30));

        assertThat(result.getExitCode()).isNotZero();
        assertThat(result.getStderr()).contains("park GYM 2건 중 2건");
    }

    @Test
    void refusesToRunWhileAnotherLoaderHoldsTheTable() throws Exception {
        assertSucceeds(load(valid(1, 10)));
        try (var other = jdbc.getDataSource().getConnection(); var statement = other.createStatement()) {
            other.setAutoCommit(false);
            statement.execute("lock table facility in share row exclusive mode");

            var blocked = load(valid(1, 11), "-v", "lock_timeout=200ms");

            assertThat(blocked.getExitCode()).isNotZero();
            assertThat(blocked.getStderr()).contains("lock timeout");
            // 적재 중에도 서비스의 시설 조회는 막히지 않습니다.
            assertThat(count("park")).isEqualTo(10);
            other.rollback();
        }
        assertSucceeds(load(valid(1, 11)));
        assertThat(count("park")).isEqualTo(11);
    }

    private static List<String> valid(int first, int last) {
        var rows = new ArrayList<String>();
        for (int key = first; key <= last; key++) {
            rows.add(key % 2 == 0 ? park("" + key, "서울", "공원", "37.5", "126.9")
                    : park("" + key, "경기", "공원", "37.4", "127.1"));
        }
        return rows(rows.toArray(String[]::new));
    }

    private static List<String> rows(String... rows) {
        var lines = new ArrayList<>(List.of(HEADER));
        lines.addAll(List.of(rows));
        return lines;
    }

    private static String park(String key, String region, String name, String latitude, String longitude) {
        return row("park", key, "PARK", region, name, latitude, longitude);
    }

    private static String row(String source, String key, String category, String region, String name,
                              String latitude, String longitude) {
        return String.join(",", source, key, category, region, name, latitude, longitude,
                "2026-12-29T00:00:00+00:00");
    }

    private static long complex(String noticeNo) {
        long announcement = jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, notice_date,
                    source_status, revision, notice_fingerprint, updated_at, last_seen_at)
                values ('MYHOME', ?, ?, '공고', 'SEOUL', date '2026-12-10', 'ACTIVE', 1, 'f', now(), now())
                returning id""", Long.class, noticeNo, noticeNo);
        return jdbc.queryForObject("""
                insert into notice_complex (announcement_id, complex_key, association_status, name)
                values (?, 'f', 'VERIFIED', '단지') returning id""", Long.class, announcement);
    }

    private static long id(String key) {
        return jdbc.queryForObject("select id from facility where source = 'park' and source_key = ?", Long.class, key);
    }

    private static int count(String source) {
        return jdbc.queryForObject("select count(*) from facility where source = ?", Integer.class, source);
    }

    private static ExecResult load(List<String> lines, String... options) throws Exception {
        String content = lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
        POSTGRES.copyFileToContainer(Transferable.of(content), "/facilities.csv");
        return POSTGRES.execInContainer("sh", "-c", "psql -X -A -t -v ON_ERROR_STOP=1 " + String.join(" ", options)
                + " -U " + POSTGRES.getUsername() + " -d " + POSTGRES.getDatabaseName()
                + " -f /load.sql < /facilities.csv");
    }

    private static void assertSucceeds(ExecResult result) {
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
    }
}
