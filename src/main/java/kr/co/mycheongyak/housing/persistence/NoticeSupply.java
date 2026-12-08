package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code announcement_supply} 테이블: 공고가 제공하는 공급 방식(GENERAL 일반공급, NEWLYWED 신혼부부 특별공급 등)입니다.
 * DB의 UNIQUE(announcement_id, type)로 한 공고에 같은 공급 유형이 두 번 저장되지 않습니다.
 */
@Entity
@Table(name = "announcement_supply")
public class NoticeSupply {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "announcement_id")
    private Long announcementId;
    private String type;

    protected NoticeSupply() { }

    public NoticeSupply(Long announcementId, String type) {
        this.announcementId = announcementId;
        this.type = type;
    }

    public Long announcementId() {
        return announcementId;
    }

    public Long id() {
        return id;
    }

    public String type() {
        return type;
    }
}
