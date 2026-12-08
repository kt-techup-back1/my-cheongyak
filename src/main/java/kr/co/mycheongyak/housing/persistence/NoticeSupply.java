package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "announcement_supply")
public class NoticeSupply {
    @Id
    private Long id;
    private String type;

    protected NoticeSupply() { }

    public Long id() {
        return id;
    }

    public String type() {
        return type;
    }
}
