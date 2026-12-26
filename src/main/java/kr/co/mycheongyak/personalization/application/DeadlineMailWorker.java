package kr.co.mycheongyak.personalization.application;

import kr.co.mycheongyak.common.config.SchedulingConfig;
import kr.co.mycheongyak.common.integration.DemoMailProfile;
import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import kr.co.mycheongyak.common.integration.TransactionalMailSender.Failure;
import kr.co.mycheongyak.member.notification.application.NotificationEmailQueue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;

@Service
@Conditional(DemoMailProfile.class)
public class DeadlineMailWorker {
    private final NotificationEmailQueue queue;
    private final DeadlineNotifications deadlines;
    private final TransactionalMailSender sender;
    private final Clock clock;
    private final boolean enabled;

    public DeadlineMailWorker(NotificationEmailQueue queue, DeadlineNotifications deadlines,
                              TransactionalMailSender sender, Clock clock,
                              @Value("${my-cheongyak.notifications.mail.enabled:false}") boolean enabled) {
        this.queue = queue;
        this.deadlines = deadlines;
        this.sender = sender;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(scheduler = SchedulingConfig.NOTIFICATION_SCHEDULER, fixedDelayString = "PT1M")
    public void scheduled() {
        if (enabled) {
            deliver();
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void deliver() {
        for (int i = 0; i < 50; i++) {
            var claim = queue.claimDeadline(deadlines.deferredKey());
            if (claim.isEmpty()) {
                return;
            }
            var prepared = queue.prepareSend(claim.get(), deadlines::render);
            if (prepared.isEmpty()) {
                continue;
            }
            var mail = prepared.get();
            if (!clock.instant().isBefore(mail.sendBefore().toInstant())) {
                return;
            }
            var result = send(mail);
            var delay = claim.get().attempt() == 1 ? Duration.ofMinutes(10) : Duration.ofHours(1);
            if (!queue.finish(claim.get(), result, delay) || result == Failure.RETRYABLE_FAILURE) {
                return;
            }
        }
    }

    private TransactionalMailSender.Result send(NotificationEmailQueue.PreparedMail mail) {
        try {
            var result = sender.send(mail.idempotencyKey(), mail.recipient(), mail.subject(), mail.body());
            return result == null ? Failure.ACCEPTANCE_UNKNOWN : result;
        } catch (RuntimeException ex) {
            // 예외 원문에 개인정보가 있을 수 있고 공급자의 접수 여부도 확정할 수 없다.
            return Failure.ACCEPTANCE_UNKNOWN;
        }
    }
}
