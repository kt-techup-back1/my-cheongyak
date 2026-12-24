package kr.co.mycheongyak.member.notification.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.List;

/** 받은 알림을 읽는 저장 모델입니다. 새 알림 저장은 중복을 허용하지 않는 전용 쿼리를 사용합니다. */
@Entity
@Table(name = "notification")
public class MemberNotification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private long memberId;
    private long announcementId;
    @Enumerated(EnumType.STRING)
    private Type type;
    private String eventKey;
    private String correctionIncidentKey;
    private boolean scheduleChanged;
    private boolean inAppVisible;
    @JdbcTypeCode(SqlTypes.ARRAY)
    private String[] changeCategories;
    private String changeSummary;
    private OffsetDateTime createdAt;
    private OffsetDateTime readAt;

    protected MemberNotification() {
    }

    public Long id() {
        return id;
    }

    public long memberId() {
        return memberId;
    }

    public long announcementId() {
        return announcementId;
    }

    public Type type() {
        return type;
    }

    public String eventKey() {
        return eventKey;
    }

    public boolean inAppVisible() {
        return inAppVisible;
    }

    public boolean scheduleChanged() {
        return scheduleChanged;
    }

    public List<String> changeCategories() {
        return changeCategories == null ? null : List.of(changeCategories);
    }

    public String changeSummary() {
        return changeSummary;
    }

    public OffsetDateTime createdAt() {
        return createdAt;
    }

    public OffsetDateTime readAt() {
        return readAt;
    }

    public enum Type {
        NEW_MATCH, RECEIPT_START, RECEIPT_DEADLINE, WINNER, CORRECTED, CANCELED
    }
}
