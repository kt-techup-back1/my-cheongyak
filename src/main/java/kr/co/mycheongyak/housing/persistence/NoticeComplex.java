package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code notice_complex} 테이블의 단지 Entity입니다. 공고 1건에 단지가 여러 개 있을 수 있습니다.
 * associationStatus의 의미는 {@code AnnouncementDetail.Complex} 설명을 참고하세요.
 */
@Entity
@Table(name = "notice_complex")
public class NoticeComplex {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "announcement_id")
    private Long announcementId;
    private String complexKey;
    private String name;
    private String address;
    private String associationStatus;

    protected NoticeComplex() { }

    public NoticeComplex(Long announcementId, String complexKey) {
        this.announcementId = announcementId;
        this.complexKey = complexKey;
    }

    public void apply(String newName, String newAddress, String newAssociationStatus) {
        name = newName;
        address = newAddress;
        associationStatus = newAssociationStatus;
    }

    public Long announcementId() {
        return announcementId;
    }

    public String complexKey() {
        return complexKey;
    }

    public Long id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String address() {
        return address;
    }

    public String associationStatus() {
        return associationStatus;
    }
}
