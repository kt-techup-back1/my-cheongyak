package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.member.account.application.InitialNotificationSettings;
import kr.co.mycheongyak.member.notification.persistence.MemberNotification;
import kr.co.mycheongyak.member.notification.persistence.NotificationSetting;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;

@Service
class NotificationSettingsInitializer implements InitialNotificationSettings {
    private final NotificationSettingRepository settings;

    NotificationSettingsInitializer(NotificationSettingRepository settings) {
        this.settings = settings;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void initialize(long memberId, boolean inAppEnabled, boolean emailEnabled) {
        var rows = new ArrayList<NotificationSetting>();
        for (var type : MemberNotification.Type.values()) {
            rows.add(new NotificationSetting(new NotificationSetting.Key(memberId, type, NotificationSetting.Channel.IN_APP),
                    inAppEnabled));
            rows.add(new NotificationSetting(new NotificationSetting.Key(memberId, type, NotificationSetting.Channel.EMAIL),
                    emailEnabled));
        }
        settings.saveAll(rows);
    }
}
