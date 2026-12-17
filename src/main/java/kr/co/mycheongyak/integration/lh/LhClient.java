package kr.co.mycheongyak.integration.lh;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * LH <strong>일반</strong> 분양·임대 공고 3종 API를 호출해 원천 응답을 그대로 돌려줍니다.
 *
 * <h2>왜 필요한가</h2>
 * 마이홈·청약홈만으로는 주소·세대수·LH 단독 주거 공고가 빠집니다. 일반 LH 3종으로 보강·보완합니다
 * (07 MVP 구현명세 §4, #189).
 *
 * <h2>책임과 하지 않는 일</h2>
 * HTTP 통신·페이지·실패 구분까지만 맡습니다. 값 해석은 {@link LhMapper}, 저장·교차 매칭은 housing 도메인입니다.
 * 사전청약({@code lhLeaseNoticeBfh*})은 {@code integration.lhpresubscription}이 담당합니다.
 *
 * <h2>대상 오퍼레이션</h2>
 * {@code /lhLeaseNoticeInfo1/lhLeaseNoticeInfo1}(목록),
 * {@code /lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1}(상세),
 * {@code /lhLeaseNoticeSplInfo1/…}(공급).
 * base URL은 {@code my-cheongyak.lh.base-url}(기본 {@code https://apis.data.go.kr/B552555}).
 *
 * <h2>주의</h2>
 * 서비스 키는 환경변수 {@code DATA_GO_SERVICE_KEY}로만 받습니다. 키가 포함된 URL을 로그·예외에 남기지 않습니다.
 * 키가 비어 있어도 앱은 시작되어야 합니다. 상세·공급 호출 타임아웃 기본값은 문서 기준 5초입니다.
 */
@Component
public class LhClient {
    private static final Logger LOG = LoggerFactory.getLogger(LhClient.class);
    /** 07 §4 · LH 상세·공급 호출 타임아웃. */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
    private static final int DEFAULT_MAX_ATTEMPTS = 2;

    private final RestClient http;
    private final String serviceKey;
    private final int maxAttempts;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param baseUrl    LH API 기본 주소({@code my-cheongyak.lh.base-url})
     * @param serviceKey 공공데이터포털 인증키({@code my-cheongyak.lh.service-key})
     */
    @Autowired
    public LhClient(@Value("${my-cheongyak.lh.base-url}") String baseUrl,
                    @Value("${my-cheongyak.lh.service-key}") String serviceKey) {
        this(baseUrl, serviceKey, DEFAULT_TIMEOUT, DEFAULT_MAX_ATTEMPTS);
    }

    /**
     * 타임아웃·재시도 횟수를 직접 지정할 때 사용합니다. 단위 테스트에서 RestClient 동작을 좁히기 위함입니다.
     *
     * @param baseUrl     LH API 기본 주소
     * @param serviceKey  공공데이터포털 인증키
     * @param timeout     연결·읽기 타임아웃
     * @param maxAttempts 최대 시도 횟수(1 미만이면 1로 올림)
     */
    LhClient(String baseUrl, String serviceKey, Duration timeout, int maxAttempts) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(timeout);
        requestFactory.setReadTimeout(timeout);
        this.http = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
        this.serviceKey = serviceKey;
        this.maxAttempts = Math.max(1, maxAttempts);
    }
}
