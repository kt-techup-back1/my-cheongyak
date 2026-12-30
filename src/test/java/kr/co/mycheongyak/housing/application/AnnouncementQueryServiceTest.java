package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.persistence.NoticeQuantity;
import kr.co.mycheongyak.housing.persistence.NoticeSupply;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Repository를 Mock으로 바꿔 Service 로직만 확인하는 단위 테스트 예시입니다.
 * <p>Mock 테스트는 DB 없이 빠르게 "없으면 404" 같은 분기를 볼 때 씁니다. SQL·제약·지연 로딩은 확인하지 못하므로
 * {@code FirstIntegrationTest}처럼 실제 PostgreSQL을 띄우는 테스트가 맡습니다.
 */
class AnnouncementQueryServiceTest {
    @Test
    void omittedModelRequiresAtLeastOneLinkAndOnlyConfirmedZerosForThatSupply() {
        var repository = mock(AnnouncementRepository.class);
        var notice = mock(Announcement.class);
        var supply = mock(NoticeSupply.class);
        var first = mock(NoticeHousingModel.class);
        var second = mock(NoticeHousingModel.class);
        when(repository.findById(42L)).thenReturn(Optional.of(notice));
        when(notice.recruitmentType()).thenReturn("MAIN");
        when(notice.housingType()).thenReturn("PRIVATE_APT");
        when(notice.supplies()).thenReturn(List.of(supply));
        when(supply.id()).thenReturn(2L);
        when(supply.type()).thenReturn("NEWBORN");
        when(notice.models()).thenReturn(List.of(first, second));
        var service = new AnnouncementQueryService(repository);
        var other = new NoticeQuantity(42L, 1L, 3L);
        other.apply(1, "CONFIRMED");
        when(first.quantities()).thenReturn(List.of(other));
        assertThat(service.requireEligibilitySource(42, 2, null).supplyQuantity())
                .isEqualTo(EligibilitySource.SupplyQuantity.UNKNOWN);

        var zero = new NoticeQuantity(42L, 1L, 2L);
        zero.apply(0, "CONFIRMED");
        var next = new NoticeQuantity(42L, 2L, 2L);
        when(first.quantities()).thenReturn(List.of(other, zero));
        when(second.quantities()).thenReturn(List.of(next));
        next.apply(0, "CONFIRMED");
        assertThat(service.requireEligibilitySource(42, 2, null).confirmedZeroQuantity()).isTrue();
        next.apply(null, "SOURCE_EMPTY");
        assertThat(service.requireEligibilitySource(42, 2, null).supplyQuantity())
                .isEqualTo(EligibilitySource.SupplyQuantity.UNKNOWN);
        zero.apply(null, "UNVERIFIED_MAPPING");
        assertThat(service.requireEligibilitySource(42, 2, null).supplyQuantity())
                .isEqualTo(EligibilitySource.SupplyQuantity.UNKNOWN);
        next.apply(1, "CONFIRMED");
        assertThat(service.requireEligibilitySource(42, 2, null).supplyQuantity())
                .isEqualTo(EligibilitySource.SupplyQuantity.POSITIVE);
    }

    /** 없는 공고를 조회하면 404 RESOURCE_NOT_FOUND인지 확인합니다. */
    @Test
    void missingRowReturnsPublicNotFoundError() {
        var repository = mock(AnnouncementRepository.class);
        when(repository.findById(42L)).thenReturn(Optional.empty());
        var service = new AnnouncementQueryService(repository);
        assertThatThrownBy(() -> service.getAnnouncement(42L))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> {
                            assertThat(error.status()).isEqualTo(404);
                            assertThat(error.error().code()).isEqualTo("RESOURCE_NOT_FOUND");
                        });
        verify(repository).findById(42L);
    }

    /** 주택형이 자기 단지에만 나오고, 단지 없는 주택형은 미배정 목록에 나오는지 확인합니다. */
    @Test
    void housingModelsBelongOnlyToTheirComplex() {
        // 단지 2개, 주택형 3개(1개는 어느 단지에도 속하지 않음)인 공고입니다.
        var repository = mock(AnnouncementRepository.class);
        var announcement = mock(Announcement.class);
        when(repository.findById(42L)).thenReturn(Optional.of(announcement));

        var complex1 = mock(NoticeComplex.class);
        var complex2 = mock(NoticeComplex.class);

        when(complex1.id()).thenReturn(1L);
        when(complex2.id()).thenReturn(2L);
        when(announcement.complexes()).thenReturn(List.of(complex1, complex2));

        var modelA = mock(NoticeHousingModel.class);
        var modelB = mock(NoticeHousingModel.class);
        var modelC = mock(NoticeHousingModel.class);

        when(modelA.noticeComplexId()).thenReturn(1L);
        when(modelB.noticeComplexId()).thenReturn(2L);
        when(modelC.noticeComplexId()).thenReturn(null);

        when(announcement.models()).thenReturn(List.of(modelA, modelB, modelC));

        when(modelA.id()).thenReturn(101L);
        when(modelB.id()).thenReturn(102L);
        when(modelC.id()).thenReturn(103L);

        when(announcement.id()).thenReturn(42L);
        when(announcement.updatedAt()).thenReturn(OffsetDateTime.parse("2026-01-01T00:00:00Z"));
        when(announcement.lastSeenAt()).thenReturn(OffsetDateTime.parse("2026-01-01T00:00:00Z"));

        var service = new AnnouncementQueryService(repository);
        var result = service.getAnnouncement(42L);

        assertThat(result.complexes().get(0).housingModels())
                .extracting(AnnouncementDetail.HousingModel::id)
                .containsExactly("101");

        assertThat(result.complexes().get(1).housingModels())
                .extracting(AnnouncementDetail.HousingModel::id)
                .containsExactly("102");

        assertThat(result.unassignedHousingModels())
                .extracting(AnnouncementDetail.HousingModel::id)
                .containsExactly("103");


    }

    /** 자격 분석용 조회에서도 없는 공고는 404인지 확인합니다. */
    @Test
    void missingNoticeForEligibilityReturnsPublicNotFoundError() {
        var repository = mock(AnnouncementRepository.class);
        when(repository.findById(1024L)).thenReturn(Optional.empty());
        var service = new AnnouncementQueryService(repository);
        assertThatThrownBy(() -> service.requireEligibilitySource(1024, 2050, null))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.status()).isEqualTo(404);
                    assertThat(error.error().code()).isEqualTo("RESOURCE_NOT_FOUND");
                });
    }

    /** 잘못된 커서·배치 크기는 DB를 조회하기 전에 거부합니다. */
    @Test
    void rejectsInvalidCanceledNoticeCursorOrBatchSize() {
        var repository = mock(AnnouncementRepository.class);
        var service = new AnnouncementQueryService(repository);
        assertThatThrownBy(() -> service.findCanceledAnnouncementIds(-1, 100))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.findCanceledAnnouncementIds(0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.findCanceledAnnouncementIds(0, 201))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(repository);
    }
}
