package kr.co.mycheongyak.member.purge.application;

import io.micrometer.core.instrument.MeterRegistry;
import kr.co.mycheongyak.common.config.SchedulingConfig;
import kr.co.mycheongyak.member.account.application.ExpiredCredentialService;
import kr.co.mycheongyak.member.guest.application.GuestDraftService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

/**
 * 기한이 지난 비회원 입력과 더 쓸 수 없는 인증 자료를 하루 1회 지웁니다(#226).
 *
 * <p>개발자 PC가 공용 DB에 붙은 채 지우지 않도록 {@code my-cheongyak.purge.enabled=true}인 환경에서만 등록됩니다.
 * 앱 시작 직후에도 한 번 실행하므로 서버가 꺼져 있던 동안 밀린 파기를 따라잡습니다. 만료된 행만 지우므로 여러 번 실행해도 안전합니다.
 */
@Component
@ConditionalOnBooleanProperty("my-cheongyak.purge.enabled")
public class ExpiredDataPurgeJob {
    private static final Logger LOG = LoggerFactory.getLogger(ExpiredDataPurgeJob.class);

    private final GuestDraftService drafts;
    private final ExpiredCredentialService credentials;
    private final MeterRegistry meters;

    ExpiredDataPurgeJob(GuestDraftService drafts, ExpiredCredentialService credentials, MeterRegistry meters) {
        this.drafts = drafts;
        this.credentials = credentials;
        this.meters = meters;
    }

    /** 긴 공고 수집에 막히지 않도록 수집과 다른 스케줄러에서 실행합니다. 대상마다 트랜잭션이 다릅니다. */
    @Scheduled(fixedDelay = 24, timeUnit = TimeUnit.HOURS, scheduler = SchedulingConfig.NOTIFICATION_SCHEDULER)
    public void purge() {
        purge("guest_draft", drafts::purgeExpired);
        purge("one_time_token", credentials::purgeOneTimeTokens);
        purge("kakao_transaction", credentials::purgeKakaoTransactions);
    }

    /** 한 대상이 실패해도 나머지를 진행합니다. 예외 메시지에는 행의 값이 섞일 수 있어 종류와 SQLState만 남깁니다. */
    private void purge(String target, IntSupplier deletion) {
        try {
            int deleted = deletion.getAsInt();
            meters.counter("mycheongyak.purge.deleted", "target", target).increment(deleted);
            LOG.info("만료 데이터 파기: 대상={}, 삭제={}건", target, deleted);
        } catch (RuntimeException ex) {
            var cause = NestedExceptionUtils.getMostSpecificCause(ex);
            meters.counter("mycheongyak.purge.failed", "target", target).increment();
            LOG.error("만료 데이터 파기 실패: 대상={}, 원인={}, SQLState={}", target, cause.getClass().getName(),
                    cause instanceof SQLException sql ? sql.getSQLState() : null);
        }
    }
}
