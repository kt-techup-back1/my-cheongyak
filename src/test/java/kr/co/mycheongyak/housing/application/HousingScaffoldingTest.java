package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementImportBatchRepository;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplexRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModelRepository;
import kr.co.mycheongyak.housing.persistence.NoticeQuantityRepository;
import kr.co.mycheongyak.housing.persistence.NoticeScheduleRepository;
import kr.co.mycheongyak.housing.persistence.NoticeSupplyRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 뼈대 확인용: 미구현 메서드가 성공을 흉내 내지 않고 501을 던지는지 검사합니다.
 * 메서드를 구현하면 여기의 해당 줄을 지우고, 모두 구현하면 이 파일을 삭제합니다.
 */
class HousingScaffoldingTest {
    @Test
    void queryStubsDoNotFakeResults() {
        var service = new AnnouncementQueryService(mock(AnnouncementRepository.class));
        notImplemented(() -> service.listAnnouncements(null, 0, 20));
        notImplemented(() -> service.requireEligibilitySource(1024, 2050, null));
    }

    @Test
    void importStubsDoNotFakeResults() {
        var service = new AnnouncementImportService(mock(AnnouncementRepository.class),
                mock(AnnouncementImportBatchRepository.class), mock(NoticeComplexRepository.class),
                mock(NoticeHousingModelRepository.class), mock(NoticeSupplyRepository.class),
                mock(NoticeQuantityRepository.class), mock(NoticeScheduleRepository.class),
                mock(TransactionTemplate.class));
        notImplemented(() -> service.apply(null));
        notImplemented(() -> service.upsert("CHEONGYAKHOME", null, null));
        notImplemented(() -> service.markMissing(null));
        notImplemented(() -> service.applyCancellation("CHEONGYAKHOME", null));
    }

    private static void notImplemented(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(501));
    }
}
