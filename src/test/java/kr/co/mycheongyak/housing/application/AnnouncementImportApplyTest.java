package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * #65 markMissing·applyCancellation 경계 분기 단위 테스트.
 */
class AnnouncementImportApplyTest {
    @Test
    void markMissingDoesNothingWhenOutcomeIsPartial() {
        // Given: PARTIAL이면 누락 판정 근거가 없음(ERD 4절)
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var batch = batch(Outcome.PARTIAL, List.of(new PageEvidence(1, 0, false)));

        // When / Then
        assertThat(service.markMissing(batch)).isZero();
        verifyNoInteractions(announcements);
    }

    @Test
    void markMissingDoesNothingWhenOutcomeIsFailed() {
        // Given: FAILED도 COMPLETE가 아니므로 누락 처리하지 않음
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var batch = batch(Outcome.FAILED, List.of(new PageEvidence(1, 0, false)));

        // When / Then
        assertThat(service.markMissing(batch)).isZero();
        verifyNoInteractions(announcements);
    }

    @Test
    void markMissingSkipsAlreadyMissingOrCanceledNotices() {
        // Given: COMPLETE 빈 배치지만 기존 공고가 MISSING·CANCELED면 ACTIVE만 누락 대상
        var announcements = mock(AnnouncementRepository.class);
        var missing = announcement("MISSING_UNCONFIRMED", 2L);
        var canceled = announcement("CANCELED_CONFIRMED", 5L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(missing, canceled));
        var service = newService(announcements);

        // When / Then
        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
        assertThat(missing.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(missing.revision()).isEqualTo(2L);
        assertThat(canceled.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(canceled.revision()).isEqualTo(5L);
    }

    @Test
    void markMissingSkipsWhenNoticeDateIsNull() {
        // Given: 날짜 창이 있는데 공고일이 null이면 범위 포함을 입증할 수 없음
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L, null, "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        var service = newService(announcements);

        // When / Then
        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(1L);
    }

    @Test
    void markMissingSkipsNoticeAlreadyPresentInBatch() {
        // Given: COMPLETE 배치에 같은 원천 키가 있으면 누락이 아님
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        var service = newService(announcements);
        var batch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 1, 1, 1, "matchCount",
                        List.of(new PageEvidence(1, 1, true))),
                List.of(receivedNotice()),
                List.of());

        // When / Then
        assertThat(service.markMissing(batch)).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void markMissingMarksActiveNoticeInScope() {
        // Given: 범위 안 ACTIVE가 COMPLETE 빈 배치에 없음
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        // When
        int missing = service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))));

        // Then
        assertThat(missing).isEqualTo(1);
        ArgumentCaptor<Announcement> saved = ArgumentCaptor.forClass(Announcement.class);
        verify(announcements).save(saved.capture());
        assertThat(saved.getValue().sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(saved.getValue().revision()).isEqualTo(2L);
    }

    @Test
    void markMissingMatchesKoreanScopeRegionToStoredSeoul() {
        // Given: DB region=SEOUL, Scope regions=["서울"] — 정규화 후 같은 키로 매칭
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L, LocalDate.of(2026, 11, 13), "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        // When / Then
        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isEqualTo(1);
        assertThat(active.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
    }

    @Test
    void applyCancellationIgnoresNullCancellation() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);

        assertThat(service.applyCancellation("CHEONGYAKHOME", null)).isFalse();
        verifyNoInteractions(announcements);
    }

    @Test
    void applyCancellationIgnoresPartialCancellation() {
        // Given: entireNotice=false는 공고 전체 상태를 바꾸지 않음
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/partial-cancellation",
                LocalDate.of(2026, 12, 7),
                Instant.parse("2026-12-07T15:00:00Z"),
                false);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isFalse();
        verifyNoInteractions(announcements);
    }

    @Test
    void applyCancellationIgnoresIncompleteEvidence() {
        // Given: officialUrl·publishedOn·verifiedAt·원천 키 중 하나라도 없으면 V2 근거 미충족
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var withoutUrl = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "  ",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
        var withoutPublishedOn = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/cancellation",
                null,
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
        var withoutVerifiedAt = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                null,
                true);
        var withoutKey = new Cancellation(
                null,
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
        var blankHouseManageNo = new Cancellation(
                new SourceKey("  ", "2026000560"),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
        var blankNoticeNo = new Cancellation(
                new SourceKey("2026000560", ""),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutUrl)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutPublishedOn)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutVerifiedAt)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutKey)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", blankHouseManageNo)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", blankNoticeNo)).isFalse();
        verifyNoInteractions(announcements);
    }

    @Test
    void applyCancellationIgnoresUrlsThatViolateV2Check() {
        // Given: V2는 ^https?://[^[:space:]]+$ 만 허용. 무효 URL은 DB 전에 false
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        Instant verifiedAt = Instant.parse("2026-12-08T15:00:00Z");
        LocalDate publishedOn = LocalDate.of(2026, 12, 8);
        SourceKey key = new SourceKey("2026000560", "2026000560");

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "ftp://example.org/a", publishedOn, verifiedAt, true))).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "https://", publishedOn, verifiedAt, true))).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "https://example.org/bad path", publishedOn, verifiedAt, true))).isFalse();
        verifyNoInteractions(announcements);
    }

    @Test
    void applyCancellationAcceptsHttpsUrlIgnoringCase() {
        // Given: HTTPS:// 대문자도 V2 ~* 와 같이 허용
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);
        var cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "HTTPS://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isTrue();
        assertThat(active.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(active.cancellationEvidence()).containsEntry("officialUrl",
                "HTTPS://example.org/fixtures/cancellation");
    }

    @Test
    void applyCancellationAcceptsPlainHttpUrl() {
        // Given: V2 https? 패턴은 http:// 도 허용
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);
        var cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "http://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isTrue();
        assertThat(active.cancellationEvidence()).containsEntry("officialUrl",
                "http://example.org/fixtures/cancellation");
    }

    @Test
    void applyContinuesAfterCancellationTransactionFailure() {
        // Given: 앞 취소 트랜잭션이 예외여도 뒤 정상 취소는 반영
        var announcements = mock(AnnouncementRepository.class);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of());
        var batches = mock(AnnouncementImportBatchRepository.class);
        var savedEvidence = mock(kr.co.mycheongyak.housing.persistence.AnnouncementImportBatch.class);
        when(savedEvidence.id()).thenReturn(42L);
        when(batches.save(any())).thenReturn(savedEvidence);
        TransactionTemplate tx = executingTransactionTemplate();
        var service = spy(new AnnouncementImportService(
                announcements,
                batches,
                mock(NoticeComplexRepository.class),
                mock(NoticeHousingModelRepository.class),
                mock(NoticeSupplyRepository.class),
                mock(NoticeQuantityRepository.class),
                mock(NoticeScheduleRepository.class),
                tx));
        doThrow(new IllegalStateException("cancellation save failed"))
                .when(service).applyCancellation(eq("CHEONGYAKHOME"),
                        argThat(c -> c != null && c.key() != null && "2026000560".equals(c.key().houseManageNo())));
        doReturn(true)
                .when(service).applyCancellation(eq("CHEONGYAKHOME"),
                        argThat(c -> c != null && c.key() != null && "2026000999".equals(c.key().houseManageNo())));

        var batch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T11:00:00Z"),
                new Evidence(Outcome.COMPLETE, 0, 0, 0, "matchCount",
                        List.of(new PageEvidence(1, 0, true))),
                List.of(),
                List.of(
                        new Cancellation(
                                new SourceKey("2026000560", "2026000560"),
                                "https://example.org/fixtures/cancellation-a",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:00:00Z"),
                                true),
                        new Cancellation(
                                new SourceKey("2026000999", "2026000999"),
                                "https://example.org/fixtures/cancellation-b",
                                LocalDate.of(2026, 12, 8),
                                Instant.parse("2026-12-08T15:01:00Z"),
                                true)));

        // When
        var result = service.applyWithEvidence(batch);

        // Then
        assertThat(result.importBatchId()).isEqualTo(42L);
        assertThat(result.counts().canceled()).isEqualTo(1);
        verify(batches).save(any());
    }

    @Test
    void markMissingIncludesNoticeDateOnScopeBoundaries() {
        // Given: from·to 당일은 포함(isBefore/isAfter만 제외)
        var announcements = mock(AnnouncementRepository.class);
        var onFrom = announcementWithIdentity("2026000560", "2026000560",
                "ACTIVE", 1L, LocalDate.of(2026, 11, 1), "SEOUL");
        var onTo = announcementWithIdentity("2026000561", "2026000561",
                "ACTIVE", 1L, LocalDate.of(2026, 12, 1), "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(onFrom, onTo));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        // When / Then
        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isEqualTo(2);
        assertThat(onFrom.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(onTo.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
    }

    @Test
    void markMissingSkipsNoticeDateOutsideScopeBoundaries() {
        var announcements = mock(AnnouncementRepository.class);
        var beforeFrom = announcementWithIdentity("2026000560", "2026000560",
                "ACTIVE", 1L, LocalDate.of(2026, 10, 31), "SEOUL");
        var afterTo = announcementWithIdentity("2026000561", "2026000561",
                "ACTIVE", 1L, LocalDate.of(2026, 12, 2), "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(beforeFrom, afterTo));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
    }

    @Test
    void markMissingWithEmptyRegionsMarksAnyMatchingDate() {
        // Given: regions 빈 집합이면 지역 필터 없음
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);
        var batch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                new Scope("청약홈-전국", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of()),
                Instant.parse("2026-12-08T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 0, 0, 0, "matchCount",
                        List.of(new PageEvidence(1, 0, true))),
                List.of(),
                List.of());

        assertThat(service.markMissing(batch)).isEqualTo(1);
        assertThat(active.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
    }

    @Test
    void markMissingSkipsNullRegionWhenScopeHasRegions() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L, LocalDate.of(2026, 11, 13), null);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
    }

    @Test
    void markMissingSkipsNoticeSeenAfterBatchObservedAt() {
        // Given: 배치 observedAt이 공고 lastSeenAt보다 이전(지연 COMPLETE)
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        active.markSeen(OffsetDateTime.parse("2026-12-08T10:00:00Z"));
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        var service = newService(announcements);
        var staleBatch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T09:50:00Z"),
                new Evidence(Outcome.COMPLETE, 0, 0, 0, "matchCount",
                        List.of(new PageEvidence(1, 0, true))),
                List.of(),
                List.of());

        // When / Then
        assertThat(service.markMissing(staleBatch)).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(1L);
    }

    @Test
    void applyCancellationReturnsFalseWhenAnnouncementIsAbsent() {
        // Given: 원천 키에 해당하는 공고가 없음
        var announcements = mock(AnnouncementRepository.class);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        var service = newService(announcements);
        var cancellation = officialCancellation();

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isFalse();
        verify(announcements, never()).save(any());
    }

    @Test
    void applyCancellationDoesNotReviseAlreadyCanceledNotice() {
        // Given: 이미 CANCELED_CONFIRMED면 revision·근거를 다시 올리지 않음
        var announcements = mock(AnnouncementRepository.class);
        var canceled = announcement("CANCELED_CONFIRMED", 5L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(canceled));
        var service = newService(announcements);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isFalse();
        verify(announcements, never()).save(any());
        assertThat(canceled.revision()).isEqualTo(5L);
    }

    @Test
    void applyCancellationCancelsActiveNoticeAndStoresEvidence() {
        // Given: ACTIVE 공고 + 공식 전체 취소 근거
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        // When
        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isTrue();

        // Then
        assertThat(active.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(active.revision()).isEqualTo(2L);
        assertThat(active.cancellationEvidence())
                .containsEntry("officialUrl", "https://example.org/fixtures/cancellation")
                .containsEntry("publishedOn", "2026-12-08")
                .containsEntry("verifiedAt", "2026-12-08T15:00:00Z")
                .containsEntry("entireNotice", true);
        @SuppressWarnings("unchecked")
        Map<String, Object> key = (Map<String, Object>) active.cancellationEvidence().get("key");
        assertThat(key).containsEntry("houseManageNo", "2026000560").containsEntry("noticeNo", "2026000560");
        verify(announcements).save(active);
    }

    @Test
    void applyCancellationCancelsMissingNotice() {
        // Given: MISSING_UNCONFIRMED도 공식 전체 취소면 CANCELED로 바뀜
        var announcements = mock(AnnouncementRepository.class);
        var missing = announcement("MISSING_UNCONFIRMED", 2L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(missing));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        // When / Then
        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isTrue();
        assertThat(missing.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(missing.revision()).isEqualTo(3L);
    }

    private static AnnouncementBatch batch(Outcome outcome, List<PageEvidence> pages) {
        return new AnnouncementBatch(
                "CHEONGYAKHOME",
                defaultScope(),
                Instant.parse("2026-12-08T00:00:00Z"),
                new Evidence(outcome, 0, 0, 0, "matchCount", pages),
                List.of(),
                List.of());
    }

    private static Scope defaultScope() {
        return new Scope("청약홈-문래-s06", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울"));
    }

    private static Cancellation officialCancellation() {
        return new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
    }

    private static Notice receivedNotice() {
        return new Notice(
                new SourceKey("2026000560", "2026000560"),
                "해링턴 플레이스 문래",
                "SEOUL",
                LocalDate.of(2026, 11, 13),
                "https://example.org/notice",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                List.of(new Model("01", "084.9409A", new BigDecimal("84.9409"), 1_827_000_000L, 0,
                        Map.of("SUPLY_HSHLDCO", 51))),
                List.of(),
                List.of());
    }

    private static Announcement announcement(String status, long revision) {
        return announcement(status, revision, LocalDate.of(2026, 11, 13), "SEOUL");
    }

    private static Announcement announcement(String status, long revision, LocalDate noticeDate, String region) {
        return announcementWithIdentity("2026000560", "2026000560", status, revision, noticeDate, region);
    }

    private static Announcement announcementWithIdentity(String houseManageNo, String noticeNo,
                                                         String status, long revision,
                                                         LocalDate noticeDate, String region) {
        var notice = new Announcement("CHEONGYAKHOME", houseManageNo, noticeNo);
        notice.applyContent(new Announcement.Content(
                "해링턴 플레이스 문래",
                region,
                noticeDate,
                "https://example.org/notice",
                "서울특별시 영등포구 문래동3가 27-1번지 일원",
                "PRIVATE",
                null,
                "fingerprint",
                List.of()));
        OffsetDateTime at = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        notice.applyState(status, null, revision, at);
        notice.markSeen(at);
        return notice;
    }

    @SuppressWarnings("unchecked")
    private static TransactionTemplate executingTransactionTemplate() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
            TransactionCallback<Object> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        return tx;
    }

    private static AnnouncementImportService newService(AnnouncementRepository announcements) {
        return new AnnouncementImportService(
                announcements,
                mock(AnnouncementImportBatchRepository.class),
                mock(NoticeComplexRepository.class),
                mock(NoticeHousingModelRepository.class),
                mock(NoticeSupplyRepository.class),
                mock(NoticeQuantityRepository.class),
                mock(NoticeScheduleRepository.class),
                mock(TransactionTemplate.class));
    }
}
