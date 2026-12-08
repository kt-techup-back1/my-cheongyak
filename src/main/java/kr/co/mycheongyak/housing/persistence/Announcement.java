package kr.co.mycheongyak.housing.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "announcement")
public class Announcement {
    @Id
    private Long id;
    private String title;
    private String region;
    private LocalDate noticeDate;
    private String officialUrl;
    private String sourceStatus;
    private long revision;
    private OffsetDateTime updatedAt;
    private OffsetDateTime lastSeenAt;
    private String sourceAddress;
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> cancellationEvidence;
    @JdbcTypeCode(SqlTypes.JSON)
    private List<NoticeMissingField> missingFields;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeComplex> complexes;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeHousingModel> models;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeSupply> supplies;
    @OneToMany
    @JoinColumn(name = "announcement_id", insertable = false, updatable = false)
    @OrderBy("id ASC")
    private List<NoticeSchedule> schedules;

    protected Announcement() { }

    public Long id() {
        return id;
    }

    public String title() {
        return title;
    }

    public String region() {
        return region;
    }

    public LocalDate noticeDate() {
        return noticeDate;
    }

    public String officialUrl() {
        return officialUrl;
    }

    public String sourceStatus() {
        return sourceStatus;
    }

    public long revision() {
        return revision;
    }

    public OffsetDateTime updatedAt() {
        return updatedAt;
    }

    public OffsetDateTime lastSeenAt() {
        return lastSeenAt;
    }

    public String sourceAddress() {
        return sourceAddress;
    }

    public Map<String, Object> cancellationEvidence() {
        return cancellationEvidence;
    }

    public List<NoticeMissingField> missingFields() {
        return missingFields;
    }

    public List<NoticeComplex> complexes() {
        return complexes;
    }

    public List<NoticeHousingModel> models() {
        return models;
    }

    public List<NoticeSupply> supplies() {
        return supplies;
    }

    public List<NoticeSchedule> schedules() {
        return schedules;
    }
}
