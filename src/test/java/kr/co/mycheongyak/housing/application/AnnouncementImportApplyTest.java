package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.CancellationConfirmation;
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
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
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
 * 수집 결과에 따라 기존 공고를 "누락" 또는 "취소 확정"으로 바꾸는 조건의 경계를 확인하는 단위 테스트입니다(#65).
 * COMPLETE는 조회 범위를 끝까지 받은 수집, PARTIAL은 일부만, FAILED는 실패입니다.
 */
class AnnouncementImportApplyTest {
    /** 일부만 받은 수집에서 안 보인다고 누락 처리하지 않는지 확인합니다. */
    @Test
    void markMissingDoesNothingWhenOutcomeIsPartial() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var batch = batch(Outcome.PARTIAL, List.of(new PageEvidence(1, 0, false)));

        assertThat(service.markMissing(batch)).isZero();
        verifyNoInteractions(announcements);
    }

    /** 실패한 수집에서 안 보인다고 누락 처리하지 않는지 확인합니다. */
    @Test
    void markMissingDoesNothingWhenOutcomeIsFailed() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var batch = batch(Outcome.FAILED, List.of(new PageEvidence(1, 0, false)));

        assertThat(service.markMissing(batch)).isZero();
        verifyNoInteractions(announcements);
    }

    /** 이미 누락·취소 상태인 공고는 다시 바꾸지 않는지 확인합니다. */
    @Test
    void markMissingSkipsAlreadyMissingOrCanceledNotices() {
        var announcements = mock(AnnouncementRepository.class);
        var missing = announcement("MISSING_UNCONFIRMED", 2L);
        var canceled = announcement("CANCELED_CONFIRMED", 5L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(missing, canceled));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
        assertThat(missing.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(missing.revision()).isEqualTo(2L);
        assertThat(canceled.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(canceled.revision()).isEqualTo(5L);
    }

    /** 공고일이 없어 조회 기간 안인지 알 수 없는 공고는 누락 처리하지 않는지 확인합니다. */
    @Test
    void markMissingSkipsWhenNoticeDateIsNull() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L, null, "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(1L);
    }

    /** 이번 수집에 들어 있는 공고는 누락이 아닌지 확인합니다. */
    @Test
    void markMissingSkipsNoticeAlreadyPresentInBatch() {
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

        assertThat(service.markMissing(batch)).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
    }

    /** 조회 범위 안의 정상 공고가 전체 수집에서 빠지면 "누락(미확인)"이 되는지 확인합니다. */
    @Test
    void markMissingMarksActiveNoticeInScope() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        int missing = service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))));

        assertThat(missing).isEqualTo(1);
        ArgumentCaptor<Announcement> saved = ArgumentCaptor.forClass(Announcement.class);
        verify(announcements).save(saved.capture());
        assertThat(saved.getValue().sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(saved.getValue().revision()).isEqualTo(2L);
    }

    /** 조회 조건의 "서울"과 DB의 SEOUL을 같은 지역으로 보는지 확인합니다. */
    @Test
    void markMissingMatchesKoreanScopeRegionToStoredSeoul() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L, LocalDate.of(2026, 11, 13), "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isEqualTo(1);
        assertThat(active.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
    }

    /** 취소 정보가 없으면 아무것도 바꾸지 않는지 확인합니다. */
    @Test
    void applyCancellationIgnoresNullCancellation() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);

        assertThat(service.applyCancellation("CHEONGYAKHOME", null)).isFalse();
        verifyNoInteractions(announcements);
    }

    /** 일부 공급만의 취소로 공고 전체를 취소하지 않는지 확인합니다. */
    @Test
    void applyCancellationIgnoresPartialCancellation() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        var cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/partial-cancellation",
                LocalDate.of(2026, 12, 7),
                Instant.parse("2026-12-07T15:00:00Z"),
                false);

        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isFalse();
        verifyNoInteractions(announcements);
    }

    /** 근거 URL·공고일·확인 시각·공고 식별값 중 하나라도 없으면 취소하지 않는지 확인합니다. */
    @Test
    void applyCancellationIgnoresIncompleteEvidence() {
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

        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutUrl)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutPublishedOn)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutVerifiedAt)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", withoutKey)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", blankHouseManageNo)).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME", blankNoticeNo)).isFalse();
        verifyNoInteractions(announcements);
    }

    /** http(s)가 아니거나 형식이 깨진 근거 URL은 DB에 보내기 전에 거르는지 확인합니다. */
    @Test
    void applyCancellationIgnoresUrlsThatViolateV2Check() {
        var announcements = mock(AnnouncementRepository.class);
        var service = newService(announcements);
        Instant verifiedAt = Instant.parse("2026-12-08T15:00:00Z");
        LocalDate publishedOn = LocalDate.of(2026, 12, 8);
        SourceKey key = new SourceKey("2026000560", "2026000560");

        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "ftp://example.org/a", publishedOn, verifiedAt, true))).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "https://", publishedOn, verifiedAt, true))).isFalse();
        assertThat(service.applyCancellation("CHEONGYAKHOME",
                new Cancellation(key, "https://example.org/bad path", publishedOn, verifiedAt, true))).isFalse();
        verifyNoInteractions(announcements);
    }

    /** 대문자 HTTPS:// 근거 URL도 인정하는지 확인합니다. */
    @Test
    void applyCancellationAcceptsHttpsUrlIgnoringCase() {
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

        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isTrue();
        assertThat(active.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(active.cancellationEvidence()).containsEntry("officialUrl",
                "HTTPS://example.org/fixtures/cancellation");
    }

    /** http:// 근거 URL도 인정하는지 확인합니다. */
    @Test
    void applyCancellationAcceptsPlainHttpUrl() {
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

        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isTrue();
        assertThat(active.cancellationEvidence()).containsEntry("officialUrl",
                "http://example.org/fixtures/cancellation");
    }

    /** 앞 공고의 취소 저장이 실패해도 뒤 공고의 취소는 처리하는지 확인합니다. */
    @Test
    void applyContinuesAfterCancellationTransactionFailure() {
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
                tx,
                Clock.systemUTC()));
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

        var result = service.applyWithEvidence(batch);

        assertThat(result.importBatchId()).isEqualTo(42L);
        assertThat(result.counts().canceled()).isEqualTo(1);
        verify(batches).save(any());
    }

    /** 조회 기간의 첫날·마지막 날 공고도 누락 대상인지 확인합니다. */
    @Test
    void markMissingIncludesNoticeDateOnScopeBoundaries() {
        var announcements = mock(AnnouncementRepository.class);
        var onFrom = announcementWithIdentity("2026000560", "2026000560",
                "ACTIVE", 1L, LocalDate.of(2026, 11, 1), "SEOUL");
        var onTo = announcementWithIdentity("2026000561", "2026000561",
                "ACTIVE", 1L, LocalDate.of(2026, 12, 1), "SEOUL");
        when(announcements.findBySource("CHEONGYAKHOME")).thenReturn(List.of(onFrom, onTo));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        assertThat(service.markMissing(batch(Outcome.COMPLETE, List.of(new PageEvidence(1, 0, true))))).isEqualTo(2);
        assertThat(onFrom.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
        assertThat(onTo.sourceStatus()).isEqualTo("MISSING_UNCONFIRMED");
    }

    /** 조회 기간 밖 공고는 누락 처리하지 않는지 확인합니다. */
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

    /** 지역 조건 없이 수집하면 모든 지역 공고가 대상인지 확인합니다. */
    @Test
    void markMissingWithEmptyRegionsMarksAnyMatchingDate() {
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

    /** 지역을 지정한 수집에서 지역 정보 없는 공고는 누락 처리하지 않는지 확인합니다. */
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

    /** 늦게 처리된 옛 배치가 그 뒤에 확인된 공고를 누락 처리하지 않는지 확인합니다. */
    @Test
    void markMissingSkipsNoticeSeenAfterBatchObservedAt() {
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

        assertThat(service.markMissing(staleBatch)).isZero();
        verify(announcements, never()).save(any());
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(1L);
    }

    /** 저장된 적 없는 공고의 취소 정보는 무시하는지 확인합니다. */
    @Test
    void applyCancellationReturnsFalseWhenAnnouncementIsAbsent() {
        var announcements = mock(AnnouncementRepository.class);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        var service = newService(announcements);
        var cancellation = officialCancellation();

        assertThat(service.applyCancellation("CHEONGYAKHOME", cancellation)).isFalse();
        verify(announcements, never()).save(any());
    }

    /** 이미 취소된 공고에 취소가 또 와도 revision이 오르지 않는지 확인합니다. */
    @Test
    void applyCancellationDoesNotReviseAlreadyCanceledNotice() {
        var announcements = mock(AnnouncementRepository.class);
        var canceled = announcement("CANCELED_CONFIRMED", 5L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(canceled));
        var service = newService(announcements);

        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isFalse();
        verify(announcements, never()).save(any());
        assertThat(canceled.revision()).isEqualTo(5L);
    }

    /** 공식 전체 취소 근거가 있으면 취소 확정하고 근거를 저장하는지 확인합니다. */
    @Test
    void applyCancellationCancelsActiveNoticeAndStoresEvidence() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(active));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isTrue();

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

    /** 누락 상태 공고도 공식 전체 취소 근거가 있으면 취소 확정하는지 확인합니다. */
    @Test
    void applyCancellationCancelsMissingNotice() {
        var announcements = mock(AnnouncementRepository.class);
        var missing = announcement("MISSING_UNCONFIRMED", 2L);
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("CHEONGYAKHOME", "2026000560", "2026000560"))
                .thenReturn(Optional.of(missing));
        when(announcements.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = newService(announcements);

        assertThat(service.applyCancellation("CHEONGYAKHOME", officialCancellation())).isTrue();
        assertThat(missing.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(missing.revision()).isEqualTo(3L);
    }

    /** 한국 시간으로 날짜가 바뀐 직후(UTC로는 전날)에는 그날 게시된 취소 공고를 확정하고, 확인 시각을 시계대로 남기는지 확인합니다(#420). */
    @Test
    void confirmCancellationAcceptsNoticePublishedTodayAtKoreanMidnight() {
        Instant koreanMidnight = Instant.parse("2026-12-27T15:00:00Z"); // 한국 시간 2026-12-28 00:00
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findById(10L)).thenReturn(Optional.of(active));
        var service = newService(announcements, executingTransactionTemplate(),
                Clock.fixed(koreanMidnight, ZoneOffset.UTC));

        service.confirmCancellation(7L, 10L, confirmationPublishedOn(LocalDate.of(2026, 12, 28)));

        assertThat(active.sourceStatus()).isEqualTo("CANCELED_CONFIRMED");
        assertThat(active.revision()).isEqualTo(2L);
        assertThat(active.cancellationEvidence()).containsEntry("verifiedAt", "2026-12-27T15:00:00Z");
        verify(announcements).save(active);
    }

    /** 한국 시간으로 날짜가 바뀌기 직전에는 다음 날 게시된 취소 공고를 400으로 거절하고 공고를 바꾸지 않는지 확인합니다(#420). */
    @Test
    void confirmCancellationRejectsNoticePublishedTomorrowJustBeforeKoreanMidnight() {
        var announcements = mock(AnnouncementRepository.class);
        var active = announcement("ACTIVE", 1L);
        when(announcements.findById(10L)).thenReturn(Optional.of(active));
        var service = newService(announcements, executingTransactionTemplate(),
                Clock.fixed(Instant.parse("2026-12-27T14:59:00Z"), ZoneOffset.UTC)); // 한국 시간 2026-12-27 23:59

        var error = catchThrowableOfType(ApiException.class, () -> service.confirmCancellation(
                7L, 10L, confirmationPublishedOn(LocalDate.of(2026, 12, 28))));

        assertThat(error).isNotNull();
        assertThat(error.status()).isEqualTo(400);
        assertThat(active.sourceStatus()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(1L);
        verify(announcements, never()).save(any());
    }

    private static CancellationConfirmation confirmationPublishedOn(LocalDate publishedOn) {
        return new CancellationConfirmation("https://example.org/cancel", publishedOn, true);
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
        return newService(announcements, mock(TransactionTemplate.class), Clock.systemUTC());
    }

    private static AnnouncementImportService newService(AnnouncementRepository announcements,
                                                        TransactionTemplate transaction, Clock clock) {
        return new AnnouncementImportService(
                announcements,
                mock(AnnouncementImportBatchRepository.class),
                mock(NoticeComplexRepository.class),
                mock(NoticeHousingModelRepository.class),
                mock(NoticeSupplyRepository.class),
                mock(NoticeQuantityRepository.class),
                mock(NoticeScheduleRepository.class),
                transaction,
                clock);
    }
}
