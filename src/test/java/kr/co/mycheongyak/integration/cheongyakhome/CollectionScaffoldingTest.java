package kr.co.mycheongyak.integration.cheongyakhome;

import java.util.List;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 뼈대 확인용: 미구현 메서드가 성공을 흉내 내지 않고 501을 던지는지 검사합니다.
 * 메서드를 구현하면 여기의 해당 줄을 지우고, 모두 구현하면 이 파일을 삭제합니다.
 */
class CollectionScaffoldingTest {
    @Test
    void collectionStubsDoNotFakeResults() {
        var client = new CheongyakHomeClient("https://example.invalid", "");
        var mapper = new CheongyakHomeMapper();
        var job = new AnnouncementSyncJob(client, mapper, mock(AnnouncementImportService.class));
        notImplemented(() -> client.fetchAnnouncements(null, null, null, 1));
        notImplemented(() -> client.fetchModels("house", "notice", 1));
        notImplemented(() -> mapper.toNotice(null, List.of()));
        notImplemented(() -> job.sync(null, List.of()));
        assertThat(new CheongyakHomeClient.RawPage(1, false, null, List.of()).rows()).isEmpty();
    }

    private static void notImplemented(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.status()).isEqualTo(501));
    }
}
