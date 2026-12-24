package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class NewMatchNotificationQueryServiceTest {
    private final NotificationSettingRepository settings = mock(NotificationSettingRepository.class);
    private final MemberNotificationRepository notifications = mock(MemberNotificationRepository.class);
    private final NewMatchNotificationQueryService service =
            new NewMatchNotificationQueryService(settings, notifications);

    @Test
    void rejectsInvalidCursorOrBatchSizeBeforeQuerying() {
        assertThatThrownBy(() -> service.findTargets(-1, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.findTargets(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.findTargets(0, 201)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(settings);
    }

    @Test
    void rejectsMemberBatchLargerThanTargetPage() {
        var tooMany = LongStream.rangeClosed(1, 201).boxed().toList();
        assertThatThrownBy(() -> service.findNotifiedMemberIds(List.of(1L), tooMany))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(notifications);
    }
}
