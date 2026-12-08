package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

@Entity
@Table(name = "announcement_schedule")
public class NoticeSchedule {
    @Id
    private Long id;
    private Long supplyId;
    private String type;
    private LocalDate startsOn;
    private LocalDate endsOn;
    private String area;

    protected NoticeSchedule() { }

    public Long id() {
        return id;
    }

    public Long supplyId() {
        return supplyId;
    }

    public String type() {
        return type;
    }

    public LocalDate startsOn() {
        return startsOn;
    }

    public LocalDate endsOn() {
        return endsOn;
    }

    public String area() {
        return area;
    }
}
