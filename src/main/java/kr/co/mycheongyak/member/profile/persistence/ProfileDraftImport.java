package kr.co.mycheongyak.member.profile.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.security.MessageDigest;
import java.time.OffsetDateTime;

/** 성공한 이관을 식별하는 기록입니다. 임시 입력이나 쿠키 원문은 복제하지 않습니다. */
@Entity
@Table(name = "profile_draft_import")
public class ProfileDraftImport {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    private String idempotencyKey;
    private byte[] requestHash;
    private OffsetDateTime completedAt;

    protected ProfileDraftImport() {
    }

    public ProfileDraftImport(long memberId, String idempotencyKey, byte[] requestHash, OffsetDateTime completedAt) {
        this.memberId = memberId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash.clone();
        this.completedAt = completedAt;
    }

    /** 재시도한 요청의 정규화된 해시가 최초 완료 기록과 일치하는지 확인합니다. */
    public boolean matchesRequestHash(byte[] hash) {
        return MessageDigest.isEqual(requestHash, hash);
    }
}
