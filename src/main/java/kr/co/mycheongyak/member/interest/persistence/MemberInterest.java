package kr.co.mycheongyak.member.interest.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;

/** 한 회원이 한 공고에 저장한 관심 상태입니다. 상태와 즐겨찾기는 별도 값입니다. */
@Entity
@Table(name = "member_interest")
public class MemberInterest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    private long announcementId;
    @Enumerated(EnumType.STRING)
    private Status status;
    private boolean bookmarked;
    private OffsetDateTime updatedAt;

    protected MemberInterest() {
    }

    public long announcementId() {
        return announcementId;
    }

    public Status status() {
        return status;
    }

    public boolean bookmarked() {
        return bookmarked;
    }

    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    public enum Status {
        INTERESTED, PLANNED, APPLIED, WON, NOT_WON
    }
}
