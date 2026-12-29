package kr.co.mycheongyak.personalization.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 추천 검색 한 번이 쓰는 도보 평가의 상한입니다. 외부 호출 비용과 응답 시간을 함께 묶습니다.
 *
 * @param prefilterStraightMeters 이 직선거리보다 먼 시설은 10분 안에 닿지 않는 것으로 봅니다(07 구현명세 §5의 근사 필터)
 * @param maxComplexesPerSearch 시설을 조회할 단지 수
 * @param maxRoutesPerSearch 도보 경로 조회 수(캐시 적중 포함)
 * @param searchTimeBudget 이 시간이 지나면 새 경로 조회를 시작하지 않습니다
 */
@ConfigurationProperties("my-cheongyak.walking")
public record WalkingSearchSettings(int prefilterStraightMeters, int maxComplexesPerSearch, int maxRoutesPerSearch,
                                    Duration searchTimeBudget) {
    public WalkingSearchSettings {
        if (prefilterStraightMeters <= 0 || maxComplexesPerSearch <= 0 || maxRoutesPerSearch <= 0
                || searchTimeBudget == null || !searchTimeBudget.isPositive()) {
            throw new IllegalArgumentException("추천 검색의 도보 평가 상한을 확인하세요.");
        }
    }
}
