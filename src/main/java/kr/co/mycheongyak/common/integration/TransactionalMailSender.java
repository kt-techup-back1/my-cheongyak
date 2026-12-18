package kr.co.mycheongyak.common.integration;

/** 계정·알림에서 공급자 SDK 없이 트랜잭션 메일 발송을 요청하는 경계입니다. */
public interface TransactionalMailSender {
    // TODO(심민승, #187): 메일 발송 공통 구현을 이 경계 뒤에 만듭니다.
    //   - 실제 발송은 Resend 어댑터, 개발·테스트는 외부 호출이 없는 Fake 빈으로 나눕니다.
    //   - #181(계정 메일)도 같은 구현을 쓰므로 어댑터·Fake 빈만 담은 작은 PR을 먼저 올립니다.
    Result send(String idempotencyKey, String recipient, String subject, String message);

    sealed interface Result permits Accepted, Failure {
    }

    record Accepted(String providerMessageId) implements Result {
        public Accepted {
            if (providerMessageId == null || !providerMessageId.matches("[A-Za-z0-9_-]{1,255}")) {
                throw new IllegalArgumentException("공급자 메시지 ID 형식이 올바르지 않습니다.");
            }
        }
    }

    enum Failure implements Result {
        RETRYABLE_FAILURE, PERMANENT_FAILURE, CONCURRENT_IDEMPOTENT_REQUEST,
        IDEMPOTENCY_PAYLOAD_CONFLICT, ACCEPTANCE_UNKNOWN
    }
}
