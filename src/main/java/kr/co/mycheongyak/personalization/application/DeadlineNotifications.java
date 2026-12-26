package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.config.SchedulingConfig;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService.OfficialSchedule;
import kr.co.mycheongyak.member.interest.application.MemberInterestService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import kr.co.mycheongyak.member.notification.application.NotificationDeliveryStore;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.DeliveryDraft;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Eligibility;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Message;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue.Notice;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import kr.co.mycheongyak.common.integration.DemoMailProfile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;

@Service
@Conditional(DemoMailProfile.class)
public class DeadlineNotifications {
    private static final Set<String> RECEIPT = Set.of(
            "RECEIPT", "SPECIAL_RECEIPT", "PRIORITY_1_RECEIPT", "PRIORITY_2_RECEIPT");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final AnnouncementQueryService announcements;
    private final MemberInterestService interests;
    private final NotificationDeliveryStore store;
    private final Clock clock;
    private final String scope;
    private final boolean enabled;

    public DeadlineNotifications(AnnouncementQueryService announcements, MemberInterestService interests,
                                 NotificationDeliveryStore store, Clock clock,
                                 @Value("${my-cheongyak.resend.from:}") String from,
                                 @Value("${my-cheongyak.notifications.schedule.enabled:false}") boolean enabled) {
        this.announcements = announcements;
        this.interests = interests;
        this.store = store;
        this.clock = clock.withZone(SEOUL);
        this.scope = "resend:v1:" + from.strip();
        this.enabled = enabled;
    }

    @Scheduled(scheduler = SchedulingConfig.NOTIFICATION_SCHEDULER, fixedDelayString = "PT5M")
    void scheduled() {
        if (enabled) {
            generate();
        }
    }

    public int generate() {
        var now = ZonedDateTime.now(clock);
        var today = now.toLocalDate();
        var rows = announcements.findOfficialSchedules(today, today.plusDays(3));
        var events = rows.stream().filter(row -> RECEIPT.contains(row.eventType()))
                .map(row -> new Deadline(row.announcementId(), row.endsOn() == null ? row.startsOn() : row.endsOn()))
                .distinct().filter(event -> event.due(now)).toList();
        int created = 0;
        for (int start = 0; start < events.size(); start += 100) {
            for (var event : events.subList(start, Math.min(start + 100, events.size()))) {
                for (long member : interests.findBookmarkedMemberIds(List.of(event.id()))) {
                    var channels = store.enabledChannels(member, Type.RECEIPT_DEADLINE);
                    if (store.store(member, event.id(), Type.RECEIPT_DEADLINE, event.key(now),
                            channels, now.toOffsetDateTime()).isPresent()) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    public DeliveryDraft render(Notice notice) {
        var now = ZonedDateTime.now(clock);
        var current = announcements.findActiveCandidatesByIds(List.of(notice.announcementId()));
        for (var row : current) {
            if (notice.type() != Type.RECEIPT_DEADLINE || !"ACTIVE".equals(row.sourceStatus())
                    || row.announcementId() != notice.announcementId()) {
                continue;
            }
            for (OfficialSchedule schedule : row.schedules()) {
                var event = new Deadline(row.announcementId(),
                        schedule.endsOn() == null ? schedule.startsOn() : schedule.endsOn());
                if (RECEIPT.contains(schedule.eventType()) && event.due(now) && event.matches(notice.eventKey(), now)) {
                    String subject = "접수 마감일 " + event.date();
                    String body = row.title() + "\n" + subject + "\n자세한 내용은 공식 공고에서 확인해 주세요.";
                    return new DeliveryDraft(new Message(scope, subject, body),
                            new Eligibility(true, Set.of(row.announcementId())), event.date().atStartOfDay(SEOUL).toOffsetDateTime());
                }
            }
        }
        return new DeliveryDraft(new Message(scope, "", ""), new Eligibility(false, Set.of()));
    }

    record Deadline(long id, LocalDate date) {
        private static LocalDate dueThrough(ZonedDateTime now) {
            return now.toLocalTime().isBefore(LocalTime.of(9, 0)) ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        }

        boolean due(ZonedDateTime now) {
            return date.isAfter(now.toLocalDate()) && !date.minusDays(3).isAfter(dueThrough(now));
        }

        // D-2 지연 실행은 D-3 키를 유지하고 D-1 오전 9시부터는 D-1만 생성한다.
        String key(ZonedDateTime now) {
            return date.minusDays(1).equals(dueThrough(now)) ? "deadline:" + date + ":D1" : d3Key(date);
        }

        // D-3은 D-1이 실제 저장되었는지 큐에서 확인하기 전까지 유효하다.
        boolean matches(String eventKey, ZonedDateTime now) {
            return d3Key(date).equals(eventKey) || key(now).equals(eventKey);
        }

        private static String d3Key(LocalDate date) {
            return "deadline:" + date + ":D3";
        }
    }
}
