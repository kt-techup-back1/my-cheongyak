package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.integration.lh.LhClient;
import kr.co.mycheongyak.integration.lh.LhClient.RawPage;
import kr.co.mycheongyak.integration.lh.LhClient.RawResponse;
import kr.co.mycheongyak.integration.lh.LhResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.function.Function;

/**
 * LH <strong>사전청약</strong> 분양·임대 공고 3종 API를 호출해 원천 응답을 그대로 돌려줍니다.
 *
 * <h2>왜 필요한가</h2>
 * 일반 LH 공고 API만으로는 사전청약 모집 공고·일정·공급이 조회되지 않습니다.
 * 포털에 별도 서비스(경로에 {@code Bfh})가 있어 Client를 나눕니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * HTTP 통신·실패 구분까지만 맡습니다. 값 해석은 {@link LhPresubscriptionMapper},
 * 저장은 housing 도메인입니다. 일반 청약 3종은 {@link LhClient}가 담당합니다.
 * 성공 판정·목록 행 추출은 일반과 같은 {@link LhResponses}를 씁니다.
 *
 * <h2>대상 오퍼레이션</h2>
 * <ul>
 *   <li>{@code /lhLeaseNoticeBfhInfo1/lhLeaseNoticeBfhInfo1}(목록) · {@link #fetchAnnouncements}</li>
 *   <li>{@code /lhLeaseNoticeBfhDtlInfo1/getLeaseNoticeBfhDtlInfo1}(상세) · {@link #fetchDetail}</li>
 *   <li>{@code /lhLeaseNoticeBfhSplInfo1/getLeaseNoticeBfhSplInfo1}(공급) · {@link #fetchSupply}</li>
 * </ul>
 * 목록은 게시 기간({@code PAN_ST_DT}·{@code PAN_ED_DT}, {@code yyyyMMdd})이 필수이고, 상세·공급은 {@code PAN_ID}만 받습니다
 * (공공데이터포털 15124599 명세). base URL은 일반과 동일하게 {@code my-cheongyak.lh.base-url}을 씁니다.
 *
 * <h2>합의 필요 · 주의</h2>
 * MVP(#189) 승인 범위는 일반 LH 3종입니다. 사전청약 수집을 파이프라인에 넣을지·어떤 {@code source}로
 * 저장할지는 담당자와 합의 필요합니다. 응답이 일반 LH와 같은 {@code dsList}·{@code SS_CODE} 구조라는 점은
 * 실호출로 확인하지 않았으므로 담당자와 합의 필요합니다.
 * 서비스 키는 {@code DATA_GO_SERVICE_KEY}로만 받고 URL을 로그에 남기지 않습니다. 키가 비어 있어도 앱은 시작되어야 합니다.
 */
@Component
public class LhPresubscriptionClient {
    private static final Logger LOG = LoggerFactory.getLogger(LhPresubscriptionClient.class);
    private static final String ANNOUNCEMENT_PATH = "/lhLeaseNoticeBfhInfo1/lhLeaseNoticeBfhInfo1";
    private static final String DETAIL_PATH = "/lhLeaseNoticeBfhDtlInfo1/getLeaseNoticeBfhDtlInfo1";
    private static final String SUPPLY_PATH = "/lhLeaseNoticeBfhSplInfo1/getLeaseNoticeBfhSplInfo1";
    /** 일반 LH PoC에서 확인한 페이지 크기를 그대로 씁니다. */
    private static final int DEFAULT_PAGE_SIZE = 50;
    /**
     * 일반 LH와 같은 호출 한도·지연을 가정한 기본 타임아웃. 운영 값은 합의 후 조정.
     */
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

