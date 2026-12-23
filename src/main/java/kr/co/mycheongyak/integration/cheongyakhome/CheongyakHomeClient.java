package kr.co.mycheongyak.integration.cheongyakhome;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 청약홈 APT 분양정보 API를 호출해 원천 응답을 그대로 돌려줍니다. 담당: 강영훈(공고 수집).
 *
 * <h2>책임과 하지 않는 일</h2>
 * HTTP 통신·페이지·실패 구분까지만 맡습니다. 값 해석은 {@code CheongyakHomeMapper}, 저장은 housing 도메인이 합니다.
 * 행을 {@code JsonNode}로 두는 이유는 0, 명시적 null, 키 누락이 서로 다른 뜻이기 때문입니다(ERD 2절).
 *
 * <h2>대상 오퍼레이션</h2>
 * {@code ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail}(공고)와 {@code getAPTLttotPblancMdl}(주택형).
 * 요청·응답 필드는 research/data-api-poc의 검증 결과와 공식 명세로 확인합니다.
 *
 * <h2>주의</h2>
 * 서비스 키는 환경변수 {@code DATA_GO_SERVICE_KEY}로만 받습니다. 키가 포함된 URL을 로그·예외 메시지에 남기지 않습니다.
 * 키가 비어 있어도 앱은 시작되어야 합니다(수집을 하지 않는 팀원과 CI를 위해).
 */
