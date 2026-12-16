package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 브라우저 로그인 한 건의 상태입니다. Refresh 원문은 보관하지 않습니다. */
@Entity
@Table(name = "member_session")
public class MemberSession {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private long memberId;
    @Enumerated(EnumType.STRING)
    private AuthMethod authMethod;
    private byte[] refreshHash;
    private byte[] previousRefreshHash;
    private OffsetDateTime rotatedAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime expiresAt;
    private OffsetDateTime revokedAt;
    @Enumerated(EnumType.STRING)
    private RevokeReason revokeReason;

    protected MemberSession() {
    }

    public MemberSession(long memberId, AuthMethod authMethod, byte[] refreshHash,
                         OffsetDateTime createdAt, OffsetDateTime expiresAt) {
        this.memberId = memberId;
        this.authMethod = authMethod;
        this.refreshHash = refreshHash.clone();
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public UUID id() {
        return id;
    }

    public long memberId() {
        return memberId;
    }

    public AuthMethod authMethod() {
        return authMethod;
    }

    public OffsetDateTime createdAt() {
        return createdAt;
    }

    public OffsetDateTime expiresAt() {
        return expiresAt;
    }

    /** 행 잠금 뒤 받은 해시가 현재 값과 일치하는지 확인합니다. */
    public boolean matchesCurrentRefreshHash(byte[] hash) {
        return java.security.MessageDigest.isEqual(refreshHash, hash);
    }

    public OffsetDateTime rotatedAt() {
        return rotatedAt;
    }

    public OffsetDateTime revokedAt() {
        return revokedAt;
    }

    public enum AuthMethod {
        PASSWORD, KAKAO
    }

    public enum RevokeReason {
        LOGOUT, REUSE_DETECTED, PASSWORD_RESET, WITHDRAWAL
    }
}
