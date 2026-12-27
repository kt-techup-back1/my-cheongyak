package kr.co.mycheongyak;

import jakarta.persistence.EntityManagerFactory;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository.LineageConflictException;
import kr.co.mycheongyak.housing.persistence.HousingModelPaymentSchedule;
import kr.co.mycheongyak.housing.persistence.HousingModelPaymentScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantity;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSchedule;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupply;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import kr.co.mycheongyak.location.persistence.Facility;
import kr.co.mycheongyak.location.persistence.FacilityRepository;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransaction;
import kr.co.mycheongyak.member.account.persistence.KakaoLoginTransactionRepository;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccount;
import kr.co.mycheongyak.member.account.persistence.MemberExternalAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeToken;
import kr.co.mycheongyak.member.account.persistence.MemberOneTimeTokenRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSession;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import kr.co.mycheongyak.member.guest.persistence.GuestDraft;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import kr.co.mycheongyak.member.profile.application.OwnedHomeReconfirmationStore;
import kr.co.mycheongyak.member.profile.application.ProfileAnswerReader;
import kr.co.mycheongyak.member.profile.application.ProfileDraftStorage;
import kr.co.mycheongyak.member.profile.application.MemberProfileService;
import kr.co.mycheongyak.member.interest.persistence.MemberInterest;
import kr.co.mycheongyak.member.interest.persistence.MemberInterestRepository;
import kr.co.mycheongyak.member.notification.application.ConfirmedCorrectionIncident;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Notice;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Result.Created;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Result.NotCreated;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.ChangeCategory;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationEmailDeliveryRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSetting;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecord;
import kr.co.mycheongyak.member.profile.persistence.MemberWinningRecordRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfile;
import kr.co.mycheongyak.member.profile.persistence.MemberPreference;
import kr.co.mycheongyak.member.profile.persistence.MemberPreferenceRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouse;
import kr.co.mycheongyak.member.profile.persistence.MemberProfileSpouseRepository;
import kr.co.mycheongyak.member.profile.persistence.ProfileResidence;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import kr.co.mycheongyak.member.account.application.MemberAuthService;
import kr.co.mycheongyak.personalization.application.CorrectionNotificationConsumer;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ConfirmedCorrection;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 수집·임시 입력 담당자가 사용할 저장·조회 코드가 실제 PostgreSQL의 제약(CHECK·FK·jsonb·배열)을 통과하는지 확인합니다.
 * 언제 저장하고 상태를 바꿀지 같은 업무 규칙은 여기서 검사하지 않습니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@ExtendWith(AwaitStartupRecovery.class)
class SkeletonPersistenceMappingTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
    }

    @Autowired AnnouncementRepository announcements;
    @Autowired kr.co.mycheongyak.housing.application.AnnouncementImportService importer;
    @Autowired kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue syncQueue;
    @Autowired kr.co.mycheongyak.integration.sync.persistence.AnnouncementSyncRequestRepository syncRequests;
    @Autowired AnnouncementImportBatchRepository batches;
    @Autowired NoticeComplexRepository complexes;
    @Autowired NoticeHousingModelRepository models;
    @Autowired NoticeSupplyRepository supplies;
    @Autowired NoticeQuantityRepository quantities;
    @Autowired NoticeScheduleRepository schedules;
    @Autowired GuestDraftRepository drafts;
    @Autowired AnnouncementQueryService queries;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory entities;
    @Autowired AnnouncementLineageRepository lineage;
    @Autowired kr.co.mycheongyak.housing.application.AnnouncementLineageService lineageApi;
    @Autowired kr.co.mycheongyak.member.account.application.InitialNotificationSettings initialSettings;
    @Autowired MemberAccountRepository members;
    @Autowired kr.co.mycheongyak.member.account.application.MemberAccountAccess accountAccess;
    @Autowired MemberSessionRepository sessions;
    @Autowired MemberAuthService auth;
    @Autowired kr.co.mycheongyak.member.account.application.KakaoLinkStore kakaoLinks;
    @Autowired CorrectionNotificationConsumer correctionConsumer;
    @Autowired kr.co.mycheongyak.housing.application.CorrectionOutbox correctionOutbox;
    @Autowired HousingModelPaymentScheduleRepository paymentSchedules;
    @Autowired MemberExternalAccountRepository externalAccounts;
    @Autowired MemberOneTimeTokenRepository oneTimeTokens;
    @Autowired MemberOwnedHomeRepository ownedHomes;
    @Autowired MemberProfileRepository profiles;
    @Autowired MemberProfileSpouseRepository spouses;
    @Autowired OwnedHomeReconfirmationStore reconfirmation;
    @Autowired ProfileDraftStorage draftStorage;
    @Autowired ProfileAnswerReader answerReader;
    @Autowired MemberProfileService profileApi;
    @Autowired JsonMapper json;
    @Autowired MemberPreferenceRepository preferences;
    @Autowired FacilityRepository facilities;
    @Autowired kr.co.mycheongyak.location.application.LocationMvpService location;
    @Autowired MemberInterestRepository interests;
    @Autowired MemberNotificationRepository notifications;
    @Autowired CorrectionNotificationStore corrections;
    @Autowired NotificationEmailDeliveryRepository deliveries;
    @Autowired kr.co.mycheongyak.member.notification.application.NotificationEmailQueue emailQueue;
    @Autowired NotificationSettingRepository settings;
    @Autowired KakaoLoginTransactionRepository kakao;
    @Autowired MemberHouseholdMemberRepository householdMembers;
    @Autowired MemberWinningRecordRepository winningRecords;

    /** 공고·단지·주택형·공급·일정이 저장되고 그대로 다시 읽히는지 확인합니다. */
    @Test
    void announcementGraphCanBeWrittenAndReadBack() {
        var now = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        var notice = new Announcement("MAPPING", "house", "notice");
        notice.applyContent(new Announcement.Content("매핑 확인", "SEOUL", LocalDate.of(2026, 11, 13), null, "주소",
                "PRIVATE", List.of("11"), "fingerprint", List.of()));
        notice.applyState("ACTIVE", null, 1, now);
        notice.markSeen(now);
        Long id = announcements.save(notice).id();

        var complex = new NoticeComplex(id, "house");
        complex.apply("단지", "주소", "NOTICE_GROUP");
        Long complexId = complexes.save(complex).id();
        var model = new NoticeHousingModel(id, "01", "01");
        var counts = new HashMap<String, Object>();
        counts.put("SUPLY_HSHLDCO", 51);
        counts.put("YGMN_HSHLDCO", null);
        model.apply(new NoticeHousingModel.Content(complexId, "84A", new BigDecimal("84.9409"), 1_827_000_000L, 59,
                counts));
        Long modelId = models.save(model).id();
        Long supplyId = supplies.save(new NoticeSupply(id, "GENERAL")).id();
        var quantity = new NoticeQuantity(id, modelId, supplyId);
        quantity.apply(51, "CONFIRMED");
        quantities.save(quantity);
        var schedule = new NoticeSchedule(id, "GENERAL:LOCAL:1");
        schedule.apply(new NoticeSchedule.Content(supplyId, "PRIORITY_1_RECEIPT", LocalDate.of(2026, 11, 24), null,
                "LOCAL"));
        schedules.save(schedule);

        var detail = queries.getAnnouncement(id);
        assertThat(detail.complexes()).singleElement()
                .satisfies(it -> assertThat(it.housingModels()).singleElement()
                        .satisfies(saved -> assertThat(saved.supplyQuantities()).hasSize(1)));
        assertThat(detail.schedules()).hasSize(1);
        LocalDate start = LocalDate.of(2026, 11, 24);
        assertThat(queries.findOfficialSchedules(start, start)).filteredOn(row -> row.announcementId() == id)
                .singleElement().satisfies(row -> {
                    assertThat(row.endsOn()).isNull();
                    assertThat(row.area()).isEqualTo("LOCAL");
                });
        assertThat(queries.findOfficialSchedules(start.plusDays(1), start.plusDays(1)))
                .noneMatch(row -> row.announcementId() == id);
        assertThat(queries.findActiveCandidates(id - 1, 1)).singleElement().satisfies(candidate ->
                assertThat(candidate.models()).singleElement().satisfies(saved ->
                        assertThat(saved.quantities()).singleElement().satisfies(amount -> {
                            assertThat(amount.supplyId()).isEqualTo(supplyId);
                            assertThat(amount.householdCount()).isEqualTo(51);
                        })));
        var found = announcements.findBySourceAndHouseManageNoAndNoticeNo("MAPPING", "house", "notice").orElseThrow();
        assertThat(found.housingAreaCodes()).containsExactly("11");
        assertThat(found.housingClassification()).isEqualTo("PRIVATE");
        assertThat(found.noticeFingerprint()).isEqualTo("fingerprint");
        assertThat(announcements.findBySource("MAPPING")).hasSize(1);
        assertThat(jdbc.queryForObject("select source_supply_counts ?? 'YGMN_HSHLDCO' from housing_model where id = ?",
                Boolean.class, modelId)).isTrue();
        assertThat(complexes.findByAnnouncementId(id)).hasSize(1);
        assertThat(models.findByAnnouncementId(id)).hasSize(1);
        assertThat(supplies.findByAnnouncementId(id)).hasSize(1);
        assertThat(quantities.findByAnnouncementId(id)).hasSize(1);
        assertThat(schedules.findByAnnouncementId(id)).hasSize(1);
    }

    /** 공고 수가 늘어도 후보·달력 조회의 SQL 수가 늘지 않는지 확인합니다. */
    @Test
    void candidateBatchAndCalendarTitlesUseFixedSelectCounts() {
        var date = LocalDate.of(2030, 1, 1);
        long before = jdbc.queryForObject("select coalesce(max(id), 0) from announcement", Long.class);
        for (int i = 0; i < 12; i++) {
            long notice = insertNotice("BATCH_CONSUMER", "fixed-" + i, "SEOUL");
            var schedule = new NoticeSchedule(notice, "winner");
            schedule.apply(new NoticeSchedule.Content(null, "WINNER", date, null, null));
            schedules.save(schedule);
        }
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        boolean prior = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long start = statistics.getPrepareStatementCount();
            assertThat(queries.findOfficialSchedules(date, date)).hasSize(12)
                    .allSatisfy(schedule -> assertThat(schedule.title()).isNotBlank());
            assertThat(statistics.getPrepareStatementCount() - start).isEqualTo(1);
            start = statistics.getPrepareStatementCount();
            assertThat(queries.findActiveCandidates(before, 1)).singleElement()
                    .satisfies(candidate -> assertThat(candidate.schedules()).hasSize(1));
            long one = statistics.getPrepareStatementCount() - start;
            start = statistics.getPrepareStatementCount();
            assertThat(queries.findActiveCandidates(before, 12)).hasSize(12)
                    .allSatisfy(candidate -> assertThat(candidate.schedules()).hasSize(1));
            assertThat(statistics.getPrepareStatementCount() - start).isEqualTo(one);
        } finally {
            statistics.setStatisticsEnabled(prior);
        }
    }

    /** 목록에서 공고마다 공급을 따로 조회(N+1)하지 않는지 확인합니다. */
    @Test
    void announcementPageDoesNotFetchSupplyForEachNotice() {
        // Given: 경기 지역 공고 12건에 공급이 각각 하나씩 있습니다.
        for (int index = 0; index < 12; index++) {
            long notice = insertNotice("PAGE_QUERY_TEST", "query-" + index, "GYEONGGI");
            supplies.save(new NoticeSupply(notice, "GENERAL"));
        }
        var statistics = entities.unwrap(SessionFactory.class).getStatistics();
        boolean prior = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            long start = statistics.getPrepareStatementCount();
            // When: 같은 지역에서 한 건과 열두 건을 각각 조회합니다.
            assertThat(queries.listAnnouncements("GYEONGGI", 0, 1).items()).hasSize(1);
            long one = statistics.getPrepareStatementCount() - start;
            start = statistics.getPrepareStatementCount();
            assertThat(queries.listAnnouncements("GYEONGGI", 0, 12).items()).hasSize(12);

            // Then: 건수·목록·공급 조회의 개수가 페이지 항목 수와 함께 증가하지 않습니다.
            assertThat(statistics.getPrepareStatementCount() - start).isEqualTo(one);
            assertThat(one).isEqualTo(3);
        } finally {
            statistics.setStatisticsEnabled(prior);
        }
    }

    /** 두 작업이 동시에 "A의 정정이 B", "B의 정정이 A"를 저장해 순환이 생기지 않는지 확인합니다. */
    @Test
    void concurrentLineageWritesCannotCreateCycle() throws Exception {
        // Given: 같은 원천·지역의 두 공고가 있고, 공고번호가 같은 경기 공고는 별도 행입니다.
        long first = insertNotice("MYHOME", "fixture-first", "SEOUL");
        long second = insertNotice("MYHOME", "fixture-second", "SEOUL");
        long otherRegion = insertNotice("MYHOME", "fixture-first", "GYEONGGI");
        assertThat(announcements.findBySourceAndHouseManageNoAndNoticeNo(
                "MYHOME", "fixture-first", "GYEONGGI")).get()
                .extracting(Announcement::id).isEqualTo(otherRegion);
        assertThatThrownBy(() -> lineage.link("MYHOME", "SEOUL", first, otherRegion))
                .isInstanceOf(LineageConflictException.class);

        // When: 각 트랜잭션이 반대 방향의 정정 계보를 기록합니다.
        var start = new CyclicBarrier(2);
        try (var writers = Executors.newFixedThreadPool(2)) {
            var forward = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return tryLink(first, second);
            });
            var backward = writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return tryLink(second, first);
            });

            // Then: 정확히 한 트랜잭션만 연결하고, 같은 연결의 재시도는 변경이 없습니다.
            boolean firstSuperseded = forward.get(10, TimeUnit.SECONDS);
            assertThat(backward.get(10, TimeUnit.SECONDS)).isNotEqualTo(firstSuperseded);
            long previousId = firstSuperseded ? first : second;
            long latestId = firstSuperseded ? second : first;
            assertThat(lineage.link("MYHOME", "SEOUL", previousId, latestId)).isFalse();
            assertThat(announcements.findVisiblePage("SEOUL", 100, 0))
                    .extracting(Announcement::id).contains(latestId).doesNotContain(previousId);
        }
    }

    /** 공고가 정정되면 옛 개정의 납부 일정이 조회되지 않는지 확인합니다. */
    @Test
    void currentPaymentScheduleDoesNotReturnPreviousRevision() {
        // Given: 현재 공고와 그 주택형에 납부 일정 한 건을 저장합니다.
        long notice = insertNotice("PAYMENT_TEST", "payment", "SEOUL");
        var model = new NoticeHousingModel(notice, "01", "01");
        model.apply(new NoticeHousingModel.Content(null, null, null, null, null, Map.of()));
        long modelId = models.save(model).id();
        var due = LocalDate.of(2026, 12, 26);
        var terms = new HousingModelPaymentSchedule.Terms(HousingModelPaymentSchedule.Stage.CONTRACT, null,
                null, 3_000_000L, HousingModelPaymentSchedule.Confirmation.CONFIRMED, due, null,
                HousingModelPaymentSchedule.Confirmation.CONFIRMED, HousingModelPaymentSchedule.DataOrigin.API_CONFIRMED,
                null);
        paymentSchedules.save(new HousingModelPaymentSchedule(notice, modelId, 1, (short) 1, terms));

        // When/Then: 현재 리비전에서만 금액·납부일이 복원되고 정정 이후에는 구 회차가 조회되지 않습니다.
        assertThat(paymentSchedules.findForCurrentRevision(notice, modelId)).singleElement()
                .extracting(HousingModelPaymentSchedule::terms).isEqualTo(terms);
        jdbc.update("update announcement set revision = 2 where id = ?", notice);
        assertThat(paymentSchedules.findForCurrentRevision(notice, modelId)).isEmpty();
    }

    /** 남의 세션·만료 세션은 거부하고, 교체 직전 쿠키로 로그아웃해도 세션이 끊기는지 확인합니다. */
    @Test
    void memberSessionLookupRejectsWrongOwnerAndLogoutRevokesRotatedSession() {
        // Given: 유효한 회원 세션과 현재·교체할 해시를 준비합니다.
        var now = sessions.databaseTime();
        var account = members.save(new MemberAccount("session-fixture@example.test", null, now));
        byte[] current = new byte[32];
        byte[] next = new byte[32];
        next[0] = 1;
        var session = sessions.save(new MemberSession(account.id(), MemberSession.AuthMethod.PASSWORD,
                current, now, now.plusDays(14)));

        // When/Then: 회원 소속이 다른 세션은 거부하고, 기존 해시로는 교체를 한 번만 수행합니다.
        assertThat(sessions.findActiveMemberRole(session.id(), account.id())).contains("USER");
        assertThat(sessions.findActiveMemberRole(session.id(), account.id() + 1)).isEmpty();
        var expired = sessions.save(new MemberSession(account.id(), MemberSession.AuthMethod.PASSWORD,
                new java.security.SecureRandom().generateSeed(32), now.minusDays(15), now.minusDays(1)));
        assertThat(sessions.findActiveMemberRole(expired.id(), account.id())).isEmpty();
        transaction.executeWithoutResult(status -> {
            var locked = sessions.findByRefreshHashForUpdate(current);
            assertThat(locked).singleElement().satisfies(row -> assertThat(row.matchesCurrentRefreshHash(current)).isTrue());
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isEqualTo(1);
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isZero();
        });

        // When/Then: 브라우저가 교체 직전 해시로 로그아웃해도 해당 세션의 Access 확인은 실패합니다.
        transaction.executeWithoutResult(status -> assertThat(sessions.logout(current, sessions.databaseTime())).isEqualTo(1));
        assertThat(sessions.findActiveMemberRole(session.id(), account.id())).isEmpty();
    }

    /** 재발급 20개가 동시에 와도 하나만 성공하고 세션 만료 시각은 늘지 않는지 확인합니다. */
    @Test
    void exactlyOneOfTwentyRefreshRequestsRotatesWithoutExtendingExpiry() throws Exception {
        var secret = refreshSecret();
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        UUID id = sessions.save(new MemberSession(member, MemberSession.AuthMethod.PASSWORD, hashRefresh(secret),
                now.minusDays(1), now.plusDays(1))).id();
        assertThatThrownBy(() -> auth.reissue(secret, rotation -> {
            throw new IllegalStateException("fixture issuer failure");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select refresh_hash from member_session where id = ?", byte[].class, id))
                .isEqualTo(hashRefresh(secret));
        var barrier = new CyclicBarrier(20);
        var rotation = new java.util.concurrent.atomic.AtomicReference<MemberAuthService.Rotation>();
        try (var pool = Executors.newFixedThreadPool(20)) {
            var calls = java.util.stream.IntStream.range(0, 20).mapToObj(index -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return auth.reissue(secret, result -> {
                    assertThat(rotation.compareAndSet(null, result)).isTrue();
                    return new MemberAuthService.AccessSession(null, "fixture-refresh", java.time.Duration.ofDays(1));
                });
            })).toList();
            int successes = 0;
            for (var call : calls) {
                var response = call.get(20, TimeUnit.SECONDS);
                if (response instanceof MemberAuthService.AccessSession) {
                    successes++;
                } else {
                    assertThat(response).isEqualTo(MemberAuthService.ReissueResult.Rejected.KEEP_COOKIE);
                }
            }
            assertThat(successes).isEqualTo(1);
        }
        assertThat(rotation.get().sessionId()).isEqualTo(id);
        assertThat(rotation.get().expiresAt().toInstant()).isEqualTo(now.plusDays(1).toInstant());
        assertThat(jdbc.queryForObject("select refresh_hash from member_session where id = ?", byte[].class, id))
                .isEqualTo(hashRefresh(rotation.get().refresh()));
    }

    /** 잠금을 기다리는 동안 만료된 세션은 재발급되지 않는지 확인합니다. */
    @Test
    void refreshBecomesInvalidWhileWaitingForSessionLock() throws Exception {
        var secret = refreshSecret();
        var hash = hashRefresh(secret);
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        UUID id = sessions.save(new MemberSession(member, MemberSession.AuthMethod.PASSWORD, hash,
                now.minusDays(1), now.plusSeconds(4))).id();

        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = transaction.execute(status -> {
                sessions.findByRefreshHashForUpdate(hash);
                var attempt = pool.submit(() -> auth.reissue(secret, rotation -> {
                    throw new AssertionError("만료 세션의 토큰 발급");
                }));
                boolean observed = false;
                for (int i = 0; i < 100 && !observed; i++) {
                    jdbc.execute("select pg_stat_clear_snapshot()");
                    observed = Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists (select 1 from pg_stat_activity
                                where pg_backend_pid() = any(pg_blocking_pids(pid)))
                            """, Boolean.class));
                    if (!observed) {
                        jdbc.execute("select pg_sleep(0.02)");
                    }
                }
                assertThat(observed).isTrue();
                assertThat(sessions.databaseTime()).isBefore(now.plusSeconds(4));
                jdbc.execute("select pg_sleep(4)");
                return attempt;
            });
            assertThat(waiting.get(10, TimeUnit.SECONDS)).isEqualTo(MemberAuthService.ReissueResult.Rejected.EXPIRE_COOKIE);
        }
        assertThat(jdbc.queryForObject("select rotated_at is null from member_session where id = ?", Boolean.class, id)).isTrue();
    }

    private static String refreshSecret() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(new SecureRandom().generateSeed(32));
    }

    private static byte[] hashRefresh(String value) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
    }

    /** 일회용 토큰은 재발급하면 옛 것이 무효가 되고 한 번만 쓸 수 있는지, 카카오 계정은 한 회원에게만 연결되는지 확인합니다. */
    @Test
    void oneTimeTokenReplacementAndKakaoUniquenessUseAtomicQueries() {
        // Given: 로그인 계정 두 개와 서로 다른 일회성 토큰 해시를 준비합니다.
        var now = sessions.databaseTime();
        var first = members.save(new MemberAccount(null, null, now));
        var second = members.save(new MemberAccount(null, null, now));
        byte[] oldHash = new byte[32];
        byte[] newHash = new byte[32];
        newHash[0] = 7;
        var purpose = MemberOneTimeToken.Purpose.EMAIL_VERIFICATION;

        // When/Then: 재발급은 기존 행을 교체하며 새 해시만 한 번 소비할 수 있습니다.
        transaction.executeWithoutResult(status -> {
            long original = oneTimeTokens.replace(first.id(), purpose, oldHash, now, now.plusHours(1));
            assertThat(oneTimeTokens.replace(first.id(), purpose, newHash, now, now.plusHours(1))).isEqualTo(original);
            assertThat(oneTimeTokens.consume(purpose, oldHash)).isEmpty();
            assertThat(oneTimeTokens.consume(purpose, newHash)).contains(first.id());
            assertThat(oneTimeTokens.consume(purpose, newHash)).isEmpty();
        });

        // When/Then: 이미 연결된 외부 번호 충돌은 0행으로 반환되고 최초 소유권은 유지됩니다.
        transaction.executeWithoutResult(status -> {
            assertThat(externalAccounts.linkKakao(first.id(), "fixture-subject", now)).isEqualTo(1);
            assertThat(externalAccounts.linkKakao(second.id(), "fixture-subject", now)).isZero();
        });
        assertThat(externalAccounts.findByProviderAndSubject(MemberExternalAccount.Provider.KAKAO, "fixture-subject"))
                .get().extracting(MemberExternalAccount::memberId).isEqualTo(first.id());
    }

    /** "재확인 필요"로 표시한 배우자 공동 주택이 일반 수정·삭제로 사라지지 않는지 확인합니다. */
    @Test
    void markedJointHomeKeepsStableKeyAndSurvivesOrdinaryUpdateAndDelete() {
        // Given: 회원의 본인·배우자 공동 소유 주택을 저장합니다.
        var owner = members.save(new MemberAccount(null, null, sessions.databaseTime()));
        var home = new MemberOwnedHome(owner.id(), "joint-home", (short) 0,
                MemberOwnedHome.OwnerRole.JOINT_APPLICANT_SPOUSE, null, null);
        ownedHomes.save(home);

        // When: 배우자 초기화 단계가 공동 소유 주택에 재확인 상태를 남깁니다.
        transaction.executeWithoutResult(status -> assertThat(ownedHomes.preserveJointHomesForReconfirmation(owner.id()))
                .isEqualTo(1));

        // Then: 일반 수정으로 상태가 지워지지 않고 일반 삭제도 거부됩니다.
        home.apply((short) 1, MemberOwnedHome.OwnerRole.JOINT_APPLICANT_SPOUSE, null, null);
        ownedHomes.save(home);
        transaction.executeWithoutResult(status -> assertThat(ownedHomes.deleteOrdinaryHome(owner.id(), home.homeKey()))
                .isZero());
        assertThat(ownedHomes.findByMemberIdAndHomeKey(owner.id(), home.homeKey())).get()
                .extracting(MemberOwnedHome::ownershipNeedsReconfirmation).isEqualTo(true);
    }

    /** 두 화면에서 동시에 프로필을 고치면 늦은 저장은 거부되고 먼저 저장한 내용이 남는지 확인합니다. */
    @Test
    void profileRevisionConflictKeepsSpouseAndWinningWrite() {
        // Given: 기혼 회원의 프로필과 배우자 정보를 저장하고 두 편집자가 같은 revision을 읽습니다.
        var now = sessions.databaseTime();
        var member = members.save(new MemberAccount(null, null, now));
        var profile = profiles.save(new MemberProfile(member.id(), MemberProfile.ApplyingWith.SPOUSE,
                MemberProfile.MaritalStatus.MARRIED, now));
        assertThat(profile.revision()).isZero();
        var residence = new ProfileResidence("41", "41111", null, null, null, null, null, null, null);
        spouses.save(new MemberProfileSpouse(member.id(), null, residence, null));
        var first = profiles.findById(member.id()).orElseThrow();
        var stale = profiles.findById(member.id()).orElseThrow();

        // When: 첫 편집자가 본인 명의로 변경하고, 두 번째 편집자는 예전 revision으로 쓰기를 시도합니다.
        first.recordMaritalStatus(MemberProfile.MaritalStatus.MARRIED, MemberProfile.ApplyingWith.ALONE, now.plusSeconds(1));
        profiles.save(first);
        stale.recordMaritalStatus(MemberProfile.MaritalStatus.MARRIED, MemberProfile.ApplyingWith.SPOUSE, now.plusSeconds(2));

        // Then: 예전 revision은 거부되고 본인 명의와 배우자 사실이 모두 보존됩니다.
        assertThatThrownBy(() -> profiles.save(stale)).isInstanceOf(OptimisticLockingFailureException.class);
        var saved = profiles.findById(member.id()).orElseThrow();
        assertThat(saved.revision()).isEqualTo(1);
        assertThat(saved.applyingWith()).isEqualTo(MemberProfile.ApplyingWith.ALONE);
        assertThat(spouses.findById(member.id())).get()
                .extracting(MemberProfileSpouse::residence).isEqualTo(residence);
    }

    /** 공동 주택 재확인 결과를 적용해도 다른 주택 기록이 사라지지 않는지 확인합니다. */
    @Test
    void resolvesJointHomeOwnershipWithoutDiscardingOtherHomes() {
        // Given: 같은 회원 프로필에 네 건의 재확인 대상과 기존 처분일을 저장합니다.
        long member = members.save(new MemberAccount(null, null, sessions.databaseTime())).id();
        jdbc.update("""
                insert into member_profile (member_id, revision, updated_at,
                    owns_home, owned_homes_complete, household_owned_home_count, disposed_home_on)
                values (?, 0, now(), true, true, 4, '2026-09-15')
                """, member);
        long household = jdbc.queryForObject("""
                insert into member_household_member (member_id, member_key, sort_order)
                values (?, 'fixture-household', 0) returning id
                """, Long.class, member);
        for (int i = 0; i < 4; i++) {
            jdbc.update("""
                    insert into member_owned_home (member_id, home_key, sort_order, owner_role, ownership_needs_reconfirmation)
                    values (?, ?, ?, 'JOINT_APPLICANT_SPOUSE', true)
                    """, member, "reconfirm-" + i, i);
        }

        // When: 보류, 단독 보유, 확인된 공동 보유 및 실제 처분을 각각 적용합니다.
        var disposal = new OwnedHomeReconfirmationStore.Disposed(LocalDate.of(2026, 8, 14));
        assertThatThrownBy(() -> transaction.executeWithoutResult(status ->
                reconfirmation.apply(member, 1, "reconfirm-3", disposal)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(409));
        transaction.executeWithoutResult(status -> {
            reconfirmation.apply(member, 0, "reconfirm-0", new OwnedHomeReconfirmationStore.StillUncertain());
            reconfirmation.apply(member, 0, "reconfirm-1", new OwnedHomeReconfirmationStore.KeepSole());
            reconfirmation.apply(member, 0, "reconfirm-2",
                    new OwnedHomeReconfirmationStore.KeepJoint(household, new BigDecimal("45.50"), true));
            reconfirmation.apply(member, 0, "reconfirm-3", disposal);
        });
        assertThat(profiles.findById(member).orElseThrow().revision()).isZero();

        // Then: 대기 중인 주택 및 정상 보유는 남고 실제 처분만 반영됩니다.
        var kept = ownedHomes.findByMemberIdOrderBySortOrder(member);
        assertThat(kept).extracting(MemberOwnedHome::ownerRole).containsExactly(
                MemberOwnedHome.OwnerRole.JOINT_APPLICANT_SPOUSE, MemberOwnedHome.OwnerRole.APPLICANT,
                MemberOwnedHome.OwnerRole.JOINT_WITH_HOUSEHOLD);
        assertThat(kept).extracting(MemberOwnedHome::ownershipNeedsReconfirmation).containsExactly(true, false, false);
        assertThat(kept.getLast().householdMemberId()).isEqualTo(household);
        assertThat(kept.getLast().facts().ownershipSharePercent()).isEqualByComparingTo("45.50");
        assertThat(kept.getLast().facts().hasDifferingCoOwnerTerms()).isTrue();
        var saved = profiles.findById(member).orElseThrow().facts();
        assertThat(saved.ownsHome()).isTrue();
        assertThat(saved.ownedHomePreviously()).isTrue();
        assertThat(saved.householdOwnedHomeCount()).isEqualTo((short) 3);
        assertThat(saved.disposedHomeOn()).isEqualTo(LocalDate.of(2026, 9, 15));
    }

    /** 비회원 답변을 회원 프로필로 옮길 때 세대원·주택 키와 소유자 연결이 유지되는지 확인합니다. */
    @Test
    void firstImportStoragePreservesStableKeysAndOwnedReferences() {
        // Given: 임시 답변에서 검증한 세대원·주택 키와 동일 세대원 소유 이력이 있습니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var draft = json.readTree("""
                {
                  "maritalStatus":"SINGLE",
                  "paidIncomeTaxForFiveYears":false,
                  "household":[{"memberKey":"source-member-key","relationship":"LINEAL_ASCENDANT",
                      "registeredWith":"APPLICANT","winningHistory":[{"wonOn":"2020-01-01"}]}],
                  "ownedHomes":[{"homeKey":"source-home-key","ownerRole":"HOUSEHOLD_MEMBER",
                      "ownerMemberKey":"source-member-key","assetKind":"HOUSE","housingKind":"MULTI_USER"}]
                }
                """);

        // When: 이관 형태의 첫 쓰기를 같은 트랜잭션에서 처리합니다.
        transaction.executeWithoutResult(status -> draftStorage.insert(member, draft, now));

        // Then: 외부 키를 바꾸지 않고 FK만 저장 시점의 세대원 ID에 연결합니다.
        var answers = answerReader.findMemberAnswers(member).orElseThrow();
        assertThat(answers.homes()).singleElement().satisfies(home ->
                assertThat(home.memberKey()).isEqualTo("source-member-key"));
        var savedMember = householdMembers.findByMemberIdAndMemberKey(member, "source-member-key").orElseThrow();
        var savedHome = ownedHomes.findByMemberIdAndHomeKey(member, "source-home-key").orElseThrow();
        assertThat(savedHome.householdMemberId()).isEqualTo(savedMember.id());
        assertThat(winningRecords.findByMemberIdOrderById(member)).singleElement()
                .extracting(MemberWinningRecord::householdMemberId).isEqualTo(savedMember.id());
    }

    @Test
    void storesDisqualifiedWinFactsIndependentlyForApplicantAndSpouse() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var applicantFacts = json.treeToValue(json.readTree("""
                {"hasDisqualifiedWinCancellation":false}
                """), MemberProfile.Facts.class);
        var spouseFacts = json.treeToValue(json.readTree("""
                {"hasDisqualifiedWinCancellation":true,"disqualifiedWonOn":"2026-01-01"}
                """), MemberProfileSpouse.Facts.class);

        transaction.executeWithoutResult(status -> {
            var profile = new MemberProfile(member, MemberProfile.ApplyingWith.ALONE, MemberProfile.MaritalStatus.MARRIED, now);
            profile.replaceFacts(applicantFacts, null, null, null, now);
            profiles.save(profile);
            spouses.save(new MemberProfileSpouse(member, spouseFacts, null, null));
        });

        var applicant = profiles.findById(member).orElseThrow().facts();
        var spouse = spouses.findById(member).orElseThrow().facts();
        assertThat(applicant.hasDisqualifiedWinCancellation()).isFalse();
        assertThat(applicant.disqualifiedWonOn()).isNull();
        assertThat(spouse.hasDisqualifiedWinCancellation()).isTrue();
        assertThat(spouse.disqualifiedWonOn()).isEqualTo(LocalDate.of(2026, 1, 1));
    }

    /** 다른 저장 작업 안에서 읽어도 확정(커밋)된 회원 답변을 읽는지 확인합니다. */
    @Test
    void memberAnswerReaderUsesCommittedSnapshotInsideCallerWriteTransaction() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var draft = json.readTree("{\"maritalStatus\":\"SINGLE\",\"birthDate\":\"1990-01-01\"}");
        transaction.executeWithoutResult(status -> draftStorage.insert(member, draft, now));
        transaction.executeWithoutResult(status -> {
            jdbc.update("update member_profile set birth_date = date '1991-01-01' where member_id = ?", member);
            assertThat(answerReader.findMemberAnswers(member).orElseThrow().applicant().birthDate())
                    .isEqualTo(LocalDate.of(1990, 1, 1));
        });
        assertThat(answerReader.findMemberAnswers(member).orElseThrow().applicant().birthDate())
                .isEqualTo(LocalDate.of(1991, 1, 1));
    }

    /** 프로필 첫 이관이 동시에 두 번 실행되면 하나만 성공하는지 확인합니다. */
    @Test
    void simultaneousFirstProfileImportsYieldOneConflict() throws Exception {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var answers = json.readTree("{\"maritalStatus\":\"SINGLE\"}");
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> run = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                try {
                    transaction.executeWithoutResult(status -> draftStorage.insert(member, answers, now));
                    return 201;
                } catch (ApiException ex) {
                    return ex.status();
                }
            };
            var first = pool.submit(run);
            var second = pool.submit(run);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }
    }

    /** 옛 형식 요청이 세대원을 통째로 바꿔 주택 소유 연결이 끊기는 것을 409로 막는지 확인합니다. */
    @Test
    void preflightRejectsLegacyReplacementAndPreservesStoredRelations() {
        // Given: v2 세대원과 그 세대원에게 귀속된 주택이 저장됐습니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var original = json.readTree("""
                {"household":[{"memberKey":"stable-member","relationship":"OTHER","registeredWith":"APPLICANT"}],
                 "ownedHomes":[{"homeKey":"stable-home","ownerRole":"HOUSEHOLD_MEMBER","ownerMemberKey":"stable-member"}]}
                """);
        transaction.executeWithoutResult(status -> draftStorage.insert(member, original, now));
        var replacement = new MemberProfileService.ProfileUpdate(0L, 1, false,
                json.readTree("{\"household\":[{\"relationship\":\"OTHER\"}]}"));

        // When/Then: 구버전이 키 없이 세대원을 교체하면 409이고 기존 주택과 귀속을 읽을 수 있습니다.
        assertThatThrownBy(() -> profileApi.replaceProfile(member, replacement))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(409));
        long ownerId = householdMembers.findByMemberIdAndMemberKey(member, "stable-member").orElseThrow().id();
        assertThat(ownedHomes.findByMemberIdAndHomeKey(member, "stable-home")).get()
                .extracting(MemberOwnedHome::householdMemberId).isEqualTo(ownerId);
        assertThat(profiles.findById(member)).get().extracting(MemberProfile::revision).isEqualTo(0L);
    }

    /** 배우자 정보는 기혼일 때만, 옛 확인일은 값이 있을 때만 저장하는지 확인합니다. */
    @Test
    void firstImportStoresSpouseAndLegacyConfirmationOnlyWhenApplicable() {
        // Given: 두 입력 모두 본인 명의지만 혼인 상태와 그룹 확인일의 명시 여부가 다릅니다.
        var now = sessions.databaseTime();
        long married = members.save(new MemberAccount(null, null, now)).id();
        long single = members.save(new MemberAccount(null, null, now)).id();
        var retained = json.readTree("""
                {"maritalStatus":"MARRIED","factAsOfDate":"2026-11-13",
                 "spouse":{"ownsHome":false,"winningHistory":[{"wonOn":"2020-01-01"}]}}
                """);
        var omitted = json.readTree("""
                {"maritalStatus":"SINGLE","factAsOfDate":"2026-11-13",
                 "factConfirmationDates":{"housingConfirmedOn":null},
                 "spouse":{"ownsHome":false,"winningHistory":[{"wonOn":"2020-01-01"}]}}
                """);

        // When: 원래 키와 확인 정보가 보존되는 이관 형태로 저장합니다.
        transaction.executeWithoutResult(status -> {
            draftStorage.insert(married, retained, now);
            draftStorage.insert(single, omitted, now);
        });

        // Then: 기혼 본인 명의의 배우자는 남고, 미혼 배우자와 명시적 null의 구 확인일은 남지 않습니다.
        assertThat(spouses.findById(married)).isPresent();
        assertThat(winningRecords.findByMemberIdOrderById(married)).hasSize(1);
        assertThat(profiles.findById(married).orElseThrow().confirmationDates().factAsOfDate())
                .isEqualTo(LocalDate.of(2026, 11, 13));
        assertThat(spouses.findById(single)).isEmpty();
        assertThat(winningRecords.findByMemberIdOrderById(single)).isEmpty();
        assertThat(profiles.findById(single).orElseThrow().confirmationDates()).isNull();
    }

    /** 선호 설정과 지도 범위 안의 시설만 조회되는지 확인합니다. */
    @Test
    void preferenceAndFacilityQueriesReturnOnlyStoredSelectionsAndCandidates() {
        // Given: 세 종류의 회원 선호와 범위 안팎의 시설을 준비합니다.
        var now = sessions.databaseTime();
        long owner = members.save(new MemberAccount(null, null, now)).id();
        preferences.save(new MemberPreference(owner, now));
        transaction.executeWithoutResult(status -> {
            var current = preferences.findById(owner).orElseThrow();
            current.replace(Set.of(MemberPreference.Region.SEOUL), Set.of(MemberPreference.Facility.PARK),
                    Set.of(MemberPreference.HousingType.PUBLIC_SALE), now.plusSeconds(1));
        });
        var in = facilities.save(new Facility("TEST", "in-bound", Facility.Category.PARK, "범위 내",
                new BigDecimal("37.510001"), new BigDecimal("126.900001"), now));
        facilities.save(new Facility("TEST", "out-of-bound", Facility.Category.PARK, "범위 밖",
                new BigDecimal("37.610001"), new BigDecimal("126.900001"), now));

        // When/Then: 저장된 선택 세 집합과 요청한 경계에 포함된 시설만 조회합니다.
        transaction.executeWithoutResult(status -> {
            var current = preferences.findById(owner).orElseThrow();
            assertThat(current.regions()).containsExactly(MemberPreference.Region.SEOUL);
            assertThat(current.facilities()).containsExactly(MemberPreference.Facility.PARK);
            assertThat(current.housingTypes()).containsExactly(MemberPreference.HousingType.PUBLIC_SALE);
        });
        assertThat(location.findCandidates(kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory.PARK,
                new BigDecimal("37.50"), new BigDecimal("37.52"), new BigDecimal("126.90"), new BigDecimal("127.10")))
                .isNotEmpty().allSatisfy(candidate -> assertThat(candidate.straightMeters()).isNull());
        assertThat(facilities.findCandidates(Facility.Category.PARK, new BigDecimal("37.50"), new BigDecimal("37.52"),
                new BigDecimal("126.90"), new BigDecimal("126.91"))).singleElement().satisfies(found -> {
                    assertThat(found.id()).isEqualTo(in.id());
                    assertThat(found.name()).isEqualTo("범위 내");
                    assertThat(found.latitude()).isEqualByComparingTo("37.510001");
                    assertThat(found.longitude()).isEqualByComparingTo("126.900001");
                });
    }

    /** 신청 상태만 바꿀 때 기존 즐겨찾기 설정이 풀리지 않는지 확인합니다. */
    @Test
    void interestUpdateWithoutBookmarkPreservesExistingChoiceAndDefaultsNewRowToFalse() throws Exception {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long first = insertNotice("MYHOME", "partial-interest-1", "SEOUL");
        long second = insertNotice("MYHOME", "partial-interest-2", "SEOUL");
        transaction.executeWithoutResult(status -> {
            interests.upsert(member, first, MemberInterest.Status.INTERESTED, true, now);
            interests.upsert(member, first, MemberInterest.Status.APPLIED, (Boolean) null, now);
            interests.upsert(member, second, MemberInterest.Status.APPLIED, (Boolean) null, now);
        });
        assertThat(interests.findBookmarkedAnnouncementIds(member)).containsExactly(first);

        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var patch = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return transaction.execute(status -> interests.upsert(member, first, MemberInterest.Status.WON, null, now));
            });
            var clear = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return transaction.execute(status -> interests.clearBookmark(member, first, now));
            });
            assertThat(patch.get(8, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(clear.get(8, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(interests.findByMemberIdAndAnnouncementId(member, first)).get().satisfies(interest -> {
            assertThat(interest.bookmarked()).isFalse();
            assertThat(interest.status()).isEqualTo(MemberInterest.Status.WON);
        });
    }

    /** 즐겨찾기 해제와 알림 등록을 반복해도 결과가 같고 본인 것만 바뀌는지 확인합니다. */
    @Test
    void interestAndNotificationQueriesKeepMemberOwnershipAndAreIdempotent() {
        // Given: 회원과 공고, 인앱 수신 설정이 있습니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long notice = insertNotice("FEED_TEST", "feed", "SEOUL");
        var key = new NotificationSetting.Key(member, MemberNotification.Type.CANCELED, NotificationSetting.Channel.IN_APP);
        settings.saveAll(List.of(new NotificationSetting(key, true)));

        // When: 신청 상태를 저장하고 즐겨찾기를 두 번 해제하며, 동일 알림을 반복 등록합니다.
        transaction.executeWithoutResult(status -> {
            assertThat(interests.upsert(member, notice, MemberInterest.Status.APPLIED, true, now)).isEqualTo(1);
            assertThat(interests.findBookmarkedMemberIds(List.of(notice))).containsExactly(member);
            assertThat(interests.clearBookmark(member, notice, now.plusSeconds(1))).isEqualTo(1);
            assertThat(interests.clearBookmark(member, notice, now.plusSeconds(2))).isZero();
            var type = MemberNotification.Type.CANCELED;
            assertThat(notifications.insertIfAbsent(member, notice, type, "canceled", true,
                    new String[]{"SCHEDULE"}, "일정 변경", now)).isEqualTo(1);
            assertThat(notifications.insertIfAbsent(member, notice, type, "canceled", false, null, null, now)).isZero();
        });

        // Then: 사용자 신청 상태·알림 원문은 유지되며 읽음 시각은 최초 처리 값만 저장합니다.
        assertThat(settings.findById(key)).get().satisfies(saved -> {
            assertThat(saved.enabled()).isTrue();
            assertThat(saved.key()).isEqualTo(key);
        });
        assertThat(interests.findByMemberIdOrderByUpdatedAtDescIdDesc(member, PageRequest.of(0, 10)))
                .singleElement().satisfies(interest -> {
                    assertThat(interest.announcementId()).isEqualTo(notice);
                    assertThat(interest.bookmarked()).isFalse();
                    assertThat(interest.status()).isEqualTo(MemberInterest.Status.APPLIED);
                    assertThat(interest.updatedAt()).isEqualTo(now.plusSeconds(1));
                });
        var before = notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.of(0, 10)).getContent().getFirst();
        assertThat(before.announcementId()).isEqualTo(notice);
        assertThat(before.type()).isEqualTo(MemberNotification.Type.CANCELED);
        assertThat(before.eventKey()).isEqualTo("canceled");
        assertThat(before.scheduleChanged()).isTrue();
        assertThat(before.changeCategories()).containsExactly("SCHEDULE");
        assertThat(before.changeSummary()).isEqualTo("일정 변경");
        assertThat(before.createdAt()).isEqualTo(now);
        assertThat(before.readAt()).isNull();
        transaction.executeWithoutResult(status -> {
            assertThat(notifications.markRead(member + 10_000, before.id(), now)).isZero();
            assertThat(notifications.markRead(member, before.id(), now)).isEqualTo(1);
            assertThat(notifications.markRead(member, before.id(), now.plusSeconds(1))).isEqualTo(1);
        });
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.of(0, 10)))
                .singleElement().extracting(MemberNotification::readAt).isEqualTo(now);
    }

    /** 같은 정정을 두 경로가 처리해도 알림과 메일이 한 번만 만들어지는지 확인합니다. */
    @Test
    void correctionPathsShareOneNotificationAndDeliveryAcrossTransactions() throws Exception {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long announcement = insertNotice("MYHOME", "correction-race", "SEOUL");
        var confirmed = Optional.of(new ConfirmedCorrectionIncident("MYHOME", "official-amendment:race"));
        var revision = new Notice(announcement, 2, false, true, List.of(ChangeCategory.SCHEDULE), "일정 변경");
        var lineageNotice = new Notice(announcement, 2, true, true, List.of(ChangeCategory.SCHEDULE), "일정 변경");
        transaction.executeWithoutResult(status -> assertThat(notifications.insertIfAbsent(member, announcement,
                MemberNotification.Type.NEW_MATCH, "fixture", false, null, null, now)).isEqualTo(1));
        var start = new CyclicBarrier(2);

        try (var writers = Executors.newFixedThreadPool(2)) {
            var attempts = List.of(revision, lineageNotice).stream().map(notice -> writers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return transaction.execute(status -> corrections.storeWithEmail(member, confirmed, notice, now));
            })).toList();
            assertThat(List.of(attempts.get(0).get(10, TimeUnit.SECONDS), attempts.get(1).get(10, TimeUnit.SECONDS)))
                    .satisfiesExactlyInAnyOrder(
                            result -> assertThat(result).isInstanceOf(Created.class),
                            result -> assertThat(result).isEqualTo(NotCreated.ALREADY_RECORDED));
        }

        var replay = transaction.execute(status -> corrections.store(member, confirmed, revision, now));
        assertThat(replay).isEqualTo(NotCreated.ALREADY_RECORDED);
        assertThat(jdbc.queryForList("select event_key from notification where member_id = ? and type = 'CORRECTED'",
                String.class, member)).containsExactly("superseded:" + announcement);
        assertThat(jdbc.queryForObject("""
                select count(*) from notification_email_delivery d join notification n on n.id = d.notification_id
                where n.member_id = ? and n.type = 'CORRECTED'
                """, Long.class, member)).isEqualTo(1L);
        long correctionId = jdbc.queryForObject("select id from notification where member_id = ? and type = 'CORRECTED'",
                Long.class, member);
        assertThat(deliveries.findDue(now, PageRequest.of(0, 10)))
                .filteredOn(delivery -> delivery.notificationId() == correctionId)
                .singleElement().satisfies(delivery -> assertThat(delivery.attemptCount()).isZero());
    }

    /** 취소(rollback)된 정정은 알림 대상이 아니고, 확정된 정정은 재처리해도 알림이 한 번인지 확인합니다. */
    @Test
    void committedCorrectionIsDeliveredInNewTransactionAndReplayUsesSameIncident() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long announcement = insertNotice("MYHOME", "after-commit", "SEOUL");
        var event = new ConfirmedCorrection(announcement, 1, false, "MYHOME", "official:after-commit", false, null, null);
        transaction.executeWithoutResult(status -> {
            lineageApi.publishConfirmedCorrection(event);
            status.setRollbackOnly();
        });
        assertThat(correctionOutbox.claimNextPending(java.time.Duration.ofMinutes(1))).isEmpty();
        transaction.executeWithoutResult(status -> {
            lineageApi.publishConfirmedCorrection(event);
            assertThat(correctionOutbox.claimNextPending(java.time.Duration.ofMinutes(1))).isEmpty();
        });
        subscribeToCorrection(member, announcement);
        var claim = correctionOutbox.claimNextPending(java.time.Duration.ofMinutes(1)).orElseThrow();
        assertThat(correctionConsumer.deliver(claim, member, now)).isInstanceOf(Created.class);
        assertThat(correctionConsumer.deliver(claim, member, now)).isEqualTo(NotCreated.ALREADY_RECORDED);
        assertThat(correctionOutbox.completeIfUnchanged(claim)).isTrue();
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.ofSize(1))).hasSize(1);
    }

    /** 처리기가 없을 때 쌓인 정정 사건을 나중에 다시 처리해 알림을 만들 수 있는지 확인합니다. */
    @Test
    void eventCommittedWithoutConsumerRequiresReplayFromConfirmedEvidence() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long announcement = insertNotice("MYHOME", "offline-consumer", "SEOUL");
        var event = new ConfirmedCorrection(announcement, 1, false, "MYHOME", "official:offline", false, null, null);
        transaction.executeWithoutResult(status -> lineageApi.publishConfirmedCorrection(event));
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.ofSize(1))).isEmpty();
        subscribeToCorrection(member, announcement);
        var replay = correctionOutbox.claimNextPending(java.time.Duration.ofMinutes(1)).orElseThrow();
        assertThat(correctionConsumer.deliver(replay, member, now)).isInstanceOf(Created.class);
        assertThat(correctionConsumer.deliver(replay, member, now)).isEqualTo(NotCreated.ALREADY_RECORDED);
        assertThat(correctionOutbox.completeIfUnchanged(replay)).isTrue();
    }

    private void subscribeToCorrection(long member, long announcement) {
        jdbc.update("""
                insert into member_interest (member_id, announcement_id, status, bookmarked, updated_at)
                values (?, ?, 'INTERESTED', true, now())
                """, member, announcement);
        jdbc.update("""
                insert into notification_setting (member_id, type, channel, enabled)
                values (?, 'CORRECTED', 'IN_APP', true)
                """, member);
    }

    /** 기동 정리 조회는 기준 시각과 같거나 늦게 시작한 RUNNING을 제외하는지 확인합니다. */
    @Test
    void findRunningStartedBeforeExcludesRequestsStartedAtOrAfterCutoff() {
        // 다른 테스트가 남긴 행이 끼지 않도록 과거 시각을 씁니다. 간격은 timestamptz의 최소 단위입니다.
        var cutoff = OffsetDateTime.parse("2000-01-01T00:00:00Z");
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            // 원천별 진행 중 요청은 하나라 3행을 함께 둘 수 없습니다. 롤백되는 이 트랜잭션에서만 제약을 내립니다.
            jdbc.execute("drop index announcement_sync_request_active_source_key");
            long before = insertRunningSyncRequest(cutoff.minusNanos(1_000));
            insertRunningSyncRequest(cutoff);
            insertRunningSyncRequest(cutoff.plusNanos(1_000));

            assertThat(syncRequests.findRunningStartedBefore(cutoff, PageRequest.ofSize(10))).containsExactly(before);
        });
    }

    private long insertRunningSyncRequest(OffsetDateTime startedAt) {
        return jdbc.queryForObject("""
                insert into announcement_sync_request (source, status, requested_at, started_at)
                values ('MYHOME', 'RUNNING', ?, ?) returning id
                """, Long.class, startedAt, startedAt);
    }

    /** 같은 원천의 수집 요청은 하나만 받고, 실패 처리하면 다시 요청할 수 있는지 확인합니다. */
    @Test
    void syncQueueAllowsOneStartAndReleasesSourceAfterFailure() throws Exception {
        var now = sessions.databaseTime();
        long admin = members.save(new MemberAccount(null, null, now)).id();
        var source = kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source.MYHOME;
        long requestId = syncQueue.enqueue(source, admin, now).orElseThrow();
        assertThat(syncQueue.enqueue(source, admin, now)).isEmpty();
        var otherSource = kr.co.mycheongyak.integration.sync.application.ManualAnnouncementSyncService.Source.APPLYHOME;
        long other = syncQueue.enqueue(otherSource, admin, now).orElseThrow();
        assertThat(syncQueue.findQueued(10)).contains(
                new kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.QueuedRequest(requestId, source),
                new kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.QueuedRequest(other, otherSource));
        assertThat(syncQueue.fail(requestId, now)).isFalse();
        var main = kr.co.mycheongyak.housing.application.ManualImportRun.Stage.MYHOME_MAIN;
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> start = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return syncQueue.start(requestId, Set.of(main), now).isPresent();
            };
            var first = pool.submit(start);
            var second = pool.submit(start);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(syncQueue.findQueued(10)).noneMatch(row -> row.requestId() == requestId);
        assertThat(syncQueue.fail(requestId, now)).isTrue();
        assertThat(syncQueue.fail(requestId, now)).isFalse();
        long second = syncQueue.enqueue(source, admin, now).orElseThrow();
        var run = syncQueue.start(second, Set.of(main), now).orElseThrow();
        var result = importer.applyWithEvidence(run, main, syncBatch("MYHOME", "queue-fixture", now,
                kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome.PARTIAL));
        assertThat(syncQueue.finish(run, now)).hasValue(kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.Completion.FAILED);
        assertThat(syncQueue.start(second, Set.of(main), now)).isEmpty();
        assertThat(jdbc.queryForObject("select sync_request_id from announcement_import_batch where id = ?",
                Long.class, result.importBatchId())).isEqualTo(second);
        assertThatThrownBy(() -> importer.applyWithEvidence(run, main, syncBatch("MYHOME", "late", now,
                kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome.COMPLETE)))
                .isInstanceOf(kr.co.mycheongyak.housing.application.AnnouncementImportService.ExecutionLost.class);

        var applyMain = kr.co.mycheongyak.housing.application.ManualImportRun.Stage.APPLYHOME_MAIN;
        var remaining = kr.co.mycheongyak.housing.application.ManualImportRun.Stage.APPLYHOME_REMAINING;
        var optional = kr.co.mycheongyak.housing.application.ManualImportRun.Stage.APPLYHOME_OPTIONAL;
        var otherRun = syncQueue.start(other, Set.of(applyMain, remaining, optional), now).orElseThrow();
        var complete = kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome.COMPLETE;
        var legacy = importer.applyWithEvidence(syncBatch("청약홈", "scheduled", now, complete));
        assertThat(jdbc.queryForObject("select sync_request_id from announcement_import_batch where id = ?",
                Long.class, legacy.importBatchId())).isNull();
        importer.applyWithEvidence(otherRun, applyMain, syncBatch("청약홈", "queue-legacy-fixture", now, complete));
        importer.applyWithEvidence(otherRun, remaining, syncBatch("CHEONGYAKHOME_REMAINING", "remaining", now, complete));
        importer.applyWithEvidence(otherRun, optional, syncBatch("CHEONGYAKHOME_OPTIONAL", "optional", now, complete));
        assertThatThrownBy(() -> importer.applyWithEvidence(
                otherRun, optional, syncBatch("CHEONGYAKHOME_OPTIONAL", "duplicate", now, complete)))
                .isInstanceOf(kr.co.mycheongyak.housing.application.AnnouncementImportService.ExecutionLost.class);
        assertThat(syncQueue.finish(otherRun, now)).hasValue(
                kr.co.mycheongyak.integration.sync.application.AnnouncementSyncQueue.Completion.COMPLETED);
        assertThat(jdbc.queryForObject("select count(*) from announcement_import_batch where sync_request_id = ?",
                Long.class, other)).isEqualTo(3);
    }

    /** 큐의 완료 처리만 보는 배치입니다. 0건 수신은 누락 판정을 보류하고 PARTIAL이 되므로 1건 수신으로 둡니다(#418). */
    private static kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch syncBatch(
            String source, String scope, OffsetDateTime at,
            kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome outcome) {
        return new kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch(
                source, new kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope(
                        scope, null, null, Set.of("SEOUL")), at.toInstant(),
                new kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence(
                        outcome, 1, 1, null, null, List.of()), List.of(), List.of());
    }

    /**
     * 청약홈 공고가 이미 있으면 같은 공고의 LH 행을 승격하지 않아 중복이 생기지 않는지 확인합니다.
     * SQL만 직접 호출해 청약홈의 두 원천 표기 모두를 검사합니다.
     */
    @Test
    void promoteLhSqlRejectsBothCheongyakhomeAliases() {
        for (var pair : List.of(List.of("청약홈", "CHEONGYAKHOME"), List.of("CHEONGYAKHOME", "청약홈"))) {
            String existingSource = pair.get(0);
            String target = pair.get(1);
            String houseNo = "alias-" + UUID.randomUUID();
            jdbc.update("""
                    insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                        revision, notice_fingerprint, updated_at, last_seen_at)
                    values (?, ?, ?, '별칭 표본', 'SEOUL', 'ACTIVE', 1, 'fixture', now(), now())
                    """, existingSource, houseNo, houseNo);
            long lh = insertNotice("LH", "lh-" + houseNo, "SEOUL");
            jdbc.update("update announcement set lh_pan_id = ? where id = ?", "pan-" + houseNo, lh);

            int updated = transaction.execute(status ->
                    announcements.promoteLh(lh, "SEOUL", "pan-" + houseNo, target, houseNo, houseNo));

            assertThat(updated).as("기존 %s가 있을 때 %s 승격", existingSource, target).isZero();
            assertThat(jdbc.queryForObject("select source from announcement where id = ?", String.class, lh))
                    .isEqualTo("LH");
        }
    }

    /** LH 공고를 다른 원천으로 승격해도 공고 ID와 회원의 즐겨찾기가 유지되는지 확인합니다. */
    @Test
    void promotedLhPreservesInterestAndUsesPublicCandidateContract() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long original = insertNotice("LH", "lh-promotion", "SEOUL");
        jdbc.update("update announcement set lh_pan_id = ? where id = ?", "lh-pan-key", original);
        var key = new kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey("promoted", "source-no");
        var source = kr.co.mycheongyak.housing.application.AnnouncementLineageService.PrimarySource.MYHOME;

        transaction.executeWithoutResult(status -> {
            assertThat(interests.upsert(member, Long.MAX_VALUE, MemberInterest.Status.INTERESTED, true, now)).isZero();
            assertThat(interests.upsert(member, original, MemberInterest.Status.INTERESTED, true, now)).isEqualTo(1);
            initialSettings.initialize(member, true, false);
            lineageApi.promoteConfirmedLh(original, "SEOUL", "lh-pan-key", source, key);
            lineageApi.promoteConfirmedLh(original, "SEOUL", "lh-pan-key", source, key);
        });

        assertThat(announcements.findBySourceAndHouseManageNoAndNoticeNo("MYHOME", "promoted", "source-no"))
                .get().extracting(Announcement::id).isEqualTo(original);
        assertThat(interests.findBookmarkedAnnouncementIds(member)).containsExactly(original);
        assertThat(settings.findByKeyMemberId(member)).hasSize(12);
        assertThat(queries.findActiveCandidates(original - 1, 1)).singleElement()
                .extracting(AnnouncementQueryService.CandidateNotice::announcementId).isEqualTo(original);
    }

    /** 다른 작업이 처리 중인 메일은 건너뛰고, 재시도 후 발송 완료가 저장되는지 확인합니다. */
    @Test
    void emailWorkerSkipsLockedRowsAndPersistsRetryThenSent() throws Exception {
        var now = sessions.databaseTime().minusDays(30);
        long notification = enqueueWorkerFixture("mail-worker-lock", now);
        var claim = emailQueue.claimNextDue().orElseThrow();
        assertThat(claim.notificationId()).isEqualTo(notification);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var competingWorker = pool.submit(() -> transaction.execute(status ->
                    deliveries.lockClaimable(now, now.minusHours(20), 3))).get(5, TimeUnit.SECONDS);
            assertThat(competingWorker).isEmpty();
        }
        assertThat(emailQueue.prepareSend(claim, ignored -> workerMail())).isPresent();
        assertThat(emailQueue.finish(claim, kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure.RETRYABLE_FAILURE,
                java.time.Duration.ofSeconds(5))).isTrue();
        jdbc.update("update notification_email_delivery set next_attempt_at = ? where notification_id = ?", now, notification);
        var retry = emailQueue.claimNextDue().orElseThrow();
        assertThat(retry.notificationId()).isEqualTo(notification);
        assertThat(emailQueue.prepareSend(retry, ignored -> workerMail())).isPresent();
        assertThat(emailQueue.finish(retry, new kr.co.mycheongyak.common.integration.TransactionalMailSender.Accepted("provider-fixture"),
                java.time.Duration.ofSeconds(5))).isTrue();
        assertThat(jdbc.queryForObject("""
                select status || ':' || attempt_count from notification_email_delivery where notification_id = ?
                """, String.class, notification)).isEqualTo("SENT:2");
    }

    /** 인증한 이메일만 발송 대상이 되고, 주소가 로그 문자열에 드러나지 않는지 확인합니다. */
    @Test
    void mailRecipientLookupReturnsOnlyVerifiedAddress() {
        var now = sessions.databaseTime();
        var account = members.save(new MemberAccount("verified-fixture@example.test", null, now));
        assertThat(accountAccess.findVerifiedEmail(account.id())).isEmpty();
        account.verifyEmail(now);
        members.save(account);
        var address = accountAccess.findVerifiedEmail(account.id()).orElseThrow();
        assertThat(address.address()).isEqualTo("verified-fixture@example.test");
        assertThat(address.toString()).doesNotContain(address.address());
    }

    /** 중간에 취소된 메일 작업은 다시 처리되고, 접수 여부를 모르는 메일은 자동 재발송하지 않는지 확인합니다. */
    @Test
    void rolledBackEmailClaimRemainsDueAndUnknownAcceptanceIsQuarantined() {
        var now = sessions.databaseTime().minusDays(60);
        long notification = enqueueWorkerFixture("mail-uncertain", now);
        transaction.executeWithoutResult(status -> {
            var row = deliveries.lockClaimable(now, now.minusHours(20), 3).orElseThrow();
            assertThat(row.notificationId()).isEqualTo(notification);
            row.claim(java.util.UUID.randomUUID(), now, java.time.Duration.ofMinutes(2), java.time.Duration.ofHours(20));
            status.setRollbackOnly();
        });
        var claim = emailQueue.claimNextDue().orElseThrow();
        assertThat(claim.notificationId()).isEqualTo(notification);
        assertThat(emailQueue.prepareSend(claim, ignored -> workerMail())).isPresent();
        assertThat(emailQueue.finish(claim, kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure.ACCEPTANCE_UNKNOWN,
                java.time.Duration.ofSeconds(5))).isTrue();
        assertThat(jdbc.queryForObject("""
                select status || ':' || last_error_code from notification_email_delivery where notification_id = ?
                """, String.class, notification)).isEqualTo("ACCEPTANCE_UNKNOWN:ACCEPTANCE_UNKNOWN");
    }

    private long enqueueWorkerFixture(String prefix, OffsetDateTime now) {
        var account = new MemberAccount(prefix + "@example.test", null, now);
        account.verifyEmail(now);
        long member = members.save(account).id();
        long notice = insertNotice("MYHOME", prefix, "SEOUL");
        return transaction.execute(status -> {
            initialSettings.initialize(member, true, true);
            notifications.insertIfAbsent(member, notice, MemberNotification.Type.NEW_MATCH, prefix, false, null, null, now);
            long id = notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.ofSize(1)).getContent().getFirst().id();
            deliveries.enqueue(id, now);
            return id;
        });
    }

    private static kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.DeliveryDraft workerMail() {
        return new kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.DeliveryDraft(
                new kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Message(
                        "fixture/from@example.test", "subject", "body"),
                new kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Eligibility(true, Set.of()));
    }

    /** 확인되지 않은 정정은 알림을 보류하고, 확정 뒤에만 만드는지 확인합니다. */
    @Test
    void unconfirmedCorrectionsAreHeldAndLaterSeparateLineageIsPreserved() {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        long announcement = insertNotice("MYHOME", "correction-separate", "SEOUL");
        var revision = new Notice(announcement, 2, false, false, null, null);
        var lineageNotice = new Notice(announcement, 2, true, false, null, null);
        var first = Optional.of(new ConfirmedCorrectionIncident("MYHOME", "official-amendment:first"));
        var second = Optional.of(new ConfirmedCorrectionIncident("MYHOME", "official-amendment:second"));
        var third = Optional.of(new ConfirmedCorrectionIncident("MYHOME", "official-amendment:third"));

        var held = transaction.execute(status -> corrections.store(member, Optional.empty(), revision, now));
        assertThat(held).isEqualTo(NotCreated.HELD_FOR_CONFIRMATION);
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.of(0, 10))).isEmpty();
        transaction.executeWithoutResult(status -> {
            assertThat(corrections.store(member, first, revision, now)).isInstanceOf(Created.class);
            status.setRollbackOnly();
        });
        assertThat(notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.of(0, 10))).isEmpty();

        transaction.executeWithoutResult(status -> {
            assertThat(corrections.store(member, first, revision, now)).isInstanceOf(Created.class);
            assertThat(corrections.store(member, Optional.empty(), lineageNotice, now)).isEqualTo(NotCreated.HELD_FOR_CONFIRMATION);
            assertThat(corrections.store(member, second, lineageNotice, now)).isInstanceOf(Created.class);
            assertThat(corrections.store(member, third, lineageNotice, now)).isInstanceOf(Created.class);
        });

        assertThat(jdbc.queryForList("select event_key from notification where member_id = ?", String.class, member))
                .containsExactlyInAnyOrder("revision:2", "superseded:" + announcement, "superseded:" + announcement);
        long originalId = jdbc.queryForObject("""
                select id from notification where member_id = ? and event_key = 'revision:2'
                """, Long.class, member);
        var confirmedReplay = transaction.execute(status -> corrections.store(member, first, lineageNotice, now));
        assertThat(confirmedReplay).isEqualTo(NotCreated.ALREADY_RECORDED);
        assertThat(jdbc.queryForObject("select event_key from notification where id = ?", String.class, originalId))
                .isEqualTo("superseded:" + announcement);
        long otherNotice = insertNotice("MYHOME", "correction-conflict", "SEOUL");
        var conflict = transaction.execute(status -> corrections.store(member, first,
                new Notice(otherNotice, 2, true, false, null, null), now));
        assertThat(conflict).isEqualTo(NotCreated.TARGET_CONFLICT);
        assertThat(jdbc.queryForObject("select count(*) from notification where announcement_id = ?", Long.class, otherNotice))
                .isZero();
    }

    /** 카카오 연결은 본인 브라우저의 유효한 요청 하나로만, 한 번만 되는지 확인합니다. */
    @Test
    void kakaoLinkRequiresUniqueLiveBoundTransactionAndOnlyOneWorkerLinks() throws Exception {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        byte[] binding = new SecureRandom().generateSeed(32);
        long id = pendingKakaoLink(member, binding, "concurrent-kakao-link", now, now.plusMinutes(2));
        var noMatch = kr.co.mycheongyak.member.account.application.KakaoLinkStore.Result.NO_UNIQUE_LIVE_TRANSACTION;
        assertThat(kakaoLinks.complete(member + 1_000_000, binding)).isEqualTo(noMatch);
        assertThat(kakaoLinks.complete(member, new byte[32])).isEqualTo(noMatch);

        var start = new CyclicBarrier(2);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var attempts = java.util.stream.IntStream.range(0, 2).mapToObj(index -> workers.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return kakaoLinks.complete(member, binding);
            })).toList();
            assertThat(List.of(attempts.get(0).get(8, TimeUnit.SECONDS), attempts.get(1).get(8, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(noMatch, kr.co.mycheongyak.member.account.application.KakaoLinkStore.Result.LINKED);
        }
        assertThat(jdbc.queryForObject("select status from kakao_login_transaction where id = ?", String.class, id))
                .isEqualTo("COMPLETED");
        pendingKakaoLink(member, binding, "ambiguous-pending-first", now, now.plusMinutes(2));
        pendingKakaoLink(member, binding, "ambiguous-pending-second", now, now.plusMinutes(2));
        assertThat(kakaoLinks.complete(member, binding)).isEqualTo(noMatch);
    }

    /** 잠금을 기다리는 동안 만료된 카카오 요청은 연결되지 않는지 확인합니다. */
    @Test
    void kakaoLinkRechecksExpiryAfterWaitingOnTransactionLock() throws Exception {
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        byte[] binding = new SecureRandom().generateSeed(32);
        long id = pendingKakaoLink(member, binding, "kakao-lock-expiry", now, now.plusSeconds(4));

        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = transaction.execute(status -> {
                assertThat(kakao.lockBoundLink(id, member, binding)).isPresent();
                var attempt = pool.submit(() -> kakaoLinks.complete(member, binding));
                boolean observed = false;
                for (int i = 0; i < 100 && !observed; i++) {
                    jdbc.execute("select pg_stat_clear_snapshot()");
                    observed = Boolean.TRUE.equals(jdbc.queryForObject("""
                            select exists (select 1 from pg_stat_activity
                                where pg_backend_pid() = any(pg_blocking_pids(pid)))
                            """, Boolean.class));
                    if (!observed) {
                        jdbc.execute("select pg_sleep(0.02)");
                    }
                }
                assertThat(observed).isTrue();
                assertThat(sessions.databaseTime()).isBefore(now.plusSeconds(4));
                jdbc.execute("select pg_sleep(4)");
                return attempt;
            });
            assertThat(waiting.get(8, TimeUnit.SECONDS))
                    .isEqualTo(kr.co.mycheongyak.member.account.application.KakaoLinkStore.Result.NO_UNIQUE_LIVE_TRANSACTION);
        }
        assertThat(externalAccounts.findByProviderAndSubject(MemberExternalAccount.Provider.KAKAO, "kakao-lock-expiry"))
                .isEmpty();
    }

    private long pendingKakaoLink(long member, byte[] binding, String subject, OffsetDateTime at, OffsetDateTime expires) {
        byte[] state = new SecureRandom().generateSeed(32);
        long id = kakao.save(new KakaoLoginTransaction(state, binding, KakaoLoginTransaction.Mode.LOGIN,
                null, null, at, at.plusMinutes(3))).id();
        transaction.executeWithoutResult(status -> {
            assertThat(kakao.consumeCallback(state, binding)).isPresent();
            assertThat(kakao.markLinkPending(id, subject, member, expires)).isEqualTo(1);
        });
        return id;
    }

    /** 카카오 콜백은 요청을 시작한 브라우저에서 한 번만 처리되는지 확인합니다. */
    @Test
    void kakaoCallbackCanOnlyBeConsumedWithTheIssuedBinding() {
        // Given: 가입 화면에서 채널 선택과 결속 해시를 기록한 거래입니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        byte[] state = new byte[32];
        var binding = new byte[32];
        binding[0] = 1;
        var created = kakao.save(new KakaoLoginTransaction(state, binding, KakaoLoginTransaction.Mode.SIGNUP,
                true, false, now, now.plusMinutes(10)));

        // When/Then: 비결속 요청은 거래를 바꾸지 않고, 유효한 콜백만 한 번 소비해 연결 대기로 전환합니다.
        transaction.executeWithoutResult(status -> {
            assertThat(kakao.consumeCallback(state, new byte[32])).isEmpty();
            var callback = kakao.consumeCallback(state, binding).orElseThrow();
            assertThat(callback.id()).isEqualTo(created.id());
            assertThat(callback.mode()).isEqualTo(KakaoLoginTransaction.Mode.SIGNUP);
            assertThat(callback.notifyInApp()).isTrue();
            assertThat(callback.notifyEmail()).isFalse();
            assertThat(kakao.consumeCallback(state, binding)).isEmpty();
            assertThat(kakao.markLinkPending(created.id(), "fixture-bound-subject", member, now.plusMinutes(10))).isEqualTo(1);
            assertThat(kakao.lockBoundLink(created.id(), member + 10_000, binding)).isEmpty();
            var link = kakao.lockBoundLink(created.id(), member, binding).orElseThrow();
            assertThat(link.kakaoSubject()).isEqualTo("fixture-bound-subject");
            assertThat(link.expiresAt()).isEqualTo(now.plusMinutes(10));
            assertThat(kakao.finishLink(created.id(), false)).isEqualTo(1);
            assertThat(kakao.lockBoundLink(created.id(), member, binding)).isEmpty();
        });
    }

    private boolean tryLink(long previous, long next) {
        try {
            return lineage.link("MYHOME", "SEOUL", previous, next);
        } catch (LineageConflictException e) {
            assertThat(e).hasMessageContaining("순환");
            return false;
        }
    }

    private long insertNotice(String source, String key, String region) {
        return jdbc.queryForObject("""
                insert into announcement (source, house_manage_no, notice_no, title, region, source_status,
                    revision, notice_fingerprint, updated_at, last_seen_at)
                values (?, ?, ?, '계보 표본', ?, 'ACTIVE', 1, 'fixture', now(), now()) returning id
                """, Long.class, source, key, "MYHOME".equals(source) ? region : key, region);
    }

    /** 수집 실행 기록이 DB에 저장되는지 확인합니다. */
    @Test
    void importBatchEvidenceCanBeWritten() {
        var saved = batches.save(new AnnouncementImportBatch("MAPPING", "scope", Map.of("from", "2026-11-01"),
                OffsetDateTime.parse("2026-12-08T00:00:00Z"), "COMPLETE",
                new AnnouncementImportBatch.Counts(1, 1, 1, "matchCount"),
                List.of(Map.of("page", 1, "succeeded", true))));
        assertThat(saved.id()).isPositive();
    }

    /** 초안의 null 값이 보존되고, 168시간 만료와 해시 기준 삭제가 동작하는지 확인합니다. */
    @Test
    void guestDraftKeepsExplicitNullAndDeletesByHash() {
        var created = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        var answers = new HashMap<String, Object>();
        answers.put("birthDate", null);
        drafts.save(new GuestDraft("hash-only", answers, created, created.plusHours(168)));

        var found = drafts.findByTokenHash("hash-only").orElseThrow();
        assertThat(found.answers()).containsOnlyKeys("birthDate").containsEntry("birthDate", null);
        assertThat(found.expiresAt()).isEqualTo(created.plusHours(168));
        found.replaceAnswers(Map.of());
        drafts.save(found);
        assertThat(drafts.findByTokenHash("hash-only").orElseThrow().answers()).isEmpty();
        long deleted = transaction.execute(status -> drafts.deleteByTokenHash("hash-only"));
        assertThat(deleted).isEqualTo(1);
    }
}