@Component
public class CheongyakHomeClient {
    private static final Logger LOG = LoggerFactory.getLogger(CheongyakHomeClient.class);
    private static final String ANNOUNCEMENT_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancDetail";
    private static final String MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getAPTLttotPblancMdl";
    private static final String REMAINING_ANNOUNCEMENT_PATH = "/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancDetail";
    private static final String REMAINING_MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getRemndrLttotPblancMdl";
    private static final String OPTIONAL_ANNOUNCEMENT_PATH = "/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancDetail";
    private static final String OPTIONAL_MODEL_PATH = "/ApplyhomeInfoDetailSvc/v1/getOPTLttotPblancMdl";
    private static final int DEFAULT_PER_PAGE = 100;
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);
    private static final int DEFAULT_MAX_ATTEMPTS = 2;

    private final RestClient http;
    private final String serviceKey;
    private final int maxAttempts;

    /**
     * Spring 이 객체를 만들때 사용하는 생성자 (Spring 용 생성자)
     * - 인자를 제외한 값들은 private static 으로 선언한 상수값을 쓴다.
     * @param baseUrl 청약홈 API 기본 주소
     * @param serviceKey 공공데이터포털 인증키
     */
    @Autowired
    public CheongyakHomeClient(@Value("${my-cheongyak.cheongyakhome.base-url}") String baseUrl,
                               @Value("${my-cheongyak.cheongyakhome.service-key}") String serviceKey) {
        this(baseUrl, serviceKey, DEFAULT_TIMEOUT, DEFAULT_MAX_ATTEMPTS);
    }

    /**
     * Spring 용 생성자가 호출하는 생성자
     * - Timeout, 재시도 횟수를 상수가 아닌 값으로 설정하고 싶을때 사용
     * - 테스트에서 활용할 여지도 있음
     * @param baseUrl 청약홈 API 기본 주소
     * @param serviceKey 공공데이터포털 인증키
     * @param timeout 연결, 읽기 타임아웃
     * @param maxAttempts 최대 시도 횟수, 1 이상만 적용
     */
    CheongyakHomeClient(String baseUrl, String serviceKey, Duration timeout, int maxAttempts) {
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

    /** 모집공고일 범위의 공고 한 페이지를 읽습니다. */
    public RawPage fetchAnnouncements(LocalDate from, LocalDate to, String region, int page) {
        return fetchAnnouncementsAt(ANNOUNCEMENT_PATH, from, to, region, page, DateTimeFormatter.ISO_LOCAL_DATE);
    }

    /** 잔여세대(무순위·불법행위 재공급) 공고 한 페이지를 읽습니다. 지역 조건은 명세상 미지원이라 응답 후 필터링합니다. */
    public RawPage fetchRemainingAnnouncements(LocalDate from, LocalDate to, int page) {
        return fetchAnnouncementsAt(REMAINING_ANNOUNCEMENT_PATH, from, to, null, page,
            DateTimeFormatter.ISO_LOCAL_DATE);
    }

    /** 임의공급 공고 한 페이지를 읽습니다. 공고일 조건 형식은 YYYYMMDD입니다(실호출 확인). */
    public RawPage fetchOptionalAnnouncements(LocalDate from, LocalDate to, int page) {
        return fetchAnnouncementsAt(OPTIONAL_ANNOUNCEMENT_PATH, from, to, null, page,
            DateTimeFormatter.BASIC_ISO_DATE);
    }

    private RawPage fetchAnnouncementsAt(String path, LocalDate from, LocalDate to, String region, int page,
                                         DateTimeFormatter dateFormat) {
        return fetchPage(page, uriBuilder -> {
            uriBuilder.path(path)
                    .queryParam("serviceKey", "{serviceKey}")
                    .queryParam("page", page)
                    .queryParam("perPage", DEFAULT_PER_PAGE);
            if (from != null) {
                uriBuilder.queryParam("cond[RCRIT_PBLANC_DE::GTE]", from.format(dateFormat));
            }
            if (to != null) {
                uriBuilder.queryParam("cond[RCRIT_PBLANC_DE::LTE]", to.format(dateFormat));
            }
            if (region != null && !region.isBlank()) {
                uriBuilder.queryParam("cond[SUBSCRPT_AREA_CODE_NM::EQ]", region);
            }
            return uriBuilder.build(serviceKey);
        });
    }

    /** 공고 하나의 주택형 한 페이지를 읽습니다. */
    public RawPage fetchModels(String houseManageNo, String noticeNo, int page) {
        return fetchModelsAt(MODEL_PATH, houseManageNo, noticeNo, page);
    }

    /** 잔여세대 공고 하나의 주택형 한 페이지를 읽습니다. */
    public RawPage fetchRemainingModels(String houseManageNo, String noticeNo, int page) {
        return fetchModelsAt(REMAINING_MODEL_PATH, houseManageNo, noticeNo, page);
    }

    /** 임의공급 공고 하나의 주택형 한 페이지를 읽습니다. */
    public RawPage fetchOptionalModels(String houseManageNo, String noticeNo, int page) {
        return fetchModelsAt(OPTIONAL_MODEL_PATH, houseManageNo, noticeNo, page);
    }

    private RawPage fetchModelsAt(String path, String houseManageNo, String noticeNo, int page) {
        return fetchPage(page, uriBuilder -> {
            uriBuilder.path(path)
                    .queryParam("serviceKey", "{serviceKey}")
                    .queryParam("page", page)
                    .queryParam("perPage", DEFAULT_PER_PAGE);
            if (houseManageNo != null && !houseManageNo.isBlank()) {
                uriBuilder.queryParam("cond[HOUSE_MANAGE_NO::EQ]", houseManageNo);
            }
            if (noticeNo != null && !noticeNo.isBlank()) {
                uriBuilder.queryParam("cond[PBLANC_NO::EQ]", noticeNo);
            }
            return uriBuilder.build(serviceKey);
        });
    }

    /**
     * 청약함 API 에 페이지 1개를 요청하고, 성공하면 Return, 실패하면 재시도하는 함수
     *
     * @param page
     * @param uriFunction
     * @return
     */
    private RawPage fetchPage(int page, Function<UriBuilder, URI> uriFunction) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode root = http.get()
                        .uri(uriFunction)
                        .retrieve()
                        .body(JsonNode.class);

                RawPage parsed = parsePage(page, root);
                if (parsed.succeeded()) {
                    return parsed;
                }
                LOG.warn("청약홈 응답 형식 확인 실패: page={}, attempt={}", page, attempt);
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                LOG.warn("청약홈 HTTP 오류: page={}, attempt={}, status={}", page, attempt, status);
                if (status >= 400 && status < 500) {
                    // 4xx(인증키 오류 등)는 다시 보내도 같은 결과라 재시도하지 않음.
                    break;
                }
            } catch (Exception e) {
                // 예외 메시지에는 서비스 키가 포함된 URL이 있을 수 있어 클래스 이름만 남김.
                LOG.warn("청약홈 호출 실패: page={}, attempt={}, exception={}",
                        page, attempt, e.getClass().getSimpleName());
            }
        }
        return new RawPage(page, false, null, List.of());
    }

    /** 원천 한 페이지. matchCount는 응답에 없으면 null입니다. */
    public record RawPage(int page, boolean succeeded, Integer matchCount, List<JsonNode> rows) {
        public RawPage {
            rows = List.copyOf(rows);
        }
    }

    private RawPage parsePage(int page, JsonNode root) {
        if (root == null || !root.isObject()) {
            return new RawPage(page, false, null, List.of());
        }

        // data 노드 들어왔나 확인
        JsonNode dataNode = root.get("data");
        if (dataNode == null || !dataNode.isArray()) {
            return new RawPage(page, false, null, List.of());
        }

        // matchCount 노드 잘 들어왔나 확인
        Integer matchCount = null;
        JsonNode matchCountNode = root.get("matchCount");
        if (matchCountNode != null && matchCountNode.isIntegralNumber()) {
            matchCount = matchCountNode.asInt();
        }

        // Node 삽입
        List<JsonNode> rows = new ArrayList<>(dataNode.size());
        for (JsonNode row : dataNode) {
            rows.add(row);
        }
        return new RawPage(page, true, matchCount, rows);
    }
}
