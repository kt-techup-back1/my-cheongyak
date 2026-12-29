package kr.co.mycheongyak.housing.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 수집 뒤 단지 좌표 변환 한 번의 상한입니다. 외부 장애가 수집 스레드를 오래 잡지 않게 합니다(#256).
 *
 * @param maxComplexesPerRun     한 번에 조회할 단지 수. 단지마다 외부 호출은 최대 2회입니다
 * @param timeBudget             이 시간이 지나면 새 조회를 시작하지 않습니다
 * @param maxConsecutiveFailures 응답을 받지 못한 조회가 이만큼 이어지면 이번 실행의 조회를 멈춥니다
 * @param retryAfter             위치를 정하지 못한 주소를 다시 조회하기까지의 기간. 주소가 바뀌면 바로 다시 조회합니다
 */
@ConfigurationProperties("my-cheongyak.geocoding")
public record GeocodingSettings(int maxComplexesPerRun, Duration timeBudget, int maxConsecutiveFailures,
                                Duration retryAfter) {
    public GeocodingSettings {
        if (maxComplexesPerRun <= 0 || maxConsecutiveFailures <= 0
                || timeBudget == null || !timeBudget.isPositive()
                || retryAfter == null || !retryAfter.isPositive()) {
            throw new IllegalArgumentException("단지 좌표 변환의 상한을 확인하세요.");
        }
    }
}
