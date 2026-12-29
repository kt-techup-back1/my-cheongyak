package kr.co.mycheongyak.integration.kakao;

import kr.co.mycheongyak.common.integration.AddressGeocoder;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Located;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unavailable;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unresolved;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 카카오 로컬 주소·키워드 검색으로 공고 주소를 검증한 좌표로 바꿉니다(#256).
 *
 * <p>번호까지 있는 주소는 주소 검색으로 찾고, 찾지 못하면 단지 이름으로 키워드 검색을 한 번 더 합니다.
 * 응답의 시·도와 시·군·구가 공고와 같고(공고가 일반구를 생략한 경우 포함) 위치가 하나로 정해질 때만 채택하며, 동·시청 같은 대표 지점은 쓰지 않습니다.
 * 재시도하지 않습니다. REST 키는 헤더로만 보내고 키·주소는 로그에 남기지 않습니다.
 */
@Component
class KakaoAddressGeocoder implements AddressGeocoder {
    static final String SOURCE = "KAKAO_LOCAL";

    private static final Logger LOG = LoggerFactory.getLogger(KakaoAddressGeocoder.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final int COORDINATE_SCALE = 6;
    /** 카카오 키워드 검색의 질의 상한입니다. */
    private static final int MAX_KEYWORD_LENGTH = 100;
    /** 단지가 아니라 분양·중개·행정 시설인 장소입니다. 화면의 지도 조회와 같은 목록을 씁니다. */
    private static final Pattern NOT_A_COMPLEX = Pattern.compile(
            "모델하우스|견본주택|분양사무소|홍보관|전시관|공인중개사|부동산중개|부동산컨설팅"
                    + "|시청|구청|군청|주민센터|행정복지센터|읍사무소|면사무소|동사무소");
    private static final Pattern NOTICE_WORDS = Pattern.compile(
            "입주자\\s*모집\\s*공고|모집공고|계약취소주택|계약취소|무순위|잔여세대|임의공급|추가모집|재공급|사후|공고");

    private final RestClient http;
    private final String restKey;

    @Autowired
    KakaoAddressGeocoder(@Value("${my-cheongyak.kakao.base-url}") String baseUrl,
                         @Value("${my-cheongyak.kakao.rest-api-key}") String restKey) {
        this(baseUrl, restKey, TIMEOUT);
    }

    KakaoAddressGeocoder(String baseUrl, String restKey, Duration timeout) {
        var requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(timeout);
        requests.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
        this.restKey = restKey.strip();
    }

    @Override
    public boolean configured() {
        return !restKey.isEmpty();
    }

    @Override
    public Result locate(Query query) {
        var address = NoticeAddress.parse(query.address());
        String name = cleanName(query.name());
        if (address.sigungu() == null || (address.sido() != null && !address.sido().equals(query.sido()))
                || address.listsSeveralPlaces() || NoticeAddress.listsSeveralBlocks(name)) {
            return new Unresolved(SOURCE);
        }
        address = address.withoutTrailingName();
        var expected = new Expected(query.sido(), address);
        try {
            if (address.specific()) {
                var found = search("/v2/local/search/address.json?analyze_type=exact&size=30&query={query}",
                        address.text(), expected::matchingAddressDistrict);
                if (found != null) {
                    return found;
                }
            }
            String keyword = address.sigungu() + " " + name;
            if (comparable(name).length() >= 2 && keyword.length() <= MAX_KEYWORD_LENGTH) {
                var found = search("/v2/local/search/keyword.json?size=15&query={query}", keyword,
                        place -> expected.matchingPlaceDistrict(place, name));
                if (found != null) {
                    return found;
                }
            }
            return new Unresolved(SOURCE);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            LOG.warn("카카오 주소 변환 HTTP 오류: status={}", status);
            if (KakaoErrors.quotaExceeded(e)) {
                return Unavailable.QUOTA_EXCEEDED;
            }
            // 400은 이 주소의 질의를 카카오가 해석하지 못한 것이라 다시 보내도 같습니다.
            return status == 400 ? new Unresolved(SOURCE) : Unavailable.LOOKUP_FAILED;
        } catch (RuntimeException e) {
            // 예외 메시지에는 주소가 든 URL이 있을 수 있어 클래스 이름만 남깁니다.
            LOG.warn("카카오 주소 변환 호출 실패: exception={}", e.getClass().getSimpleName());
            return Unavailable.LOOKUP_FAILED;
        }
    }

    /** 조건에 맞는 위치가 없으면 null이고, 여러 곳이거나 다음 페이지가 있어 하나로 정할 수 없으면 Unresolved입니다. */
    private Result search(String uri, String query, Function<JsonNode, String> matchingDistrict) {
        JsonNode body = http.get().uri(uri, query).header(HttpHeaders.AUTHORIZATION, "KakaoAK " + restKey)
                .retrieve().body(JsonNode.class);
        if (body == null || !body.path("documents").isArray() || !body.path("meta").path("is_end").isBoolean()) {
            throw new IllegalStateException("카카오 검색 응답 형식이 다릅니다.");
        }
        if (!body.path("meta").path("is_end").asBoolean()) {
            return new Unresolved(SOURCE);
        }
        Set<MatchedPoint> points = new HashSet<>();
        for (JsonNode document : body.path("documents")) {
            String district = matchingDistrict.apply(document);
            if (district != null) {
                var point = new Located(coordinate(document, "y"), coordinate(document, "x"), SOURCE);
                points.add(new MatchedPoint(district, point));
            }
        }
        if (points.isEmpty()) {
            return null;
        }
        return points.size() == 1 ? points.iterator().next().point() : new Unresolved(SOURCE);
    }

    private record MatchedPoint(String district, Located point) { }

    private static BigDecimal coordinate(JsonNode document, String field) {
        return new BigDecimal(text(document, field)).setScale(COORDINATE_SCALE, RoundingMode.HALF_UP);
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asString("").strip();
    }

    private static String cleanName(String raw) {
        return raw == null ? "" : NOTICE_WORDS.matcher(NoticeAddress.withoutBrackets(raw)).replaceAll(" ")
                .replaceAll("\\s+", " ").strip();
    }

    private static String comparable(String name) {
        return cleanName(name).replaceAll("[^\\p{L}\\p{N}]", "").replaceAll("아파트$", "").toLowerCase(Locale.ROOT);
    }

    /** 공고에서 읽은 행정구역입니다. 공고에 적힌 읍·면·동이 있으면 그것까지 같아야 합니다. */
    private record Expected(String sido, NoticeAddress notice) {
        private String matchingAddressDistrict(JsonNode document) {
            // REGION·ROAD는 동이나 도로 전체의 대표 지점입니다.
            String found = switch (text(document, "address_type")) {
                case "ROAD_ADDR" -> text(document.path("road_address"), "address_name");
                case "REGION_ADDR" -> text(document.path("address"), "address_name");
                default -> "";
            };
            var actual = NoticeAddress.parse(found);
            return sameAddress(actual) ? actual.sigungu() : null;
        }

        private boolean sameAddress(NoticeAddress actual) {
            return sameDistrict(actual) && actual.withinSigungu().equals(notice.withinSigungu());
        }

        private String matchingPlaceDistrict(JsonNode place, String name) {
            String label = text(place, "place_name");
            if (!comparable(label).equals(comparable(name))
                    || NOT_A_COMPLEX.matcher(label + " " + text(place, "category_name")).find()) {
                return null;
            }
            var jibun = NoticeAddress.parse(text(place, "address_name"));
            var road = NoticeAddress.parse(text(place, "road_address_name"));
            if ((!jibun.numbered() && !road.numbered()) || !sameDistrict(jibun)) {
                return null;
            }
            // 공고에 없던 일반구를 인정하려면 지번 또는 도로명 주소 전체가 일치해야 합니다.
            if (!notice.sigungu().equals(jibun.sigungu())) {
                boolean exactJibun = jibun.numbered() && sameAddress(jibun);
                boolean exactRoad = road.numbered() && jibun.sigungu().equals(road.sigungu()) && sameAddress(road);
                return exactJibun || exactRoad ? jibun.sigungu() : null;
            }
            // 번호가 있는데 동이 없으면 도로명 공고입니다. 도로명과 건물번호가 다르면 이름만 같은 다른 단지일 수 있습니다.
            if (notice.locality() == null && notice.numbered() && !sameAddress(road)) {
                return null;
            }
            boolean sameLocality = (notice.eupMyeon() == null || notice.eupMyeon().equals(jibun.eupMyeon()))
                    && (notice.locality() == null || notice.locality().equals(jibun.locality()));
            return sameLocality ? jibun.sigungu() : null;
        }

        private boolean sameDistrict(NoticeAddress actual) {
            return sido.equals(actual.sido()) && notice.sameSigungu(actual);
        }
    }
}
