package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 이메일 확인과 비밀번호 재설정에 쓰는 일회성 해시입니다. */
@Entity
@Table(name = "member_one_time_token")
public class MemberOneTimeToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    @Enumerated(EnumType.STRING)
    private Purpose purpose;
    private byte[] tokenHash;
    private OffsetDateTime createdAt;
    private OffsetDateTime expiresAt;
    private OffsetDateTime usedAt;

    protected MemberOneTimeToken() {
    }

    public long memberId() {
        return memberId;
    }

    public enum Purpose {
        PASSWORD_RESET, EMAIL_VERIFICATION
    }
}