    /**
     * 게시 기간 안의 사전청약 공고 목록 한 페이지를 읽습니다.
     *
     * <p>예: 2026년 12월 공고 1페이지 → {@code fetchAnnouncements(2026-12-01, 2026-12-31, 1)}.
     *
     * @param from 공고게시일 시작(필수)
     * @param to   공고게시일 끝(필수)
     * @param page 1부터 시작하는 페이지 번호
     * @return 성공 여부·전체 건수·원천 행. 실패하면 {@code succeeded=false}와 빈 행
     * @throws NullPointerException {@code from} 또는 {@code to}가 null일 때
     */
    public RawPage fetchAnnouncements(LocalDate from, LocalDate to, int page) {
        String start = Objects.requireNonNull(from, "from").format(DateTimeFormatter.BASIC_ISO_DATE);
        String end = Objects.requireNonNull(to, "to").format(DateTimeFormatter.BASIC_ISO_DATE);
        JsonNode root = fetch("목록", uriBuilder -> uriBuilder.path(ANNOUNCEMENT_PATH)
            .queryParam("serviceKey", "{serviceKey}")
            .queryParam("PG_SZ", DEFAULT_PAGE_SIZE)
            .queryParam("PAGE", page)
            .queryParam("PAN_ST_DT", start)
            .queryParam("PAN_ED_DT", end)
            .build(serviceKey));
        return LhClient.toPage(page, root);
    }

    /**
     * 사전청약 공고 하나의 상세(일정·접수처·첨부)를 읽습니다. 데이터셋 해석은 Mapper가 합니다.
     *
     * @param panId 목록 행의 {@code PAN_ID}
     * @return 성공 시 원천 본문, 실패 시 {@code succeeded=false}
     * @throws IllegalArgumentException {@code panId}가 비어 있을 때
     */
    public RawResponse fetchDetail(String panId) {
        return new RawResponse(fetch("상세", noticeUri(DETAIL_PATH, panId)));
    }

    /**
     * 사전청약 공고 하나의 공급정보(주택형·세대수 등)를 읽습니다. 데이터셋 해석은 Mapper가 합니다.
     *
     * @param panId 목록 행의 {@code PAN_ID}
     * @return 성공 시 원천 본문, 실패 시 {@code succeeded=false}
     * @throws IllegalArgumentException {@code panId}가 비어 있을 때
     */
    public RawResponse fetchSupply(String panId) {
        return new RawResponse(fetch("공급", noticeUri(SUPPLY_PATH, panId)));
    }

    private Function<UriBuilder, URI> noticeUri(String path, String panId) {
        if (panId == null || panId.isBlank()) {
            throw new IllegalArgumentException("LH 사전청약 상세·공급 조회에는 PAN_ID가 필요합니다.");
        }
        return uriBuilder -> uriBuilder.path(path)
            .queryParam("serviceKey", "{serviceKey}")
            .queryParam("PAN_ID", "{panId}")
            .build(serviceKey, panId);
    }

    /**
     * 한 번 호출하고, 실패하면 {@code maxAttempts}까지 재시도합니다. 4xx는 다시 보내도 같아서 멈춥니다.
     *
     * @return 성공 판정을 통과한 본문. 끝내 실패하면 null
     */
    private JsonNode fetch(String operation, Function<UriBuilder, URI> uriFunction) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode root = http.get().uri(uriFunction).retrieve().body(JsonNode.class);
                if (LhResponses.isSuccess(root)) {
                    return root;
                }
                LOG.warn("LH 사전청약 {} 응답 성공 코드 확인 실패: attempt={}", operation, attempt);
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                LOG.warn("LH 사전청약 {} HTTP 오류: attempt={}, status={}", operation, attempt, status);
                if (status >= 400 && status < 500) {
                    break;
                }
            } catch (Exception e) {
                // 예외 메시지에는 서비스 키가 포함된 URL이 있을 수 있어 클래스 이름만 남김.
                LOG.warn("LH 사전청약 {} 호출 실패: attempt={}, exception={}", operation, attempt,
                    e.getClass().getSimpleName());
            }
        }
        return null;
    }
}
