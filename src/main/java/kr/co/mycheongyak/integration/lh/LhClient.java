package kr.co.mycheongyak.integration.lh;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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
 * 응답 행을 {@code JsonNode}로 두는 이유는 {@code "공고문 참조"}·빈 문자열·키 누락을 Mapper에서 구분해야 하기 때문입니다.
 *
 * <h2>대상 오퍼레이션</h2>
 * <ul>
 *   <li>{@code /lhLeaseNoticeInfo1/lhLeaseNoticeInfo1}(목록) · {@link #fetchAnnouncements}</li>
 *   <li>{@code /lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1}(상세) · {@link #fetchDetail}</li>
 *   <li>{@code /lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1}(공급) · {@link #fetchSupply}</li>
 * </ul>
 * 상세·공급은 목록 행의 {@code PAN_ID}·{@code SPL_INF_TP_CD}·{@code CCR_CNNT_SYS_DS_CD}·{@code UPP_AIS_TP_CD}·
 * {@code AIS_TP_CD}를 그대로 넘겨야 합니다({@link NoticeKey}). base URL은 {@code my-cheongyak.lh.base-url}
 * (기본 {@code https://apis.data.go.kr/B552555}). 요청 파라미터는 공공데이터포털 명세(15058530·15057999·15056765)를 따릅니다.
 *
 * <h2>응답 형식과 성공 판정</h2>
 * LH는 HTTP 200이어도 본문으로 실패를 알립니다(07 §5 "HTTP 200 내부 오류"). 본문 어딘가의 {@code SS_CODE}가 {@code Y}일 때만
 * 성공으로 보고, 목록 행은 {@code dsList} 배열에서 읽습니다({@link LhResponses}). 키 오류는 HTTP 403이며 재시도하지 않습니다(외부 API 조사 문서).
 *
 * <h2>주의</h2>
 * 서비스 키는 환경변수 {@code DATA_GO_SERVICE_KEY}로만 받습니다. 키가 포함된 URL을 로그·예외에 남기지 않습니다.
 * 키가 비어 있어도 앱은 시작되어야 합니다. 상세·공급 호출 타임아웃 기본값은 07 §4 기준 5초입니다.
 */
@Component
public class LhClient {
    private static final Logger LOG = LoggerFactory.getLogger(LhClient.class);
    private static final String ANNOUNCEMENT_PATH = "/lhLeaseNoticeInfo1/lhLeaseNoticeInfo1";
    private static final String DETAIL_PATH = "/lhLeaseNoticeDtlInfo1/getLeaseNoticeDtlInfo1";
    private static final String SUPPLY_PATH = "/lhLeaseNoticeSplInfo1/getLeaseNoticeSplInfo1";
    /** PoC 실호출에서 확인한 페이지 크기. 최대값은 명세에 없어 검증된 값을 씁니다. */
    private static final int DEFAULT_PAGE_SIZE = 50;
    /** 명세 예시 {@code 2019.07.23} 형식. */
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy.MM.dd");
    /**
     * 07 §4 · LH 상세·공급 호출 타임아웃.
     */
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

    /**
     * 분양임대공고 목록 한 페이지를 읽습니다.
     *
     * <p>예: 서울 임대주택 1페이지 → {@code fetchAnnouncements(RENTAL_HOUSING, SEOUL, null, null, null, 1)}.
     * 비주거 공고는 여기서 거르지 않습니다. {@code UPP_AIS_TP_CD}가 {@code 05·06·13}인지와
     * {@code 가정어린이집} 제외는 Mapper·수집 단계의 이중 필터가 맡습니다(#189).
     *
     * @param type   공고유형코드. null이면 조건 없이 조회
     * @param region 지역코드. null이면 전국
     * @param status 공고상태. null이면 전체 상태
     * @param from   공고게시일 시작. null이면 조건 없음
     * @param to     공고마감일 끝. null이면 조건 없음
     * @param page   1부터 시작하는 페이지 번호
     * @return 성공 여부·전체 건수({@code ALL_CNT})·원천 행. 실패하면 {@code succeeded=false}와 빈 행
     */
    public RawPage fetchAnnouncements(AnnouncementTypeCode type, RegionCode region, AnnouncementStatus status,
                                      LocalDate from, LocalDate to, int page) {
        Map<String, Object> values = new HashMap<>();
        values.put("serviceKey", serviceKey);
        JsonNode root = fetch("목록", uriBuilder -> {
            uriBuilder.path(ANNOUNCEMENT_PATH)
                .queryParam("ServiceKey", "{serviceKey}")
                .queryParam("PG_SZ", DEFAULT_PAGE_SIZE)
                .queryParam("PAGE", page);
            optional(uriBuilder, values, "UPP_AIS_TP_CD", type == null ? null : type.code());
            optional(uriBuilder, values, "CNP_CD", region == null ? null : region.code());
            optional(uriBuilder, values, "PAN_SS", status == null ? null : status.code());
            optional(uriBuilder, values, "PAN_NT_ST_DT", from == null ? null : from.format(DATE_FORMAT));
            optional(uriBuilder, values, "CLSG_DT", to == null ? null : to.format(DATE_FORMAT));
            return uriBuilder.build(values);
        });
        return toPage(page, root);
    }

    /**
     * 공고 하나의 상세(접수처·단지·일정·첨부)를 읽습니다. 응답은 여러 데이터셋({@code dsSbd}·{@code dsSplScdl}·
     * {@code dsAhflInfo} 등)이 섞여 있어 해석 없이 전체를 돌려줍니다.
     *
     * @param key 목록 행에서 꺼낸 공고 식별 코드
     * @return 성공 시 원천 본문, 실패 시 {@code succeeded=false}
     */
    public RawResponse fetchDetail(NoticeKey key) {
        return new RawResponse(fetch("상세", noticeUri(DETAIL_PATH, "serviceKey", key)));
    }

    /**
     * 공고 하나의 공급정보(주택형·전용면적·세대수 등)를 읽습니다. 데이터셋 해석은 Mapper가 합니다.
     *
     * @param key 목록 행에서 꺼낸 공고 식별 코드
     * @return 성공 시 원천 본문, 실패 시 {@code succeeded=false}
     */
    public RawResponse fetchSupply(NoticeKey key) {
        return new RawResponse(fetch("공급", noticeUri(SUPPLY_PATH, "ServiceKey", key)));
    }

    private Function<UriBuilder, URI> noticeUri(String path, String keyName, NoticeKey key) {
        return uriBuilder -> {
            Map<String, Object> values = new HashMap<>();
            values.put("serviceKey", serviceKey);
            uriBuilder.path(path).queryParam(keyName, "{serviceKey}");
            optional(uriBuilder, values, "SPL_INF_TP_CD", key.supplyInfoTypeCode());
            optional(uriBuilder, values, "CCR_CNNT_SYS_DS_CD", key.customerCenterSystemCode());
            optional(uriBuilder, values, "PAN_ID", key.panId());
            optional(uriBuilder, values, "UPP_AIS_TP_CD", key.upperTypeCode());
            optional(uriBuilder, values, "AIS_TP_CD", key.typeCode());
            return uriBuilder.build(values);
        };
    }

    /** 한글 상태명(예: 공고중)도 키와 같이 템플릿 변수로 넣어 URL 인코딩을 한 번만 하게 합니다. */
    private static void optional(UriBuilder uriBuilder, Map<String, Object> values, String name, String value) {
        if (value != null && !value.isBlank()) {
            uriBuilder.queryParam(name, "{" + name + "}");
            values.put(name, value);
        }
    }

    /**
     * LhClient와 LhPresubscriptionClient가 함께 쓰는 호출+재시도 틀입니다.
     * 한 번 호출하고, 실패하면 {@code maxAttempts}까지 재시도합니다.
     * 4xx(키 오류 403 등)는 다시 보내도 같아서 멈춥니다.
     *
     * @param http         HTTP 클라이언트
     * @param maxAttempts  최대 시도 횟수
     * @param operation    로그에 남길 연산 이름(예: 사전청약 목록 조회)
     * @param uriFunction  요청 URI를 만드는 함수
     * @return 성공 판정을 통과한 본문. 끝내 실패하면 null
     */
    public static JsonNode fetchWithRetry(RestClient http, int maxAttempts, String operation,
                                          Function<UriBuilder, URI> uriFunction) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                JsonNode root = http.get().uri(uriFunction).retrieve().body(JsonNode.class);
                if (LhResponses.isSuccess(root)) {
                    return root;
                }
                LOG.warn("LH {} 응답 성공 코드 확인 실패: attempt={}", operation, attempt);
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                LOG.warn("LH {} HTTP 오류: attempt={}, status={}", operation, attempt, status);
                if (status >= 400 && status < 500) {
                    break;
                }
            } catch (Exception e) {
                // 예외 메시지에는 서비스 키가 포함된 URL이 있을 수 있어 클래스 이름만 남김.
                LOG.warn("LH {} 호출 실패: attempt={}, exception={}", operation, attempt, e.getClass().getSimpleName());
            }
        }
        return null;
    }

    private JsonNode fetch(String operation, Function<UriBuilder, URI> uriFunction) {
        return fetchWithRetry(http, maxAttempts, operation, uriFunction);
    }

    /**
     * 목록 응답을 페이지 결과로 바꿉니다. 일반·사전청약 Client가 같이 씁니다.
     *
     * @param page 요청한 페이지 번호
     * @param root 성공 판정을 통과한 본문. 호출 실패면 null
     * @return 실패면 {@code succeeded=false}와 빈 행
     */
    public static RawPage toPage(int page, JsonNode root) {
        if (root == null) {
            return new RawPage(page, false, null, List.of());
        }
        return new RawPage(page, true, LhResponses.allCount(root), LhResponses.listRows(root));
    }

    /**
     * 목록 한 페이지. {@code allCount}는 응답의 {@code ALL_CNT}이며 없으면 null입니다.
     * 범위를 넘는 페이지는 성공 + 빈 행입니다.
     */
    public record RawPage(int page, boolean succeeded, Integer allCount, List<JsonNode> rows) {
        public RawPage {
            rows = List.copyOf(rows);
        }
    }

    /** 상세·공급 응답. 실패하면 {@code body}가 null입니다. */
    public record RawResponse(JsonNode body) {
        public boolean succeeded() {
            return body != null;
        }
    }

    /**
     * 상세·공급 조회에 필요한 공고 식별 코드입니다. 모두 목록 행의 같은 이름 필드에서 꺼낸 원문입니다.
     *
     * @param panId                    {@code PAN_ID}(필수)
     * @param supplyInfoTypeCode       {@code SPL_INF_TP_CD}(필수)
     * @param customerCenterSystemCode {@code CCR_CNNT_SYS_DS_CD}(필수)
     * @param upperTypeCode            {@code UPP_AIS_TP_CD}(필수)
     * @param typeCode                 {@code AIS_TP_CD}(선택)
     */
    public record NoticeKey(String panId, String supplyInfoTypeCode, String customerCenterSystemCode,
                            String upperTypeCode, String typeCode) {
        public NoticeKey {
            if (isBlank(panId) || isBlank(supplyInfoTypeCode) || isBlank(customerCenterSystemCode)
                || isBlank(upperTypeCode)) {
                throw new IllegalArgumentException("LH 상세·공급 조회에는 PAN_ID와 필수 코드 3개가 필요합니다.");
            }
        }

        private static boolean isBlank(String value) {
            return value == null || value.isBlank();
        }
    }

    /**
     * 분양임대공고조회 요청의 {@code UPP_AIS_TP_CD}(공고유형코드) 값입니다.
     * 쿼리 파라미터로 전달하므로 문자열로 보관합니다.
     */
    public enum AnnouncementTypeCode {
        /** 분양주택. */
        SALE_HOUSING("05"),
        /** 임대주택. */
        RENTAL_HOUSING("06"),
        /** 주거복지. */
        HOUSING_WELFARE("13"),
        /** 신혼희망타운. */
        NEWLYWED_HOPE_TOWN("39");

        private final String code;

        AnnouncementTypeCode(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /**
     * 분양임대공고조회 요청의 {@code CNP_CD}(지역코드) 값입니다.
     * 쿼리 파라미터로 전달하므로 문자열로 보관합니다.
     */
    public enum RegionCode {
        SEOUL("11"),
        GYEONGGI("41");

        private final String code;

        RegionCode(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /**
     * 분양임대공고조회 요청의 {@code PAN_SS}(공고상태코드) 값입니다.
     * API 명세상 한글 상태명을 그대로 전달합니다.
     */
    public enum AnnouncementStatus {
        ANNOUNCING("공고중"),
        OPEN("접수중"),
        CLOSED("접수마감"),
        AMENDED("정정공고중");

        private final String code;

        AnnouncementStatus(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
