package kr.co.mycheongyak.member.notification.persistence;

import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** 회원이 고른 알림 유형·채널별 수신 여부입니다. */
@Entity
@Table(name = "notification_setting")
public class NotificationSetting {
    @EmbeddedId
    private Key key;
    private boolean enabled;

    protected NotificationSetting() {
    }

    public NotificationSetting(Key key, boolean enabled) {
        this.key = key;
        this.enabled = enabled;
    }

    public Key key() {
        return key;
    }

    public boolean enabled() {
        return enabled;
    }

    @Embeddable
    public record Key(long memberId, @Enumerated(EnumType.STRING) MemberNotification.Type type,
                      @Enumerated(EnumType.STRING) Channel channel) {
    }

    public enum Channel {
        IN_APP, EMAIL
    }
}
