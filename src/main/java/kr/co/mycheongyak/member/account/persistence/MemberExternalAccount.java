package kr.co.mycheongyak.member.account.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 외부 계정 식별자와 내부 회원의 관계입니다. 외부 인증 토큰은 저장하지 않습니다. */
@Entity
@Table(name = "member_external_account")
public class MemberExternalAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    @Enumerated(EnumType.STRING)
    private Provider provider;
    private String subject;
    private OffsetDateTime linkedAt;

    protected MemberExternalAccount() {
    }

    public long memberId() {
        return memberId;
    }

    public String subject() {
        return subject;
    }

    public enum Provider {
        KAKAO
    }
}
