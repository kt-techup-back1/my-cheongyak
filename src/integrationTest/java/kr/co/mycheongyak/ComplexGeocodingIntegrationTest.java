package kr.co.mycheongyak;

import kr.co.mycheongyak.common.integration.AddressGeocoder;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Located;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unavailable;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unresolved;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Change;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ComplexInput;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedNotice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.VerifiedCoordinates;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.ComplexGeocodingService;
import kr.co.mycheongyak.housing.application.HousingMvpContract.MapPin;
import kr.co.mycheongyak.housing.application.HousingMvpContract.Point;
import kr.co.mycheongyak.housing.application.HousingMvpService;
import kr.co.mycheongyak.housing.application.HousingMvpService.MapQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 이슈 #256: 수집된 공고의 주소를 좌표로 채우는 후속 단계의 저장·재시도·공개 조회를 확인합니다. */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ComplexGeocodingIntegrationTest {
    private static final String ADDRESS = "서울특별시 구로구 오리로 1165";
    private static final Located POINT =
            new Located(new BigDecimal("37.487535"), new BigDecimal("126.837555"), "KAKAO_LOCAL");
    private static final Unresolved UNRESOLVED = new Unresolved("KAKAO_LOCAL");
    private static final String GAP = "complexes[%s].coordinates";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
    }

    @MockitoBean AddressGeocoder geocoder;
    @Autowired ComplexGeocodingService geocoding;
    @Autowired AnnouncementImportService importer;
    @Autowired AnnouncementQueryService queries;
    @Autowired HousingMvpService housing;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clear() {
        jdbc.update("delete from housing_model_supply");
        jdbc.update("delete from housing_model");
        jdbc.update("delete from announcement_supply");
        jdbc.update("delete from notice_complex");
        jdbc.update("delete from announcement");
        when(geocoder.configured()).thenReturn(true);
        answer(POINT);
    }

    @Test
    void collectedAddressBecomesVerifiedCoordinatesInEveryPublicRead() {
        long id = collect("A", ADDRESS).announcementId();
        String fingerprint = fingerprint(id);
        var mapQuery = new MapQuery(null, "SEOUL", null, null, null, null, null, null, null,
                new BigDecimal("126.8"), new BigDecimal("37.4"), new BigDecimal("126.9"), new BigDecimal("37.5"));
        assertThat(housing.listMapPins(mapQuery).items()).isEmpty();

        geocoding.fillMissing();

        var row = complex(id);
        assertThat(row).containsEntry("association_status", "NOTICE_GROUP").containsEntry("coordinate_source", "KAKAO_LOCAL")
                .containsEntry("latitude", POINT.latitude()).containsEntry("longitude", POINT.longitude());
        assertThat(row.get("coordinate_verified_at")).isNotNull();
        long complexId = (Long) row.get("id");
        assertThat(housing.listMapPins(mapQuery).items()).containsExactly(
                new MapPin(Long.toString(id), Long.toString(complexId), new Point(POINT.longitude(), POINT.latitude())));
        assertThat(queries.requireComplexLocation(id, complexId).latitude()).isEqualByComparingTo(POINT.latitude());
        assertThat(queries.findActiveCandidatesByIds(List.of(id)).getFirst().complexes().getFirst().latitude())
                .isEqualByComparingTo(POINT.latitude());
        assertThat(revision(id)).isEqualTo(2);
        assertThat(fingerprint(id)).isEqualTo(fingerprint);
        assertThat(missingFields(id)).isEmpty();
    }

    @Test
    void automaticallyGroupedComplexWithUnrelatedCoordinatesIsNotExposed() {
        long id = collect("A", ADDRESS).announcementId();
        long complexId = (Long) complex(id).get("id");
        jdbc.update("""
                update notice_complex
                set latitude = ?, longitude = ?, coordinate_source = 'FIXTURE', coordinate_verified_at = now()
                where id = ?
                """, POINT.latitude(), POINT.longitude(), complexId);

        assertThat(queries.requireComplexLocation(id, complexId).latitude()).isNull();
        assertThat(queries.findActiveCandidatesByIds(List.of(id)).getFirst().complexes().getFirst().latitude()).isNull();
    }

    @Test
    void externalLookupRunsOutsideATransaction() {
        collect("A", ADDRESS);
        when(geocoder.locate(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return POINT;
        });

        geocoding.fillMissing();

        verify(geocoder).locate(any());
        assertThat(jdbc.queryForObject("select count(*) from notice_complex where latitude is not null", Long.class)).isOne();
    }

    @Test
    void unresolvedAddressStaysNullWhileOtherNoticesContinue() {
        long failed = collect("A", "서울특별시 구로구 오류동").announcementId();
        long filled = collect("B", ADDRESS).announcementId();
        when(geocoder.locate(argThat(query -> query != null && query.address().endsWith("오류동")))).thenReturn(UNRESOLVED);

        geocoding.fillMissing();

        var row = complex(failed);
        assertThat(row).containsEntry("latitude", null).containsEntry("longitude", null)
                .containsEntry("coordinate_source", "KAKAO_LOCAL");
        assertThat(row.get("coordinate_verified_at")).isNotNull();
        assertThat(missingFields(failed)).containsExactly(GAP.formatted("A"));
        assertThat(revision(failed)).isEqualTo(1);
        // 확인 기록만 있고 좌표가 없는 단지는 위치가 확인된 단지로 보이지 않습니다.
        assertThat(queries.requireComplexLocation(failed, (Long) row.get("id")).latitude()).isNull();
        assertThat(queries.findActiveCandidatesByIds(List.of(failed)).getFirst().complexes().getFirst().latitude()).isNull();
        assertThat(complex(filled)).containsEntry("latitude", POINT.latitude());
    }

    @ParameterizedTest
    @EnumSource(Unavailable.class)
    void unavailableLookupIsNotRememberedAndIsRetriedAtTheNextCollection(Unavailable failure) {
        long id = collect("A", ADDRESS).announcementId();
        answer(failure);
        geocoding.fillMissing();

        assertThat(complex(id)).containsEntry("latitude", null).containsEntry("coordinate_verified_at", null);
        assertThat(missingFields(id)).containsExactly(GAP.formatted("A"));

        answer(POINT);
        geocoding.fillMissing();

        assertThat(complex(id)).containsEntry("latitude", POINT.latitude());
        assertThat(missingFields(id)).isEmpty();
        assertThat(revision(id)).isEqualTo(2);
    }

    @Test
    void sameAddressIsNotLookedUpAgainUntilTheRetryPeriodPasses() {
        long filled = collect("A", ADDRESS).announcementId();
        geocoding.fillMissing();
        answer(UNRESOLVED);
        long failed = collect("B", "서울특별시 구로구 오류동").announcementId();
        geocoding.fillMissing();
        clearInvocations(geocoder);

        assertThat(collect("A", ADDRESS).change()).isEqualTo(Change.UNCHANGED);
        collect("B", "서울특별시 구로구 오류동");
        geocoding.fillMissing();

        verify(geocoder, never()).locate(any());
        assertThat(complex(filled)).containsEntry("latitude", POINT.latitude());

        jdbc.update("update notice_complex set coordinate_verified_at = now() - interval '31 days'");
        answer(POINT);
        geocoding.fillMissing();

        verify(geocoder).locate(any());
        assertThat(complex(failed)).containsEntry("latitude", POINT.latitude());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changedAddressIsLookedUpAgainImmediately(boolean resolvedBefore) {
        long id = collect("A", ADDRESS).announcementId();
        answer(resolvedBefore ? POINT : UNRESOLVED);
        geocoding.fillMissing();
        clearInvocations(geocoder);

        collect("A", "서울특별시 구로구 오리로 1200");
        assertThat(complex(id)).containsEntry("latitude", null).containsEntry("coordinate_verified_at", null);
        answer(new Located(new BigDecimal("37.480000"), new BigDecimal("126.830000"), "KAKAO_LOCAL"));
        geocoding.fillMissing();

        verify(geocoder).locate(argThat(query -> query.address().endsWith("1200")));
        assertThat(complex(id)).containsEntry("latitude", new BigDecimal("37.480000"));
        assertThat(missingFields(id)).isEmpty();
    }

    @Test
    void contentChangeKeepsTheCoordinateGapNextToSourceGaps() {
        answer(UNRESOLVED);
        long id = collect("A", ADDRESS).announcementId();
        geocoding.fillMissing();

        importer.applyWithEvidence(batch(Outcome.COMPLETE, new Notice(new SourceKey("A", "A"), "바뀐 제목", "SEOUL",
                LocalDate.of(2026, 12, 10), "https://example.test/notice", ADDRESS, "PRIVATE", List.of(), List.of(model()),
                List.of(), List.of(new MissingField("HSSPLY_ZIP", "SOURCE_EMPTY")))));

        assertThat(missingFields(id)).containsExactly("HSSPLY_ZIP", GAP.formatted("A"));
        // 상세 응답에는 좌표가 없으므로 내부 좌표 기록은 "원천 데이터 누락"으로 보이지 않습니다.
        assertThat(queries.getAnnouncement(id).missingFields()).extracting(field -> field.field())
                .containsExactly("HSSPLY_ZIP");
    }

    @Test
    void severalComplexesOfOneNoticeRaiseTheRevisionOnce() {
        long id = importer.applyWithEvidence(batch(Outcome.COMPLETE, explicit("A",
                new ComplexInput("one", "1단지", ADDRESS, false, null),
                new ComplexInput("two", "2단지", "서울특별시 구로구 오리로 1200", false, null)))).notices().getFirst().announcementId();

        geocoding.fillMissing();

        verify(geocoder, times(2)).locate(any());
        assertThat(jdbc.queryForObject("select count(*) from notice_complex where announcement_id = ? and latitude is not null",
                Long.class, id)).isEqualTo(2);
        assertThat(revision(id)).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(value = Outcome.class, names = {"PARTIAL", "FAILED"})
    void alreadyStoredNoticeIsFilledEvenWhenTheNextCollectionIsIncomplete(Outcome outcome) {
        long id = collect("A", ADDRESS).announcementId();
        importer.applyWithEvidence(batch(outcome));

        geocoding.fillMissing();

        assertThat(complex(id)).containsEntry("latitude", POINT.latitude());
    }

    @Test
    void addressChangedDuringTheLookupIsNotOverwritten() {
        long id = collect("A", ADDRESS).announcementId();
        when(geocoder.locate(any())).thenAnswer(call -> {
            collect("A", "서울특별시 구로구 오리로 1200");
            return POINT;
        });

        geocoding.fillMissing();

        assertThat(complex(id)).containsEntry("latitude", null).containsEntry("coordinate_verified_at", null);
        assertThat(revision(id)).isEqualTo(2);
    }

    @Test
    void coordinatesVerifiedDuringTheLookupAreKept() {
        long id = collect("A", ADDRESS).announcementId();
        when(geocoder.locate(any())).thenAnswer(call -> {
            jdbc.update("""
                    update notice_complex set latitude = 37.1, longitude = 127.1, coordinate_source = 'REVIEWED',
                        coordinate_verified_at = now()""");
            return POINT;
        });

        geocoding.fillMissing();

        assertThat(complex(id)).containsEntry("latitude", new BigDecimal("37.100000"))
                .containsEntry("coordinate_source", "REVIEWED");
        assertThat(revision(id)).isEqualTo(1);
    }

    @Test
    void failureRecordDoesNotBlockReviewedCoordinatesWithAnEarlierCheckTime() {
        answer(UNRESOLVED);
        long id = importer.applyWithEvidence(batch(Outcome.COMPLETE,
                explicit("A", new ComplexInput("one", "1단지", ADDRESS, true, null)))).notices().getFirst().announcementId();
        geocoding.fillMissing();
        assertThat(missingFields(id)).containsExactly(GAP.formatted("one"));

        importer.applyWithEvidence(batch(Outcome.COMPLETE, explicit("A", new ComplexInput("one", "1단지", ADDRESS, true,
                new VerifiedCoordinates(new BigDecimal("37.1"), new BigDecimal("127.1"), "REVIEWED",
                        OffsetDateTime.now().minusDays(1))))));

        assertThat(complex(id)).containsEntry("coordinate_source", "REVIEWED");
        assertThat(missingFields(id)).isEmpty();
    }

    @Test
    void hiddenAndOtherSourceNoticesAreNotLookedUp() {
        long canceled = collect("A", ADDRESS).announcementId();
        long missing = collect("B", ADDRESS).announcementId();
        long lh = collect("C", ADDRESS).announcementId();
        jdbc.update("update announcement set source_status = 'MISSING_UNCONFIRMED' where id in (?, ?)", canceled, missing);
        jdbc.update("update announcement set source = 'LH' where id = ?", lh);

        geocoding.fillMissing();

        verify(geocoder, never()).locate(any());
    }

    private void answer(Result result) {
        when(geocoder.locate(any())).thenReturn(result);
    }

    private RecordedNotice collect(String key, String address) {
        return importer.applyWithEvidence(batch(Outcome.COMPLETE, new Notice(new SourceKey(key, key), "테스트 단지", "SEOUL",
                LocalDate.of(2026, 12, 10), "https://example.test/notice", address, "PRIVATE", List.of(),
                List.of(model()), List.of(), List.of()))).notices().getFirst();
    }

    private static Notice explicit(String key, ComplexInput... complexes) {
        return new Notice(new SourceKey(key, key), "테스트 단지", "SEOUL", LocalDate.of(2026, 12, 10),
                "https://example.test/notice", null, "PRIVATE", List.of(), List.of(), List.of(), List.of(), null,
                List.of(complexes));
    }

    private static Model model() {
        return new Model("01", "84A", new BigDecimal("84.50"), 50_000L, null, Map.of("SUPLY_HSHLDCO", 10));
    }

    /** 날짜 범위를 하루로 좁혀 다른 공고의 누락 판정에 영향을 주지 않습니다. */
    private static AnnouncementBatch batch(Outcome outcome, Notice... notices) {
        var day = LocalDate.of(2026, 1, 1);
        return new AnnouncementBatch("CHEONGYAKHOME", new Scope("좌표", day, day, Set.of("SEOUL")), Instant.now(),
                new Evidence(outcome, notices.length, notices.length, null, null, List.of()), List.of(notices), List.of());
    }

    private Map<String, Object> complex(long announcementId) {
        return jdbc.queryForMap("select * from notice_complex where announcement_id = ?", announcementId);
    }

    private long revision(long id) {
        return jdbc.queryForObject("select revision from announcement where id = ?", Long.class, id);
    }

    private String fingerprint(long id) {
        return jdbc.queryForObject("select notice_fingerprint from announcement where id = ?", String.class, id);
    }

    private List<String> missingFields(long id) {
        return jdbc.queryForList("""
                select missing ->> 'field' from announcement, jsonb_array_elements(missing_fields) missing
                where id = ? and (missing ->> 'cause') in ('UNVERIFIED_MAPPING', 'SOURCE_EMPTY')""", String.class, id);
    }
}
