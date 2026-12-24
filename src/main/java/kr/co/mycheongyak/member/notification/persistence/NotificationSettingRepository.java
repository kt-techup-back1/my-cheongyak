package kr.co.mycheongyak.member.notification.persistence;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** 수신 여부 설정을 저장합니다. 설정이 빠진 경우 호출자는 발송을 허용하지 않습니다. */
public interface NotificationSettingRepository extends Repository<NotificationSetting, NotificationSetting.Key> {
    Optional<NotificationSetting> findById(NotificationSetting.Key key);

    List<NotificationSetting> findByKeyMemberId(long memberId);

    List<NotificationSetting> saveAll(Iterable<NotificationSetting> settings);

    /**
     * 신규 맞춤 알림을 받을 수 있는 채널이 하나라도 있는 회원을 ID 순으로 읽습니다. 설정 행이 없으면 꺼진 것으로 봅니다.
     * 페이지가 중간에 비지 않도록 회원·프로필·희망 지역 조건을 한 쿼리에서 거릅니다.
     */
    @Query(value = """
            select s.member_id as "memberId",
                   bool_or(s.channel = 'IN_APP') as "inApp",
                   bool_or(s.channel = 'EMAIL') as "email"
            from notification_setting s
            join member m on m.id = s.member_id
            where s.member_id > :afterId and s.type = 'NEW_MATCH' and s.enabled
              and (s.channel = 'IN_APP' or (m.email is not null and m.email_verified_at is not null))
              and exists (select 1 from member_profile p where p.member_id = s.member_id)
              and exists (select 1 from member_preferred_region r where r.member_id = s.member_id)
            group by s.member_id
            order by s.member_id
            limit :limit
            """, nativeQuery = true)
    List<NewMatchTargetRow> findNewMatchTargets(@Param("afterId") long afterId, @Param("limit") int limit);

    interface NewMatchTargetRow {
        long getMemberId();

        boolean getInApp();

        boolean getEmail();
    }
}
