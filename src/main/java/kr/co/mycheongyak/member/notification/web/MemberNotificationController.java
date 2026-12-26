package kr.co.mycheongyak.member.notification.web;

import kr.co.mycheongyak.common.integration.DemoMailProfile;
import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.security.AuthenticatedMember;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.web.StrictJsonRequest;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Channel;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Notification;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.NotificationPage;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Setting;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Settings;
import kr.co.mycheongyak.member.notification.application.MemberNotificationService.Type;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** 인증된 회원의 알림 조회·읽음·설정 요청을 검증합니다. */
@RestController
@RequestMapping("/api/v1/notifications")
@Conditional(MemberNotificationController.Available.class)
class MemberNotificationController {
    static final class Available implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var environment = context.getEnvironment();
            return environment.matchesProfiles(ScaffoldingProfiles.DEVELOPMENT)
                    || DemoMailProfile.isActive(environment)
                    && environment.getProperty("my-cheongyak.alerts.api-enabled", Boolean.class, false);
        }
    }

    private final MemberNotificationService notifications;
    private final StrictJsonRequest json;

    MemberNotificationController(MemberNotificationService notifications, StrictJsonRequest json) {
        this.notifications = notifications;
        this.json = json;
    }

    @GetMapping
    NotificationPage listMyNotifications(@AuthenticationPrincipal AuthenticatedMember member,
                                         @RequestParam(defaultValue = "false") String unreadOnly,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size) {
        ApiInput.page(page, size);
        return notifications.list(member.memberId(), ApiInput.queryBoolean(unreadOnly), page, size);
    }

    @PutMapping("/{notificationId}/read")
    Notification markMyNotificationRead(@AuthenticationPrincipal AuthenticatedMember member,
                                        @PathVariable String notificationId) {
        return notifications.markRead(member.memberId(), ApiInput.id(notificationId));
    }

    @GetMapping("/settings")
    Settings getMyNotificationSettings(@AuthenticationPrincipal AuthenticatedMember member) {
        return notifications.settings(member.memberId());
    }

    @PutMapping("/settings")
    Settings replaceMyNotificationSettings(@AuthenticationPrincipal AuthenticatedMember member,
                                           HttpServletRequest request) {
        var body = json.readObject(request);
        ApiInput.allowedKeys(body, "items", "emailVerified");
        var items = body.path("items");
        if (!items.isArray() || items.size() > 12) {
            throw ApiException.invalidRequest();
        }
        var seen = new HashSet<SettingKey>();
        var settings = new ArrayList<Setting>();
        for (var item : items) {
            ApiInput.allowedKeys(item, "type", "channel", "enabled");
            var type = ApiInput.requiredEnum(item.path("type"), Type.class);
            var channel = ApiInput.requiredEnum(item.path("channel"), Channel.class);
            var enabled = item.path("enabled");
            if (!enabled.isBoolean() || !seen.add(new SettingKey(type, channel))) {
                throw ApiException.invalidRequest();
            }
            settings.add(new Setting(type, channel, enabled.asBoolean()));
        }
        return notifications.replaceSettings(member.memberId(), List.copyOf(settings));
    }

    private record SettingKey(Type type, Channel channel) {
    }
}
