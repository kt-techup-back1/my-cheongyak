package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 카카오 인가 거래에 필요한 해시와 일회성 상태만 보존합니다. */
@Entity
@Table(name = "kakao_login_transaction")
public class KakaoLoginTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private byte[] stateHash;
    private byte[] browserBindingHash;
    @Enumerated(EnumType.STRING)
    private Mode mode;
    private Boolean notifyInApp;
    private Boolean notifyEmail;
    @Enumerated(EnumType.STRING)
    private Status status;
    private OffsetDateTime createdAt;
    private OffsetDateTime expiresAt;
    private OffsetDateTime consumedAt;
    private String kakaoSubject;
    private Long linkMemberId;

    protected KakaoLoginTransaction() {
    }

    public KakaoLoginTransaction(byte[] stateHash, byte[] browserBindingHash, Mode mode,
                                 Boolean notifyInApp, Boolean notifyEmail,
                                 OffsetDateTime createdAt, OffsetDateTime expiresAt) {
        this.stateHash = stateHash.clone();
        this.browserBindingHash = browserBindingHash.clone();
        this.mode = mode;
        this.notifyInApp = notifyInApp;
        this.notifyEmail = notifyEmail;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        status = Status.PENDING;
    }

    public Long id() {
        return id;
    }

    public Mode mode() {
        return mode;
    }

    public Boolean notifyInApp() {
        return notifyInApp;
    }

    public Boolean notifyEmail() {
        return notifyEmail;
    }

    public OffsetDateTime expiresAt() {
        return expiresAt;
    }

    public String kakaoSubject() {
        return kakaoSubject;
    }

    public enum Mode {
        LOGIN, SIGNUP
    }

    public enum Status {
        PENDING, LINK_PENDING, COMPLETED, FAILED
    }
}
