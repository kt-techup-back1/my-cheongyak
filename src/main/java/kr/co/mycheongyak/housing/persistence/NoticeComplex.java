package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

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
    private BigDecimal latitude;
    private BigDecimal longitude;
    private String coordinateSource;
    private OffsetDateTime coordinateVerifiedAt;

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

    public void recordCoordinates(BigDecimal latitude, BigDecimal longitude, String source, OffsetDateTime verifiedAt) {
        this.latitude = latitude;
        this.longitude = longitude;
        coordinateSource = source;
        coordinateVerifiedAt = verifiedAt;
    }

    public OffsetDateTime coordinateVerifiedAt() {
        return coordinateVerifiedAt;
    }

    public BigDecimal latitude() {
        return latitude;
    }

    public BigDecimal longitude() {
        return longitude;
    }

    public boolean coordinatesVerified() {
        return latitude != null && longitude != null && coordinateSource != null && coordinateVerifiedAt != null;
    }

    /** 공고로 자동 묶은 단지는 카카오 주소 검증으로 확인한 위치만 공개합니다. */
    public boolean hasPublicCoordinates() {
        return coordinatesVerified() && ("VERIFIED".equals(associationStatus)
                || ("NOTICE_GROUP".equals(associationStatus) && "KAKAO_LOCAL".equals(coordinateSource)));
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
