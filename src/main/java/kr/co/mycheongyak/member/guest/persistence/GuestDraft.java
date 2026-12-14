package kr.co.mycheongyak.member.guest.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * {@code guest_draft} 테이블(V1에 이미 있음): 비회원 임시 답변 1건입니다.
 *
 * <ul>
 *   <li>토큰 원문이 아니라 해시만 저장합니다(03 보안 요구사항 2절).</li>
 *   <li>DB CHECK가 {@code expires_at = created_at + 168시간}을 요구합니다.</li>
 *   <li>답변을 교체해도 생성·만료 시각은 바꾸지 않으므로 바꾸는 메서드는 {@link #replaceAnswers} 하나입니다.</li>
 *   <li>answers는 키 생략과 명시적 null의 차이를 보존해야 합니다.</li>
 * </ul>
 */
@Entity
@Table(name = "guest_draft")
public class GuestDraft {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String tokenHash;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> answers;
    private OffsetDateTime createdAt;
    private OffsetDateTime expiresAt;

    protected GuestDraft() { }

    public GuestDraft(String tokenHash, Map<String, Object> answers, OffsetDateTime createdAt,
                      OffsetDateTime expiresAt) {
        this.tokenHash = tokenHash;
        this.answers = answers;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public void replaceAnswers(Map<String, Object> newAnswers) {
        answers = newAnswers;
    }

    public Map<String, Object> answers() {
        return answers;
    }

    public OffsetDateTime expiresAt() {
        return expiresAt;
    }
}
