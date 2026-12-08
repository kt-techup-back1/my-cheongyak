package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import org.junit.jupiter.api.Test;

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
                        error -> assertThat(error.error().code()).isEqualTo("RESOURCE_NOT_FOUND"));
        verify(repository).findById(42L);
    }

    @Test
    void queryStubsDoNotFakeResults() {
        var service = new AnnouncementQueryService(mock(AnnouncementRepository.class));
        assertThatThrownBy(() -> service.listAnnouncements(null, 0, 20))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(501));
        assertThatThrownBy(() -> service.requireEligibilitySource(1024, 2050, null))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(501));
    }
}
