package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Channels;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationEmailDeliveryRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSetting;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;

/** 일반 알림의 채널 스냅샷과 최초 이메일 적재를 한 트랜잭션에서 저장합니다. */
@Service
public class NotificationDeliveryStore {
    private final MemberNotificationRepository notifications;
    private final NotificationEmailDeliveryRepository deliveries;
    private final NotificationSettingRepository settings;

    NotificationDeliveryStore(MemberNotificationRepository notifications, NotificationEmailDeliveryRepository deliveries,
                              NotificationSettingRepository settings) {
        this.notifications = notifications;
        this.deliveries = deliveries;
        this.settings = settings;
    }

    public Channels enabledChannels(long memberId, Type type) {
        MemberNotification.Type mapped = MemberNotification.Type.valueOf(type.name());
        var enabled = settings.findByKeyMemberId(memberId).stream()
                .filter(setting -> setting.enabled() && setting.key().type() == mapped)
                .map(setting -> setting.key().channel()).toList();
        return new Channels(enabled.contains(NotificationSetting.Channel.IN_APP), enabled.contains(NotificationSetting.Channel.EMAIL));
    }

    @Transactional
    public Optional<Long> store(long memberId, long announcementId, Type type, String eventKey, Channels channels,
                                OffsetDateTime now) {
        if (type == Type.CORRECTED) {
            throw new IllegalArgumentException("정정 알림은 확정 사건에 귀속되어야 합니다.");
        }
        if (!channels.inApp() && !channels.email()) {
            return Optional.empty();
        }
        var id = notifications.insertIfAbsent(memberId, announcementId, MemberNotification.Type.valueOf(type.name()),
                eventKey, channels.inApp(), false, null, null, now);
        if (channels.email()) {
            id.ifPresent(notificationId -> deliveries.enqueue(notificationId, now));
        }
        return id;
    }

    @Transactional
    public int markScheduleChangedForAnnouncement(long announcementId) {
        return notifications.markScheduleChangedForAnnouncement(announcementId);
    }
}
