package kr.co.mycheongyak.integration.lhpresubscription;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * LH <strong>사전청약</strong> 분양·임대 공고 3종 API를 호출해 원천 응답을 그대로 돌려줍니다.
 *
 * <h2>왜 필요한가</h2>
 * 일반 LH 공고 API만으로는 사전청약 모집 공고·일정·공급이 조회되지 않습니다.
 * 포털에 별도 서비스(경로에 {@code Bfh})가 있어 Client를 나눕니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * HTTP 통신·실패 구분까지만 맡습니다. 값 해석은 {@link LhPresubscriptionMapper},
 * 저장은 housing 도메인입니다. 일반 청약 3종은 {@code integration.lh.LhClient}가 담당합니다.
 *
 * <h2>대상 오퍼레이션</h2>
 * {@code /lhLeaseNoticeBfhInfo1/lhLeaseNoticeBfhInfo1}(목록),
 * {@code /lhLeaseNoticeBfhDtlInfo1/getLeaseNoticeBfhDtlInfo1}(상세),
 * {@code /lhLeaseNoticeBfhSplInfo1/getLeaseNoticeBfhSplInfo1}(공급).
 * base URL은 일반과 동일하게 {@code my-cheongyak.lh.base-url}을 씁니다.
 *
 * <h2>합의 필요 · 주의</h2>
 * MVP(#189) 승인 범위는 일반 LH 3종입니다. 사전청약 수집을 파이프라인에 넣을지·어떤 {@code source}로
 * 저장할지는 담당자와 합의 필요합니다. 서비스 키는 {@code DATA_GO_SERVICE_KEY}로만 받고
 * URL을 로그에 남기지 않습니다. 키가 비어 있어도 앱은 시작되어야 합니다.
 */
@Component
public class LhPresubscriptionClient {
    private static final Logger LOG = LoggerFactory.getLogger(LhPresubscriptionClient.class);
    /** 일반 LH와 같은 호출 한도·지연을 가정한 기본 타임아웃. 운영 값은 합의 후 조정. */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);
    private static final int DEFAULT_MAX_ATTEMPTS = 2;

    private final RestClient http;
    private final String serviceKey;
    private final int maxAttempts;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     * 호스트가 일반 LH와 같아 {@code my-cheongyak.lh.*} 설정을 재사용합니다.
     *
     * @param baseUrl    LH API 기본 주소
     * @param serviceKey 공공데이터포털 인증키
     */
    @Autowired
    public LhPresubscriptionClient(@Value("${my-cheongyak.lh.base-url}") String baseUrl,
                                   @Value("${my-cheongyak.lh.service-key}") String serviceKey) {
        this(baseUrl, serviceKey, DEFAULT_TIMEOUT, DEFAULT_MAX_ATTEMPTS);
    }

    /**
     * 타임아웃·재시도 횟수를 직접 지정할 때 사용합니다. 단위 테스트에서 활용합니다.
     *
     * @param baseUrl     LH API 기본 주소
     * @param serviceKey  공공데이터포털 인증키
     * @param timeout     연결·읽기 타임아웃
     * @param maxAttempts 최대 시도 횟수(1 미만이면 1로 올림)
     */
    LhPresubscriptionClient(String baseUrl, String serviceKey, Duration timeout, int maxAttempts) {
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
