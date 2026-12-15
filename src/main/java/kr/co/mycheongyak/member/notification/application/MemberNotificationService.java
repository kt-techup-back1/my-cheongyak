package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/** 회원 알림 조회·설정의 구현 시작점입니다. 발송과 사건 판단은 별도 업무 흐름입니다. */
@Service
public class MemberNotificationService {
    public NotificationPage list(long memberId, boolean unreadOnly, int page, int size) {
        // TODO: 인증 회원의 알림을 읽음 조건으로 필터링하고 생성 시각·ID 내림차순으로 조회합니다.
        throw ApiException.notImplemented();
    }

    public Notification markRead(long memberId, long notificationId) {
        // TODO: 회원과 알림 ID로 범위를 제한하고 이미 기록한 읽음 시각을 보존합니다. 타 회원 알림은 404입니다.
        throw ApiException.notImplemented();
    }

    public Settings settings(long memberId) {
        // TODO: 수신 유형·채널과 가입 이메일의 소유 확인 결과를 반환합니다.
        throw ApiException.notImplemented();
    }

    public Settings replaceSettings(long memberId, List<Setting> settings) {
        // TODO: 가입 주소가 없으면 EMAIL 활성화를 409로 거부합니다. 주소 소유 확인 전에는 실제 발송을 차단합니다.
        throw ApiException.notImplemented();
    }

    public enum Type {
        NEW_MATCH, RECEIPT_START, RECEIPT_DEADLINE, WINNER, CORRECTED, CANCELED
    }

    public enum ChangeCategory {
        SCHEDULE, PRICE, SUPPLY_VOLUME, ELIGIBILITY, OTHER
    }

    public enum Channel {
        IN_APP, EMAIL
    }

    public record Notification(String id, String announcementId, Type type, OffsetDateTime createdAt,
                               OffsetDateTime readAt, boolean scheduleChanged,
                               List<ChangeCategory> changeCategories, String changeSummary) {
    }

    public record NotificationPage(List<Notification> items, int page, int size, long totalElements) {
    }

    public record Setting(Type type, Channel channel, boolean enabled) {
    }

    public record Settings(boolean emailVerified, List<Setting> items) {
    }
}
