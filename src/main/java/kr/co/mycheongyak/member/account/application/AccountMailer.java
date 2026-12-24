package kr.co.mycheongyak.member.account.application;

import kr.co.mycheongyak.common.integration.TransactionalMailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 비밀번호 재설정·이메일 확인·카카오 연결 안내 메일을 만들고 백그라운드에서 보냅니다.
 *
 * <p>발송 실패는 재시도하지 않고 실패로만 기록합니다(사용자가 다시 요청). 로그에는 주소·토큰·예외 메시지를 남기지 않습니다.
 */
@Component
class AccountMailer {
    private static final Logger LOG = LoggerFactory.getLogger(AccountMailer.class);

    private final TransactionalMailSender sender;
    private final TaskExecutor executor;
    private final String origin;

    AccountMailer(TransactionalMailSender sender, @Qualifier("accountMailExecutor") TaskExecutor executor,
                  @Value("${my-cheongyak.origin:}") String origin) {
        this.sender = sender;
        this.executor = executor;
        this.origin = origin;
    }

    /** {@code prepare}는 토큰을 저장하는 트랜잭션을 커밋한 뒤 메일을 돌려줘야 합니다. 빈 값이면 보내지 않습니다. */
    void dispatch(Supplier<Optional<Mail>> prepare) {
        try {
            executor.execute(() -> deliver(prepare));
        } catch (TaskRejectedException ex) {
            LOG.warn("계정 메일 대기열이 가득 차 요청을 버렸습니다.");
        }
    }

    private void deliver(Supplier<Optional<Mail>> prepare) {
        try {
            prepare.get().ifPresent(mail -> {
                var result = sender.send("account-" + UUID.randomUUID(), mail.recipient(), mail.subject(),
                        mail.message());
                if (result instanceof TransactionalMailSender.Failure failure) {
                    LOG.warn("계정 메일 발송 실패: {}", failure);
                }
            });
        } catch (RuntimeException ex) {
            LOG.warn("계정 메일 처리 실패: {}", ex.getClass().getName());
        }
    }

    // 토큰은 URL 조각(#)에 둡니다. 조각은 서버 접속 로그와 Referer에 실리지 않습니다.
    Mail passwordReset(String recipient, String token) {
        return new Mail(recipient, "[마이청약] 비밀번호 재설정",
                "아래 링크에서 새 비밀번호를 설정해 주세요. 링크는 30분 동안 한 번만 쓸 수 있습니다.\n\n"
                        + origin + "/#reset-password/" + token
                        + "\n\n요청하지 않았다면 이 메일을 무시하세요. 비밀번호는 바뀌지 않습니다.");
    }

    Mail emailVerification(String recipient, String token) {
        return new Mail(recipient, "[마이청약] 이메일 확인",
                "아래 링크에서 이메일 주소를 확인해 주세요. 링크는 24시간 동안 한 번만 쓸 수 있습니다.\n\n"
                        + origin + "/#verify-email/" + token
                        + "\n\n요청하지 않았다면 이 메일을 무시하세요.");
    }

    /** 연결 사실을 모르는 계정 주인에게 알리는 보안 안내라 알림 수신 설정과 관계없이 보냅니다. */
    Mail kakaoLinked(String recipient) {
        return new Mail(recipient, "[마이청약] 카카오 계정 연결",
                "회원님의 마이청약 계정에 카카오 계정이 연결됐습니다. 이제 카카오로도 로그인할 수 있습니다.\n\n"
                        + "직접 연결하지 않았다면 바로 비밀번호를 바꾸고 서비스 운영자에게 알려 주세요.");
    }

    record Mail(String recipient, String subject, String message) {
        @Override
        public String toString() {
            return "Mail";
        }
    }
}
