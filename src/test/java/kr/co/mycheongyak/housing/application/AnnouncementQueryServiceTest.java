package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnnouncementQueryServiceTest {
    @Test
    void missingRowReturnsPublicNotFoundError() {
        var repository = mock(AnnouncementRepository.class);
        when(repository.findById(42L)).thenReturn(Optional.empty());
        var service = new AnnouncementQueryService(repository);
        assertThatThrownBy(() -> service.getAnnouncement(42L))
                .isInstanceOfSatisfying(ApiException.class,
                        error -> org.assertj.core.api.Assertions.assertThat(error.error().code())
                                .isEqualTo("RESOURCE_NOT_FOUND"));
        verify(repository).findById(42L);
    }
}
