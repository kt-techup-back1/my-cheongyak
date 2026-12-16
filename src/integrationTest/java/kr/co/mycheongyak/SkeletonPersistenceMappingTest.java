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
import kr.co.mycheongyak.member.profile.application.ProfileDraftMapper;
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
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 수집·임시 입력 담당자가 사용할 쓰기 매핑이 실제 PostgreSQL의 제약(CHECK·FK·jsonb·배열)을 통과하는지 확인합니다.
 * 업무 규칙(언제 저장·전이하는지)은 검사하지 않습니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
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
    @Autowired MemberAccountRepository members;
    @Autowired MemberSessionRepository sessions;
    @Autowired HousingModelPaymentScheduleRepository paymentSchedules;
    @Autowired MemberExternalAccountRepository externalAccounts;
    @Autowired MemberOneTimeTokenRepository oneTimeTokens;
    @Autowired MemberOwnedHomeRepository ownedHomes;
    @Autowired MemberProfileRepository profiles;
    @Autowired MemberProfileSpouseRepository spouses;
    @Autowired OwnedHomeReconfirmationStore reconfirmation;
    @Autowired ProfileDraftStorage draftStorage;
    @Autowired ProfileDraftMapper draftMapper;
    @Autowired MemberProfileService profileApi;
    @Autowired JsonMapper json;
    @Autowired MemberPreferenceRepository preferences;
    @Autowired FacilityRepository facilities;
    @Autowired MemberInterestRepository interests;
    @Autowired MemberNotificationRepository notifications;
    @Autowired CorrectionNotificationStore corrections;
    @Autowired NotificationEmailDeliveryRepository deliveries;
    @Autowired NotificationSettingRepository settings;
    @Autowired KakaoLoginTransactionRepository kakao;
    @Autowired MemberHouseholdMemberRepository householdMembers;
    @Autowired MemberWinningRecordRepository winningRecords;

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

    @Test
    void concurrentLineageWritesCannotCreateCycle() throws Exception {
        // Given: 같은 원천·지역의 두 공고가 있고, 같은 원천 공고번호의 경기 공고는 별도 행입니다.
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
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now)).contains(MemberAccount.Role.USER);
        assertThat(sessions.findActiveMemberRole(session.id(), account.id() + 1, now)).isEmpty();
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now.plusDays(14))).isEmpty();
        transaction.executeWithoutResult(status -> {
            var locked = sessions.findByRefreshHashForUpdate(current);
            assertThat(locked).singleElement().satisfies(row -> assertThat(row.matchesCurrentRefreshHash(current)).isTrue());
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isEqualTo(1);
            assertThat(sessions.rotate(session.id(), current, next, sessions.databaseTime())).isZero();
        });

        // When/Then: 브라우저가 교체 직전 해시로 로그아웃해도 해당 세션의 Access 확인은 실패합니다.
        transaction.executeWithoutResult(status -> assertThat(sessions.logout(current, sessions.databaseTime())).isEqualTo(1));
        assertThat(sessions.findActiveMemberRole(session.id(), account.id(), now)).isEmpty();
    }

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
        assertThat(reconfirmation.apply(member, 0, "reconfirm-0",
                new OwnedHomeReconfirmationStore.StillUncertain())).isZero();
        assertThat(reconfirmation.apply(member, 0, "reconfirm-1",
                new OwnedHomeReconfirmationStore.KeepSole())).isEqualTo(1);
        assertThat(reconfirmation.apply(member, 1, "reconfirm-2",
                new OwnedHomeReconfirmationStore.KeepJoint(household, new BigDecimal("45.50"), true))).isEqualTo(2);
        assertThatThrownBy(() -> reconfirmation.apply(member, 1, "reconfirm-3",
                new OwnedHomeReconfirmationStore.Disposed(LocalDate.of(2026, 8, 14)))).isInstanceOf(ApiException.class);
        assertThat(reconfirmation.apply(member, 2, "reconfirm-3",
                new OwnedHomeReconfirmationStore.Disposed(LocalDate.of(2026, 8, 14)))).isEqualTo(3);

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

    @Test
    void firstImportStoragePreservesStableKeysAndOwnedReferences() {
        // Given: 임시 답변에서 검증한 세대원·주택 키와 동일 세대원 소유 이력이 있습니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var draft = draftMapper.map(json.readTree("""
                {
                  "maritalStatus":"SINGLE",
                  "paidIncomeTaxForFiveYears":false,
                  "household":[{"memberKey":"source-member-key","relationship":"LINEAL_ASCENDANT",
                      "registeredWith":"APPLICANT","winningHistory":[{"wonOn":"2020-01-01"}]}],
                  "ownedHomes":[{"homeKey":"source-home-key","ownerRole":"HOUSEHOLD_MEMBER",
                      "ownerMemberKey":"source-member-key","assetKind":"HOUSE","housingKind":"MULTI_USER"}]
                }
                """));

        // When: 이관 형태의 첫 쓰기를 같은 트랜잭션에서 처리합니다.
        transaction.executeWithoutResult(status -> draftStorage.insert(member, draft, now));

        // Then: 외부 키를 바꾸지 않고 FK만 저장 시점의 세대원 ID에 연결합니다.
        var savedMember = householdMembers.findByMemberIdAndMemberKey(member, "source-member-key").orElseThrow();
        var savedHome = ownedHomes.findByMemberIdAndHomeKey(member, "source-home-key").orElseThrow();
        assertThat(savedHome.householdMemberId()).isEqualTo(savedMember.id());
        assertThat(winningRecords.findByMemberIdOrderById(member)).singleElement()
                .extracting(MemberWinningRecord::householdMemberId).isEqualTo(savedMember.id());
    }

    @Test
    void preflightRejectsLegacyReplacementAndPreservesStoredRelations() {
        // Given: v2 세대원과 그 세대원에게 귀속된 주택이 저장됐습니다.
        var now = sessions.databaseTime();
        long member = members.save(new MemberAccount(null, null, now)).id();
        var original = draftMapper.map(json.readTree("""
                {"household":[{"memberKey":"stable-member","relationship":"OTHER","registeredWith":"APPLICANT"}],
                 "ownedHomes":[{"homeKey":"stable-home","ownerRole":"HOUSEHOLD_MEMBER","ownerMemberKey":"stable-member"}]}
                """));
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

    @Test
    void firstImportStoresSpouseAndLegacyConfirmationOnlyWhenApplicable() {
        // Given: 두 입력 모두 본인 명의지만 혼인 상태와 그룹 확인일의 명시 여부가 다릅니다.
        var now = sessions.databaseTime();
        long married = members.save(new MemberAccount(null, null, now)).id();
        long single = members.save(new MemberAccount(null, null, now)).id();
        var retained = draftMapper.map(json.readTree("""
                {"maritalStatus":"MARRIED","factAsOfDate":"2026-11-13",
                 "spouse":{"ownsHome":false,"winningHistory":[{"wonOn":"2020-01-01"}]}}
                """));
        var omitted = draftMapper.map(json.readTree("""
                {"maritalStatus":"SINGLE","factAsOfDate":"2026-11-13",
                 "factConfirmationDates":{"housingConfirmedOn":null},
                 "spouse":{"ownsHome":false,"winningHistory":[{"wonOn":"2020-01-01"}]}}
                """));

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
        assertThat(facilities.findCandidates(Facility.Category.PARK, new BigDecimal("37.50"), new BigDecimal("37.52"),
                new BigDecimal("126.90"), new BigDecimal("126.91"))).singleElement().satisfies(found -> {
                    assertThat(found.id()).isEqualTo(in.id());
                    assertThat(found.name()).isEqualTo("범위 내");
                    assertThat(found.latitude()).isEqualByComparingTo("37.510001");
                    assertThat(found.longitude()).isEqualByComparingTo("126.900001");
                });
    }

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
        var before = notifications.findByMemberIdOrderByCreatedAtDescIdDesc(member, PageRequest.of(0, 10)).getFirst();
        assertThat(before.announcementId()).isEqualTo(notice);
        assertThat(before.type()).isEqualTo(MemberNotification.Type.CANCELED);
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
                return transaction.execute(status -> {
                    var result = corrections.store(member, confirmed, notice, now);
                    if (result instanceof Created created) {
                        assertThat(deliveries.enqueue(created.notificationId(), now)).isEqualTo(1);
                    }
                    return result;
                });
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

    @Test
    void importBatchEvidenceCanBeWritten() {
        var saved = batches.save(new AnnouncementImportBatch("MAPPING", "scope", Map.of("from", "2026-11-01"),
                OffsetDateTime.parse("2026-12-08T00:00:00Z"), "COMPLETE",
                new AnnouncementImportBatch.Counts(1, 1, 1, "matchCount"),
                List.of(Map.of("page", 1, "succeeded", true))));
        assertThat(saved.id()).isPositive();
    }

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
