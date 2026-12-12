package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.Announcement;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeComplex;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Mockito로 Repository를 가짜로 바꿔 Service 로직만 검사하는 단위 테스트의 예시입니다.
 *
 * <h2>Mock vs 실제 PostgreSQL, 언제 무엇을 쓰나요?</h2>
 * <ul>
 *   <li>Mock(이 테스트): DB 없이 밀리초 단위로 실행. "없으면 404" 같은 분기 로직을 확인할 때 적합합니다.
 *       대신 SQL·제약·지연 로딩은 검증하지 못합니다.</li>
 *   <li>Testcontainers(FirstIntegrationTest): 실제 PostgreSQL을 Docker로 띄워 SQL·트랜잭션·JSON 응답까지 확인합니다. 느리지만 현실적입니다.</li>
 * </ul>
 *
 * <p>Given findById(42)가 빈 Optional을 돌려주도록 설정 → When getAnnouncement(42) →
 * Then 공개 오류 코드 RESOURCE_NOT_FOUND, 그리고 {@code verify}로 Repository가 정확히 42로 호출되었는지 확인.
 * 실패했다면 Service가 Optional.empty를 null 반환이나 다른 오류로 바꾸고 있지 않은지 보세요.
 */
class AnnouncementQueryServiceTest {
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

    @Test
    void housingModelsBelongOnlyToTheirComplex() {
        // Given: 단지 2개와 주택형 3개를 가진 공고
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
        // modelC는 단지에 연결되지 않았으므로 null입니다.

        when(announcement.models()).thenReturn(List.of(modelA, modelB, modelC));

        when(modelA.id()).thenReturn(101L);
        when(modelB.id()).thenReturn(102L);
        when(modelC.id()).thenReturn(103L);

        when(announcement.id()).thenReturn(42L);
        when(announcement.updatedAt()).thenReturn(OffsetDateTime.parse("2026-01-01T00:00:00Z"));
        when(announcement.lastSeenAt()).thenReturn(OffsetDateTime.parse("2026-01-01T00:00:00Z"));

        // When: 공고 상세를 조회
        var service = new AnnouncementQueryService(repository);
        var result = service.getAnnouncement(42L);

        // Then: 각 단지와 미배정 목록에 해당 주택형만 포함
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
}
