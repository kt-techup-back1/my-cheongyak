package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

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
