package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.housing.application.AnnouncementLineageService;
import kr.co.mycheongyak.housing.application.CorrectionOutbox;
import kr.co.mycheongyak.housing.application.CorrectionOutbox.Claim;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.ConfirmedCorrectionIncident;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore;
import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Result;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.ChangeCategory;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.application.NotificationDeliveryStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/** #187의 재처리 작업에서 사용하는 정정 사건의 수신 후보와 멱등 저장 경계입니다. */
@Service
public class CorrectionNotificationConsumer {
    private final CorrectionOutbox outbox;
    private final AnnouncementLineageService lineage;
    private final MemberInterestService interests;
    private final NotificationDeliveryStore notifications;
    private final CorrectionNotificationStore store;

    CorrectionNotificationConsumer(CorrectionOutbox outbox, AnnouncementLineageService lineage,
                                   MemberInterestService interests, NotificationDeliveryStore notifications,
                                   CorrectionNotificationStore store) {
        this.outbox = outbox;
        this.lineage = lineage;
        this.interests = interests;
        this.notifications = notifications;
        this.store = store;
    }

    /** 재처리 때 대상 집합을 다시 조회합니다. 회원별 쓰기 직전 변경도 재확인합니다. */
    public List<Long> findBookmarkedCandidates(Claim claim) {
        return interests.findBookmarkedMemberIds(lineage.findAncestry(claim.event().announcementId()));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result deliver(Claim claim, long memberId, OffsetDateTime now) {
        var current = outbox.lockClaim(claim);
        if (current.isEmpty()) {
            return Result.NotCreated.STALE_CLAIM;
        }
        var event = current.get();
        var ancestry = lineage.findAncestry(event.announcementId());
        if (interests.findBookmarkedAnnouncementIds(memberId).stream().noneMatch(ancestry::contains)) {
            return Result.NotCreated.NOT_BOOKMARKED;
        }

        // TODO(심민승, #187): 확인된 정정은 분류와 관계없이 알림을 만듭니다.
        //   - 분류가 SCHEDULE·PRICE·SUPPLY_VOLUME·ELIGIBILITY면 항목별 문구를 씁니다.
        //   - 분류가 빈 목록·OTHER뿐·null이면 변경 내용을 추측하지 않고 "공고가 정정됐습니다. 정확한 변경 내용은 공식 공고 원문을 확인해 주세요."로 안내합니다.
        //   - 분류만으로 알림을 건너뛰지 않으며, 알림 대상을 줄이는 판단은 사건을 기록하는 단계(#189)에서 합니다.
        var channels = notifications.enabledChannels(memberId, Type.CORRECTED);
        var incident = Optional.of(new ConfirmedCorrectionIncident(event.evidenceAuthority(), event.evidenceReference()));
        var notice = new CorrectionNotificationStore.Notice(event.announcementId(), event.revision(),
                event.lineageLinked(), event.scheduleChanged(), event.categories() == null ? null :
                event.categories().stream().map(category -> ChangeCategory.valueOf(category.name())).toList(), event.summary());
        return store.storeForChannels(memberId, incident, notice, channels, now);
    }
}
