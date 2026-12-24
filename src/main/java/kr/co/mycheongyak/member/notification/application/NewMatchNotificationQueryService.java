package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.member.notification.application.CorrectionNotificationStore.Channels;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import kr.co.mycheongyak.member.notification.persistence.NotificationSettingRepository;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;

/** 신규 맞춤 알림(#187)의 대상 회원과 기존 발송 여부를 읽습니다. 자격 판정과 알림 저장은 호출자가 맡습니다. */
@Service
public class NewMatchNotificationQueryService {
    private static final int MAX_BATCH = 200;

    private final NotificationSettingRepository settings;
    private final MemberNotificationRepository notifications;

    NewMatchNotificationQueryService(NotificationSettingRepository settings, MemberNotificationRepository notifications) {
        this.settings = settings;
        this.notifications = notifications;
    }

    /**
     * {@code NEW_MATCH} 수신을 켜고 저장한 프로필과 희망 지역이 있는 회원을 ID 오름차순으로 읽습니다.
     * {@code channels}는 지금 보낼 수 있는 채널이며, 이메일은 소유 확인까지 마친 경우만 true입니다.
     * 낮은 ID의 회원도 나중에 대상이 되므로 호출자는 실행마다 0에서 시작하고, 마지막 ID를 다음 커서로 씁니다.
     *
     * @param limit 1~200
     */
    public List<Target> findTargets(long afterId, int limit) {
        if (afterId < 0 || limit < 1 || limit > MAX_BATCH) {
            throw new IllegalArgumentException("회원 조회 커서 또는 배치 크기가 올바르지 않습니다.");
        }
        return settings.findNewMatchTargets(afterId, limit).stream()
                .map(row -> new Target(row.getMemberId(), new Channels(row.getInApp(), row.getEmail())))
                .toList();
    }

    /**
     * {@code memberIds} 중 {@code announcementIds}의 신규 맞춤 알림이 이미 저장된 회원을 ID 오름차순으로 돌려줍니다.
     * 정정본은 공고 ID가 새로 생기므로 호출자는 정정 계보({@code findAncestry}) 전체를 넘깁니다.
     * 사건 키, 채널, 메일 발송 결과와 관계없이 알림 행이 있으면 보낸 것으로 봅니다.
     *
     * @param memberIds 최대 200개({@link #findTargets}의 한 페이지)
     */
    public List<Long> findNotifiedMemberIds(Collection<Long> announcementIds, Collection<Long> memberIds) {
        if (memberIds.size() > MAX_BATCH) {
            throw new IllegalArgumentException("회원 배치 크기가 올바르지 않습니다.");
        }
        if (announcementIds.isEmpty() || memberIds.isEmpty()) {
            return List.of();
        }
        return List.copyOf(notifications.findNewMatchNotifiedMemberIds(announcementIds, memberIds));
    }

    /** 신규 맞춤 알림 대상과 그 회원에게 보낼 수 있는 채널입니다. */
    public record Target(long memberId, Channels channels) {
    }
}
