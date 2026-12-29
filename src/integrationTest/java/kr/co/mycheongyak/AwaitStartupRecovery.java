package kr.co.mycheongyak;

import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.time.Duration;

import static org.awaitility.Awaitility.await;

/**
 * 수동 수집 큐를 쓰는 통합 테스트가 기동 복구 작업이 끝난 뒤에 시작하게 합니다(#351).
 *
 * <p>앱이 뜨면 {@code ManualAnnouncementSyncService}가 별도 스레드에서 {@code QUEUED} 요청을 찾아 시작합니다.
 * 이 작업이 늦어지면 테스트가 방금 등록한 요청을 먼저 가져가 테스트의 실행권 획득이 실패합니다.
 *
 * <p>복구는 {@code announcementSyncExecutor}의 첫 작업이고 테스트보다 먼저(기동 중에) 맡겨지므로,
 * 완료된 작업이 하나라도 있으면 복구가 끝난 것입니다. 큐를 등록하는 {@code @BeforeAll}에는 적용되지 않습니다.
 */
class AwaitStartupRecovery implements BeforeEachCallback {
    @Override
    public void beforeEach(ExtensionContext context) {
        var executor = SpringExtension.getApplicationContext(context)
                .getBean("announcementSyncExecutor", ThreadPoolTaskExecutor.class)
                .getThreadPoolExecutor();
        await("기동 복구 작업 완료").atMost(Duration.ofSeconds(30))
                .until(() -> executor.getCompletedTaskCount() > 0);
    }
}
