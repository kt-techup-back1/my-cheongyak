package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 로그인과 탈퇴에서 사용하는 회원 저장 모델입니다. 가입 검증과 세션 발급은 application에서 처리합니다. */
@Entity
@Table(name = "member")
public class MemberAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String email;
    private String passwordHash;
    @Enumerated(EnumType.STRING)
    private Role role;
    private OffsetDateTime emailVerifiedAt;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    protected MemberAccount() {
    }

    public MemberAccount(String normalizedEmail, String passwordHash, OffsetDateTime now) {
        this.email = normalizedEmail;
        this.passwordHash = passwordHash;
        role = Role.USER;
        createdAt = now;
        updatedAt = now;
    }

    public void changePasswordHash(String hash, OffsetDateTime now) {
        passwordHash = java.util.Objects.requireNonNull(hash);
        updatedAt = now;
    }

    public void verifyEmail(OffsetDateTime now) {
        if (emailVerifiedAt == null && email != null) {
            emailVerifiedAt = now;
            updatedAt = now;
        }
    }

    public Long id() {
        return id;
    }

    public String email() {
        return email;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public Role role() {
        return role;
    }

    public OffsetDateTime emailVerifiedAt() {
        return emailVerifiedAt;
    }

    public enum Role {
        USER, ADMIN
    }
}
