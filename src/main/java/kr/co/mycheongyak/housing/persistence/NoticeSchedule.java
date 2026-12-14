package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;

/**
 * {@code announcement_schedule} 테이블의 일정 Entity입니다(접수·당첨 발표·계약 등).
 *
 * <ul>
 *   <li>{@code supplyId}: 특정 공급의 일정이면 그 공급 ID, 공통 일정이면 null.</li>
 *   <li>{@code area}: LOCAL(해당지역), PROVINCE(기타 경기 등), OTHER_AREA(기타지역). 지역 구분이 없으면 null.</li>
 *   <li>DB CHECK {@code schedule_dates}: 종료일이 시작일보다 앞설 수 없습니다.</li>
 * </ul>
 */
@Entity
@Table(name = "announcement_schedule")
public class NoticeSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "announcement_id")
    private Long announcementId;
    /** 원천 일정 슬롯 키. 날짜가 정정돼도 같은 키로 찾아 ID를 유지합니다. */
    private String eventKey;
    private Long supplyId;
    private String type;
    private LocalDate startsOn;
    private LocalDate endsOn;
    private String area;

    protected NoticeSchedule() { }

    public NoticeSchedule(Long announcementId, String eventKey) {
        this.announcementId = announcementId;
        this.eventKey = eventKey;
    }

    public void apply(Content content) {
        supplyId = content.supplyId();
        type = content.type();
        startsOn = content.startsOn();
        endsOn = content.endsOn();
        area = content.area();
    }

    /** apply에 넘기는 일정 내용 묶음. */
    public record Content(Long supplyId, String type, LocalDate startsOn, LocalDate endsOn, String area) { }

    public Long announcementId() {
        return announcementId;
    }

    public String eventKey() {
        return eventKey;
    }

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
