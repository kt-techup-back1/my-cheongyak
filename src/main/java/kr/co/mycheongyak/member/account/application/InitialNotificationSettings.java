package kr.co.mycheongyak.member.account.application;

/** 신규 계정 트랜잭션에서 명시적으로 선택한 채널별 기본값을 기록합니다. */
public interface InitialNotificationSettings {
    void initialize(long memberId, boolean inAppEnabled, boolean emailEnabled);
}
