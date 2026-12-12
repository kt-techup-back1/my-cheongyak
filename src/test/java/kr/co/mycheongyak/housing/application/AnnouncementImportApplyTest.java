package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.AnnouncementBatch;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Evidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Outcome;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.PageEvidence;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * #64 apply 경로의 단위 확인. DB가 필요 없는 분기(취소 입력 501)를 검사함.
 */
class AnnouncementImportApplyTest {
    @Test
    void applyKeeps501WhenCancellationsArePresentUntilCollection3() {
        // Given: #65 전까지 cancellations가 비어 있지 않으면 취소 반영을 할 수 없음.
        //   이슈 #64 완료 기준: 취소 입력을 무시하지 않고 501을 유지함.
        var batches = mock(AnnouncementImportBatchRepository.class);
        var service = new AnnouncementImportService(
                mock(AnnouncementRepository.class),
                batches,
                mock(NoticeComplexRepository.class),
                mock(NoticeHousingModelRepository.class),
                mock(NoticeSupplyRepository.class),
                mock(NoticeQuantityRepository.class),
                mock(NoticeScheduleRepository.class),
                mock(TransactionTemplate.class));
        var cancellation = new Cancellation(
                new SourceKey("2026000560", "2026000560"),
                "https://example.org/fixtures/cancellation",
                LocalDate.of(2026, 12, 8),
                Instant.parse("2026-12-08T15:00:00Z"),
                true);
        var batch = new AnnouncementBatch(
                "CHEONGYAKHOME",
                new Scope("청약홈-문래-s06", LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), Set.of("서울")),
                Instant.parse("2026-12-08T00:00:00Z"),
                new Evidence(Outcome.COMPLETE, 0, 0, 0, "matchCount",
                        List.of(new PageEvidence(1, 0, true))),
                List.of(),
                List.of(cancellation));

        // When / Then: apply가 501을 던지고, 실행 증거도 저장하지 않음.
        assertThatThrownBy(() -> service.apply(batch))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(501));
        verifyNoInteractions(batches);
    }
}
