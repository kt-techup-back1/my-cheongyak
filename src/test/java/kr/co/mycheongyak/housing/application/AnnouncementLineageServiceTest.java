package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ChangeCategory;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.ConfirmedCorrection;
import kr.co.mycheongyak.housing.application.AnnouncementLineageService.PrimarySource;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementLineageRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * LH 승격과 정정 근거 게시가 거절되는 조건을 확인합니다.
 * 실제 SQL·잠금·트랜잭션 동작은 통합 테스트가 맡고, 여기서는 Service의 판단만 봅니다.
 */
class AnnouncementLineageServiceTest {
    private static final long ID = 10L;
    private static final SourceKey KEY = new SourceKey("house-1", "notice-1");
    private static final ManualImportRun RUN = new ManualImportRun(1L, UUID.randomUUID());

    private final AnnouncementLineageRepository lineage = mock(AnnouncementLineageRepository.class);
    private final AnnouncementRepository announcements = mock(AnnouncementRepository.class);
    private final CorrectionOutbox outbox = mock(CorrectionOutbox.class);
    private final AnnouncementImportService imports = mock(AnnouncementImportService.class);
    private final AnnouncementLineageService service =
            new AnnouncementLineageService(lineage, announcements, outbox, imports);

    @ParameterizedTest
    @CsvSource({
            "APPLYHOME, 청약홈",
            "APPLYHOME, CHEONGYAKHOME",
            "CHEONGYAKHOME, 청약홈",
            "MYHOME, MYHOME",
    })
    void promotionRejectsSourceKeyOwnedByAnotherNotice(PrimarySource source, String alias) {
        var other = notice(ID + 1, "SEOUL", "pan-1");
        stored(alias, other);

        assertConflict(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", source, KEY));

        verify(announcements, never()).promoteLh(ID, "SEOUL", "pan-1", source.persistedName(), "house-1", "notice-1");
    }

    @ParameterizedTest
    @EnumSource(PrimarySource.class)
    void promotionProceedsWhenOnlyTheTargetOwnsTheSourceKey(PrimarySource source) {
        var target = notice(ID, "SEOUL", "pan-1");
        stored(source.persistedName(), target);
        when(announcements.promoteLh(ID, "SEOUL", "pan-1", source.persistedName(), "house-1", "notice-1"))
                .thenReturn(1);

        assertThatCode(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", source, KEY)).doesNotThrowAnyException();

        verify(lineage).lockPromotion(ID);
    }

    @Test
    void repeatedPromotionSucceedsWhenTheTargetAlreadyHoldsTheSameKeys() {
        var target = notice(ID, "SEOUL", "pan-1");
        stored("MYHOME", target);

        assertThatCode(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", PrimarySource.MYHOME, KEY))
                .doesNotThrowAnyException();
    }

    @Test
    void unchangedPromotionIsRejectedWhenNoNoticeHoldsTheSourceKey() {
        assertConflict(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", PrimarySource.MYHOME, KEY));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "BUSAN, pan-1",
            "SEOUL, pan-2",
            "SEOUL, -",
    })
    void unchangedPromotionIsRejectedWhenTheStoredRegionOrPanIdDiffers(String region, String panId) {
        var target = notice(ID, region, panId);
        stored("MYHOME", target);

        assertConflict(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", PrimarySource.MYHOME, KEY));
    }

    /** 별칭 검사 뒤에 다른 거래가 같은 키를 먼저 저장한 경우입니다. */
    @Test
    void unchangedPromotionIsRejectedWhenAnotherNoticeTookTheKeyAfterTheAliasCheck() {
        var other = notice(ID + 1, "SEOUL", "pan-1");
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo("MYHOME", "house-1", "notice-1"))
                .thenReturn(Optional.empty(), Optional.of(other));

        assertConflict(() -> service.promoteConfirmedLh(ID, "SEOUL", "pan-1", PrimarySource.MYHOME, KEY));
    }

    @Test
    void manualPromotionWritesOnlyInsideTheExecutionFenceOfItsSource() {
        runsFencedOperation(ManualImportRun.Stage.APPLYHOME_MAIN, "청약홈");
        when(announcements.promoteLh(ID, "SEOUL", "pan-1", "청약홈", "house-1", "notice-1")).thenReturn(1);

        service.promoteConfirmedLh(RUN, ManualImportRun.Stage.APPLYHOME_MAIN, ID, "SEOUL", "pan-1",
                PrimarySource.APPLYHOME, KEY);

        verify(announcements).promoteLh(ID, "SEOUL", "pan-1", "청약홈", "house-1", "notice-1");
    }

    @Test
    void manualWritesDoNothingWhenTheExecutionFenceRejects() {
        var lost = new IllegalStateException("lost");
        when(imports.withExecution(eq(RUN), eq(ManualImportRun.Stage.MYHOME_MAIN), eq("MYHOME"), any()))
                .thenThrow(lost);

        assertThatThrownBy(() -> service.promoteConfirmedLh(RUN, ManualImportRun.Stage.MYHOME_MAIN, ID, "SEOUL",
                "pan-1", PrimarySource.MYHOME, KEY)).isSameAs(lost);
        assertThatThrownBy(() -> service.publishConfirmedCorrection(RUN, ManualImportRun.Stage.MYHOME_MAIN, "MYHOME",
                correction(2))).isSameAs(lost);

        verifyNoInteractions(lineage, announcements, outbox);
    }

    @Test
    void manualPublishRecordsTheCorrectionForTheSameSource() {
        runsFencedOperation(ManualImportRun.Stage.MYHOME_MAIN, "MYHOME");
        current("MYHOME", 2, null);
        var correction = correction(2);

        service.publishConfirmedCorrection(RUN, ManualImportRun.Stage.MYHOME_MAIN, "MYHOME", correction);

        verify(outbox).record(correction);
    }

    @Test
    void manualPublishRejectsNoticeFromAnotherSource() {
        runsFencedOperation(ManualImportRun.Stage.MYHOME_MAIN, "MYHOME");
        current("LH", 2, null);

        assertConflict(() -> service.publishConfirmedCorrection(RUN, ManualImportRun.Stage.MYHOME_MAIN, "MYHOME",
                correction(2)));

        verifyNoInteractions(outbox);
    }

    @Test
    void publishRecordsTheCurrentRevisionWhateverItsSource() {
        current("LH", 2, null);
        var correction = correction(2);

        service.publishConfirmedCorrection(correction);

        verify(outbox).record(correction);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "1, -",
            "3, -",
            "2, 11",
    })
    void publishRejectsStaleRevisionOrSupersededNotice(long revision, Long supersededBy) {
        current("MYHOME", revision, supersededBy);

        assertConflict(() -> service.publishConfirmedCorrection(correction(2)));

        verifyNoInteractions(outbox);
    }

    @Test
    void publishRejectsMissingNotice() {
        assertThatThrownBy(() -> service.publishConfirmedCorrection(correction(2)))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(404));

        verifyNoInteractions(outbox);
    }

    private void stored(String source, Announcement announcement) {
        when(announcements.findBySourceAndHouseManageNoAndNoticeNo(source, "house-1", "notice-1"))
                .thenReturn(Optional.of(announcement));
    }

    private void current(String source, long revision, Long supersededBy) {
        var announcement = mock(Announcement.class);
        when(announcement.source()).thenReturn(source);
        when(announcement.revision()).thenReturn(revision);
        when(announcement.supersededByAnnouncementId()).thenReturn(supersededBy);
        when(announcements.lockCurrentForCorrection(ID)).thenReturn(Optional.of(announcement));
    }

    private void runsFencedOperation(ManualImportRun.Stage stage, String source) {
        when(imports.withExecution(eq(RUN), eq(stage), eq(source), any()))
                .thenAnswer(call -> call.<Supplier<?>>getArgument(3).get());
    }

    private static Announcement notice(long id, String region, String panId) {
        var announcement = mock(Announcement.class);
        when(announcement.id()).thenReturn(id);
        when(announcement.region()).thenReturn(region);
        when(announcement.lhPanId()).thenReturn(panId);
        return announcement;
    }

    private static ConfirmedCorrection correction(long revision) {
        return new ConfirmedCorrection(ID, revision, false, "LH", "reference-1", true,
                List.of(ChangeCategory.SCHEDULE), "일정 변경");
    }

    private static void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> {
            assertThat(ex.status()).isEqualTo(409);
            assertThat(ex.error().code()).isEqualTo("STATE_CONFLICT");
        });
    }
}
