package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/** 수신 여부 설정을 저장합니다. 설정이 빠진 경우 호출자는 발송을 허용하지 않습니다. */
public interface NotificationSettingRepository extends Repository<NotificationSetting, NotificationSetting.Key> {
    Optional<NotificationSetting> findById(NotificationSetting.Key key);

    List<NotificationSetting> findByKeyMemberId(long memberId);

    List<NotificationSetting> saveAll(Iterable<NotificationSetting> settings);
}
