package kr.co.mycheongyak.member.notification.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.notification.persistence.MemberNotificationRepository;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

/** 회원 알림 조회·설정의 구현 시작점입니다. 발송과 사건 판단은 별도 업무 흐름입니다. */
@Service
public class MemberNotificationService {
    private final MemberNotificationRepository repository;

    MemberNotificationService(MemberNotificationRepository repository) {
        this.repository = repository;
    }

    public long countUnreadNewMatches(long memberId) {
        return repository.countByMemberIdAndTypeAndReadAtIsNull(memberId,
                kr.co.mycheongyak.member.notification.persistence.MemberNotification.Type.NEW_MATCH);
    }

    public NotificationPage list(long memberId, boolean unreadOnly, int page, int size) {
        // TODO(심민승, #187): 로그인한 회원의 알림 목록을 돌려줍니다.
        //   - unreadOnly=true면 안 읽은 알림만, 최신 생성 순(같은 시각이면 ID가 큰 것 먼저)으로 정렬합니다.
        //   - #187에는 이 서비스 밖 작업도 있습니다(정정 알림 처리, 이메일 발송 워커, 일정·취소 알림). 이슈 본문을 먼저 확인합니다.
        //   - 일정 알림은 해당일 09:00(KST), 취소·정정은 확인 직후 만들며 같은 사건은 한 번만 만듭니다(07 구현 명세).
        //   - 서버 지연·늦은 수집이어도 접수 시작·마감 알림은 접수 마감 전이면 보내고, 마감 시각이 없으면 KST 마감일 00:00 전까지만 보냅니다. 하루짜리 접수의 시작 알림은 시작일 당일(KST)에만 보냅니다. 시작 알림 문구는 "접수가 진행 중입니다"처럼 씁니다.
        //   - 시작·발표 알림의 사건 키는 schedule:{일정ID}:START|WINNER이며, 늦은 실행에서 시작과 마감이 겹치면 마감 알림만 만듭니다(07 구현 명세).
        //   - 당첨 발표 알림은 발표 예정일 KST 당일에만 보내고, 발표 완료를 단정하지 않고 공식 공고에서 확인하도록 안내합니다.
        //   - 지연·늦은 수집·중복 방지 기준은 ScheduleNotificationAcceptanceTest의 Given·When·Then을 따릅니다.
        throw ApiException.notImplemented();
    }

    public Notification markRead(long memberId, long notificationId) {
        if (!repository.existsByIdAndMemberId(notificationId, memberId)) {
            throw ApiException.notificationNotFound();
        }
        // TODO(심민승, #187): 알림을 읽음으로 표시합니다.
        //   - 회원 ID와 알림 ID를 함께 조건으로 한 번에 갱신합니다. 바뀐 행이 없으면 404입니다.
        //   - 이미 읽은 알림을 다시 읽어도 성공이며, 처음 읽은 시각을 유지합니다.
        throw ApiException.notImplemented();
    }

    public Settings settings(long memberId) {
        // TODO(심민승, #187): 알림 종류·채널(앱/이메일)별 수신 설정과, 가입 이메일의 소유 확인 여부(emailVerified)를 돌려줍니다.
        throw ApiException.notImplemented();
    }

    public Settings replaceSettings(long memberId, List<Setting> settings) {
        // TODO(심민승, #187): 수신 설정을 교체합니다.
        //   - 가입 이메일이 없는 회원이 이메일 알림을 켜면 409(EMAIL_NOT_VERIFIED)입니다.
        //   - 이메일이 있으면 소유 확인 전에도 설정은 저장합니다. 실제 발송만 확인 뒤에 합니다.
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
