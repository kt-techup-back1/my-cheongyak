package kr.co.mycheongyak.common.integration;

/** 계정·알림에서 공급자 SDK 없이 트랜잭션 메일 발송을 요청하는 경계입니다. */
public interface TransactionalMailSender {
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
