package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess;
import kr.co.mycheongyak.member.account.application.MemberAccountAccess.EmailState;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSetting;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;

/** 회원에게 표시된 인앱 알림과 채널별 수신 선택을 관리합니다. */
@Service
@Transactional(readOnly = true)
public class MemberNotificationService {
    private final MemberNotificationRepository repository;
    private final NotificationSettingRepository preferences;
    private final MemberAccountAccess accounts;
    private final Clock clock;

    MemberNotificationService(MemberNotificationRepository repository, NotificationSettingRepository preferences,
                              MemberAccountAccess accounts, Clock clock) {
        this.repository = repository;
        this.preferences = preferences;
        this.accounts = accounts;
        this.clock = clock;
    }

    public long countUnreadNewMatches(long memberId) {
        return repository.countByMemberIdAndTypeAndReadAtIsNull(memberId, MemberNotification.Type.NEW_MATCH);
    }

    public NotificationPage list(long memberId, boolean unreadOnly, int page, int size) {
        var request = PageRequest.of(page, size);
        var result = unreadOnly
                ? repository.findByMemberIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(memberId, request)
                : repository.findByMemberIdOrderByCreatedAtDescIdDesc(memberId, request);
        return new NotificationPage(result.map(MemberNotificationService::notification).getContent(),
                page, size, result.getTotalElements());
    }

    @Transactional
    public Notification markRead(long memberId, long notificationId) {
        if (repository.markRead(memberId, notificationId, OffsetDateTime.now(clock)) == 0) {
            throw ApiException.notificationNotFound();
        }
        return repository.findByIdAndMemberId(notificationId, memberId)
                .map(MemberNotificationService::notification)
                .orElseThrow(ApiException::notificationNotFound);
    }

    private static Notification notification(MemberNotification row) {
        var categories = row.changeCategories();
        return new Notification(row.id().toString(), Long.toString(row.announcementId()),
                Type.valueOf(row.type().name()), row.createdAt(), row.readAt(), row.scheduleChanged(),
                categories == null ? null : categories.stream().map(ChangeCategory::valueOf).toList(),
                row.changeSummary());
    }

    public Settings settings(long memberId) {
        return settings(memberId, accounts.emailState(memberId));
    }

    private Settings settings(long memberId, EmailState email) {
        var items = preferences.findByKeyMemberId(memberId).stream()
                .map(row -> new Setting(Type.valueOf(row.key().type().name()),
                        Channel.valueOf(row.key().channel().name()), row.enabled()))
                .sorted(Comparator.comparing(Setting::type).thenComparing(Setting::channel))
                .toList();
        return new Settings(email == EmailState.VERIFIED, items);
    }

    @Transactional
    public Settings replaceSettings(long memberId, List<Setting> settings) {
        if (settings.isEmpty()) {
            return settings(memberId);
        }
        accounts.lock(memberId);
        var email = accounts.emailState(memberId);
        if (email == EmailState.MISSING && settings.stream()
                .anyMatch(item -> item.channel() == Channel.EMAIL && item.enabled())) {
            throw ApiException.emailNotVerified();
        }
        preferences.saveAll(settings.stream().map(item -> settingRow(memberId, item)).toList());
        return settings(memberId, email);
    }

    private static NotificationSetting settingRow(long memberId, Setting item) {
        var type = MemberNotification.Type.valueOf(item.type().name());
        var channel = NotificationSetting.Channel.valueOf(item.channel().name());
        return new NotificationSetting(new NotificationSetting.Key(memberId, type, channel), item.enabled());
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
