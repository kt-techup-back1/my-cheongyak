package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationEmailDeliveryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** 확정된 정정 알림의 저장 경계입니다. 사건 대조와 수신자·채널 선택은 호출자가 맡습니다. */
@Service
public class CorrectionNotificationStore {
    private final MemberNotificationRepository notifications;

    private final NotificationEmailDeliveryRepository deliveries;

    CorrectionNotificationStore(MemberNotificationRepository notifications, NotificationEmailDeliveryRepository deliveries) {
        this.notifications = notifications;
        this.deliveries = deliveries;
    }

    /**
     * 같은 사건의 두 경로는 확정 근거와 최종 대상 공고를 공유합니다.
     * 근거가 없거나 대상 공고가 충돌하면 저장하지 않습니다.
     * 호출자는 최초 삽입에서 반환한 알림 ID로 같은 트랜잭션에서 발송을 예약할 수 있습니다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result store(long memberId, Optional<ConfirmedCorrectionIncident> incident, Notice notice, OffsetDateTime now) {
        return storeForChannels(memberId, incident, notice, new Channels(true, false), now);
    }

    /** 수신자와 발송 자격을 확인한 호출자가 최초 알림 저장과 메일 예약을 함께 처리합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result storeWithEmail(long memberId, Optional<ConfirmedCorrectionIncident> incident, Notice notice,
                                 OffsetDateTime now) {
        return storeForChannels(memberId, incident, notice, new Channels(true, true), now);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Result storeForChannels(long memberId, Optional<ConfirmedCorrectionIncident> incident, Notice notice,
                                   Channels channels, OffsetDateTime now) {
        if (incident.isEmpty()) {
            return Result.NotCreated.HELD_FOR_CONFIRMATION;
        }
        if (!channels.inApp() && !channels.email()) {
            return Result.NotCreated.NO_ENABLED_CHANNEL;
        }
        String incidentKey = incident.get().storageKey();
        String eventKey = CorrectionEventKey.forCorrection(notice.announcementId(), notice.revision(), notice.lineageLinked());
        String[] categories = notice.categories() == null ? null : notice.categories().stream()
                .map(MemberNotificationService.ChangeCategory::name).toArray(String[]::new);
        var inserted = notifications.insertCorrectionIfAbsent(memberId, notice.announcementId(), eventKey, incidentKey,
                channels.inApp(), notice.scheduleChanged(), categories, notice.summary(), now);
        if (inserted.isPresent()) {
            long id = inserted.get();
            if (channels.email()) {
                deliveries.enqueue(id, now);
            }
            return new Result.Created(id);
        }
        var stored = notifications.findByMemberIdAndCorrectionIncidentKey(memberId, incidentKey).orElseThrow();
        if (stored.announcementId() != notice.announcementId()) {
            return Result.NotCreated.TARGET_CONFLICT;
        }
        notifications.enrichCorrection(memberId, incidentKey, notice.announcementId(), notice.lineageLinked(),
                notice.scheduleChanged(), categories, notice.summary());
        return Result.NotCreated.ALREADY_RECORDED;
    }

    public record Channels(boolean inApp, boolean email) {
    }

    public sealed interface Result {
        record Created(long notificationId) implements Result {
        }

        enum NotCreated implements Result {
            HELD_FOR_CONFIRMATION, ALREADY_RECORDED, TARGET_CONFLICT, NO_ENABLED_CHANNEL, STALE_CLAIM, NOT_BOOKMARKED
        }
    }

    public record Notice(long announcementId, long revision, boolean lineageLinked, boolean scheduleChanged,
                         List<MemberNotificationService.ChangeCategory> categories, String summary) {
    }
}
