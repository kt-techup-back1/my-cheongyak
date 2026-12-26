package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MemberNotificationServiceTest {
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    private final MemberNotificationRepository rows = mock(MemberNotificationRepository.class);
    private final NotificationSettingRepository settings = mock(NotificationSettingRepository.class);
    private final MemberAccountAccess accounts = mock(MemberAccountAccess.class);
    private final MemberNotificationService service = new MemberNotificationService(rows, settings, accounts, clock);

    @Test
    void mapsConfirmedChangesAndPreservesTotalAcrossPages() {
        var row = mock(MemberNotification.class);
        when(row.id()).thenReturn(9L);
        when(row.announcementId()).thenReturn(1024L);
        when(row.createdAt()).thenReturn(OffsetDateTime.now(clock));
        when(row.type()).thenReturn(MemberNotification.Type.CORRECTED);
        when(row.scheduleChanged()).thenReturn(true);
        when(row.changeCategories()).thenReturn(List.of("SCHEDULE", "PRICE"));
        when(row.changeSummary()).thenReturn("fixture");
        var page = PageRequest.of(1, 1);
        when(rows.findByMemberIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(7, page))
                .thenReturn(new PageImpl<>(List.of(row), page, 3));

        var result = service.list(7, true, 1, 1);
        assertThat(result.totalElements()).isEqualTo(3);
        assertThat(result.items()).containsExactly(new MemberNotificationService.Notification(
                "9", "1024", MemberNotificationService.Type.CORRECTED, OffsetDateTime.now(clock), null, true,
                List.of(MemberNotificationService.ChangeCategory.SCHEDULE,
                        MemberNotificationService.ChangeCategory.PRICE), "fixture"));
    }

    @Test
    void missingAddressRejectsEmailBeforeAnySettingIsWritten() {
        when(accounts.emailState(7)).thenReturn(MemberAccountAccess.EmailState.MISSING);
        var email = new MemberNotificationService.Setting(MemberNotificationService.Type.WINNER,
                MemberNotificationService.Channel.EMAIL, true);
        var error = assertThrows(ApiException.class, () -> service.replaceSettings(7, List.of(email)));
        assertThat(error.error().code()).isEqualTo("EMAIL_NOT_VERIFIED");
        verifyNoInteractions(settings);
    }
}
