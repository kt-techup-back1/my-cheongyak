package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code notice_complex} 테이블의 단지 Entity입니다(읽기 전용). 공고 1건에 단지가 여러 개 있을 수 있습니다.
 * associationStatus의 의미는 {@code AnnouncementDetail.Complex} 설명을 참고하세요.
 */
@Entity
@Table(name = "notice_complex")
public class NoticeComplex {
    @Id
    private Long id;
    private String name;
    private String address;
    private String associationStatus;

    protected NoticeComplex() { }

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
