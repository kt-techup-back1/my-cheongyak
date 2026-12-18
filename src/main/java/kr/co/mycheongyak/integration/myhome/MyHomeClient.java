package kr.co.mycheongyak.integration.myhome;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * 마이홈 공공임대 모집공고 API를 호출해 원천 응답을 그대로 돌려줍니다.
 *
 * <h2>왜 필요한가</h2>
 * 청약홈 APT만으로는 공공·임대 공고가 빠집니다. 마이홈 {@code rsdtRcritNtcList}로 임대 목록을 수집하고,
 * 같은 {@code MYHOME} 파이프라인에서 LH 보강으로 결측을 채웁니다(07 §4, #189).
 *
 * <h2>책임과 하지 않는 일</h2>
 * HTTP 통신·페이지·실패 구분까지만 맡습니다. 값 해석은 {@link MyHomeMapper}, 저장·정정 계보는 housing입니다.
 * LH 호출은 {@code integration.lh.LhClient}가 담당합니다.
 *
 * <h2>대상 오퍼레이션</h2>
 * {@code /rsdtRcritNtcList}. base URL은 {@code my-cheongyak.myhome.base-url}
 * (기본 {@code https://apis.data.go.kr/1613000/HWSPR02}).
 *
 * <h2>주의</h2>
 * 서비스 키는 환경변수 {@code DATA_GO_SERVICE_KEY}로만 받습니다. 키가 포함된 URL을 로그·예외에 남기지 않습니다.
 * 키가 비어 있어도 앱은 시작되어야 합니다. HTTP 200이어도 {@code resultCode}가 정상이 아니면 성공으로 보지 않습니다
 * (07 §5 HTTP 200 내부 오류).
 */
@Component
public class MyHomeClient {
    private static final Logger LOG = LoggerFactory.getLogger(MyHomeClient.class);
    private static final String ANNOUNCEMENT_PATH = "";
    private static final String MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl";

    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
    private static final int DEFAULT_MAX_ATTEMPTS = 2;

    private final RestClient http;
    private final String serviceKey;
    private final int maxAttempts;

    /**
     * Spring이 객체를 만들 때 사용하는 생성자입니다.
     *
     * @param baseUrl    마이홈 API 기본 주소({@code my-cheongyak.myhome.base-url})
     * @param serviceKey 공공데이터포털 인증키({@code my-cheongyak.myhome.service-key})
     */
    @Autowired
    public MyHomeClient(@Value("${my-cheongyak.myhome.base-url}") String baseUrl,
                        @Value("${my-cheongyak.myhome.service-key}") String serviceKey) {
        this(baseUrl, serviceKey, DEFAULT_TIMEOUT, DEFAULT_MAX_ATTEMPTS);
    }

    /**
     * 타임아웃·재시도 횟수를 직접 지정할 때 사용합니다. 단위 테스트에서 RestClient 동작을 좁히기 위함입니다.
     *
     * @param baseUrl     마이홈 API 기본 주소
     * @param serviceKey  공공데이터포털 인증키
     * @param timeout     연결·읽기 타임아웃
     * @param maxAttempts 최대 시도 횟수(1 미만이면 1로 올림)
     */
    private MyHomeClient(String baseUrl, String serviceKey, Duration timeout, int maxAttempts) {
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
