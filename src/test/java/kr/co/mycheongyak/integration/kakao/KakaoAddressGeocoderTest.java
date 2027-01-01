package kr.co.mycheongyak.integration.kakao;

import com.sun.net.httpserver.HttpServer;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Query;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Located;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unavailable;
import kr.co.mycheongyak.common.integration.AddressGeocoder.Result.Unresolved;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** 로컬 Mock 서버로 카카오 주소·키워드 검색 결과의 채택 조건을 확인합니다. 실제 카카오는 호출하지 않습니다. */
class KakaoAddressGeocoderTest {
    private static final Unresolved UNRESOLVED = new Unresolved("KAKAO_LOCAL");
    private static final String EMPTY = "{\"documents\":[],\"meta\":{\"is_end\":true}}";
    private static final Query ORI_RO = new Query("서울특별시", "서울특별시 구로구 오리로 1165", "천왕역 모아엘가 트레뷰(12차)");

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private volatile int status = 200;
    private volatile String addressBody = EMPTY;
    private volatile String keywordBody = EMPTY;
    private volatile long delayMillis;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath() + "?" + exchange.getRequestURI().getQuery()
                    + " " + exchange.getRequestHeaders().getFirst("Authorization"));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            String body = exchange.getRequestURI().getPath().endsWith("address.json") ? addressBody : keywordBody;
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void roadAddressBecomesSixDigitCoordinatesWithTheProviderName() {
        addressBody = sample("roadAddress");

        assertThat(geocoder().locate(ORI_RO)).isEqualTo(located("37.487535", "126.837555"));
        assertThat(requests).containsExactly("/v2/local/search/address.json"
                + "?analyze_type=exact&size=30&query=서울특별시 구로구 오리로 1165 KakaoAK test-key");
    }

    /** 단지 번호와 블록을 함께 적은 이름은 단지 하나이고, 건물번호 뒤의 단지명은 주소 검색에 넣지 않습니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "경기도 시흥시 목감중앙로 62 (조남동, 엘에이치포레하임)|시흥목감9단지 B5블록",
            "경기도 시흥시 목감중앙로 62, 엘에이치포레하임|포레하임"})
    void oneComplexIsSearchedByItsRoadAddress(String address, String name) {
        addressBody = page(address("ROAD_ADDR", "경기 시흥시 목감중앙로 62", "126.854537", "37.371780"));

        assertThat(geocoder().locate(new Query("경기도", address, name))).isEqualTo(located("37.371780", "126.854537"));
        assertThat(requests).singleElement().asString().contains("query=경기도 시흥시 목감중앙로 62 ");
    }

    @Test
    void jibunAddressIsSearchedWithoutTheNoticeSuffix() {
        addressBody = sample("jibunAddress");

        assertThat(geocoder().locate(new Query("서울특별시", "서울특별시 동대문구 청량리동 199번지 일원", null)))
                .isInstanceOf(Located.class);
        assertThat(requests).singleElement().asString().contains("query=서울특별시 동대문구 청량리동 199 ");
    }

    @Test
    void jibunWithDistrictOrBlockIsSearchedByItsLotNumber() {
        addressBody = page(address("REGION_ADDR", "경기 의정부시 고산동 536", "127.099", "37.734"));

        assertThat(geocoder().locate(new Query("경기도",
                "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S3블록",
                "의정부법조타운지구 S3블록 공공분양주택"))).isEqualTo(located("37.734000", "127.099000"));
        assertThat(requests).singleElement().asString().contains("query=경기도 의정부시 고산동 536 ");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "경기도 의정부시 고산동 536번지 인근 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536, 537번지 일원 의정부법조타운 공공주택지구 내 S3블록"})
    void jibunWithNearbyOrMultipleLotNumbersSkipsAddressSearch(String raw) {
        addressBody = page(address("REGION_ADDR", "경기 의정부시 고산동 536", "127.099", "37.734"));

        assertThat(geocoder().locate(new Query("경기도", raw, "의정부법조타운지구 S3블록"))).isEqualTo(UNRESOLVED);
        assertThat(requests).noneMatch(request -> request.contains("address.json"));
    }

    @ParameterizedTest
    @CsvSource({"REGION", "ROAD"})
    void representativePointOfAnAreaOrRoadIsNotAPosition(String type) {
        addressBody = page(address(type, "서울 구로구 오리로 1165", "126.8", "37.4"));

        assertThat(geocoder().locate(ORI_RO)).isEqualTo(UNRESOLVED);
    }

    @Test
    void addressDownToTheVillageIsNeverSearchedAsAnAddress() {
        addressBody = sample("representativePointOnly");

        assertThat(geocoder().locate(new Query("경기도", "경기도 김포시 고촌읍 신곡리", null))).isEqualTo(UNRESOLVED);
        assertThat(requests).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"경기 구로구 오리로 1165", "서울 금천구 오리로 1165", "서울 구로구 오리로 1167", "서울 구로구 오리로 1165-1"})
    void addressInAnotherDistrictOrNumberIsRejected(String found) {
        addressBody = page(address("ROAD_ADDR", found, "126.8", "37.4"));

        assertThat(geocoder().locate(ORI_RO)).isEqualTo(UNRESOLVED);
    }

    /** 화성·부천·용인처럼 일반구가 있는 시의 공고는 구를 생략하기도 합니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "경기도 화성시 오산동 100|경기 화성시 동탄구 오산동 100|true",
            "경기도 화성시 동탄대로 123-4|경기 화성시 동탄구 동탄대로 123-4|true",
            "경기도 화성시 남양읍 남양리 1-1번지 일원|경기 화성시 만세구 남양읍 남양리 1-1|true",
            "경기도 화성시 동탄구 오산동 100|경기 화성시 동탄구 오산동 100|true",
            "경기도 화성시 병점구 오산동 100|경기 화성시 동탄구 오산동 100|false",
            "경기도 화성시 동탄구 오산동 100|경기 화성시 오산동 100|false",
            "경기도 화성시 오산동 100|경기 오산시 오산동 100|false",
            "경기도 화성시 오산동 100|경기 화성시 동탄구 오산동 100-1|false",
            "경기도 화성시 오산동 100|경기 화성시 동탄구 청계동 100|false",
            "경기도 화성시 남양읍 남양리 1-1|경기 화성시 만세구 남양리 1-1|false"})
    void omittedGeneralDistrictIsTheSameCityOnlyWhenTheRestIsEqual(String notice, String found, boolean accepted) {
        addressBody = page(address("REGION_ADDR", found, "127.1", "37.2"));

        assertThat(geocoder().locate(new Query("경기도", notice, null)) instanceof Located).isEqualTo(accepted);
    }

    @Test
    void sameAddressInTwoGeneralDistrictsIsAmbiguousAndNameSearchDoesNotDecide() {
        addressBody = page(address("ROAD_ADDR", "경기 화성시 동탄구 중앙로 10", "127.1", "37.2"),
                address("ROAD_ADDR", "경기 화성시 병점구 중앙로 10", "127.1", "37.2"));
        keywordBody = page(place("테스트 단지", "경기 화성시 동탄구 오산동 100"));

        assertThat(geocoder().locate(new Query("경기도", "경기도 화성시 중앙로 10", "테스트 단지"))).isEqualTo(UNRESOLVED);
        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "경기도 화성시 오산동 100|경기 화성시 동탄구 오산동 100|true",
            "경기도 화성시 오산동 100|경기 화성시 동탄구 오산동 101|false",
            "경기도 화성시 오산동|경기 화성시 동탄구 오산동 100|false",
            "경기도 화성시 병점구 오산동|경기 화성시 동탄구 오산동 100|false",
            "경기도 화성시 동탄구 오산동|경기 화성시 오산동 100|false",
            "경기도 화성시 오산동|경기 화성시 동탄구 청계동 100|false"})
    void nameSearchFollowsTheSameDistrictRule(String notice, String found, boolean accepted) {
        keywordBody = page(place("테스트 단지", found));

        assertThat(geocoder().locate(new Query("경기도", notice, "테스트 단지")) instanceof Located).isEqualTo(accepted);
    }

    @Test
    void sameNameInTwoGeneralDistrictsIsAmbiguous() {
        keywordBody = page(place("테스트 단지", "경기 화성시 동탄구 오산동 100"),
                place("테스트 단지", "경기 화성시 병점구 오산동 100"));

        assertThat(geocoder().locate(new Query("경기도", "경기도 화성시 오산동 100", "테스트 단지"))).isEqualTo(UNRESOLVED);
    }

    @Test
    void nameSearchComparesTheRoadNameAndBuildingNumberWhenTheDistrictIsOmitted() {
        keywordBody = page(place("테스트 단지", "경기 용인시 기흥구 마북동 100")
                .replace("\"road_address_name\":\"\"", "\"road_address_name\":\"경기 용인시 기흥구 마북로 20-1\""));

        assertThat(geocoder().locate(new Query("경기도", "경기도 용인시 마북로 20-1", "테스트 단지"))).isInstanceOf(Located.class);
        assertThat(geocoder().locate(new Query("경기도", "경기도 용인시 마북로 20", "테스트 단지"))).isEqualTo(UNRESOLVED);
    }

    /** 도로명 공고에는 동이 없어, 도로명과 건물번호를 비교하지 않으면 이름만 같은 다른 단지를 채택합니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "서울특별시 강남구 테헤란로 10|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|true",
            "서울특별시 강남구 테헤란로 10|서울 강남구 수서동 700|서울 강남구 밤고개로 99|false",
            "서울특별시 강남구 테헤란로 10|서울 강남구 역삼동 700|서울 강남구 테헤란로 500|false",
            "서울특별시 강남구 테헤란로 10|서울 강남구 역삼동 700||false",
            "서울특별시 강남구 테헤란로 10 재건축구역|서울 강남구 수서동 700|서울 강남구 밤고개로 99|false",
            "서울특별시 강남구 테헤란로 10 재건축구역|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|true",
            "서울특별시 강남구 테헤란로 10 인근|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|false",
            "서울특별시 강남구 테헤란로 10|서울 강남구 역삼동 700|서울 강남구 테헤란로 10-1|false",
            "서울특별시 용산구 한강대로 66, 호반써밋|서울 용산구 한강로2가 1|서울 용산구 한강대로 66|true",
            "서울특별시 용산구 한강대로 66, 호반써밋|서울 용산구 한강로2가 1|서울 용산구 한강대로 6|false",
            "서울특별시 용산구 한강대로 66, 호반써밋|서울 용산구 한강로2가 1|서울 용산구 한강대로 660|false",
            "서울특별시 강남구 테헤란로10|서울 강남구 수서동 700|서울 강남구 밤고개로 99|false",
            "서울특별시 강남구 테헤란로10|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|true",
            "서울특별시 강남구 테헤란로10 재건축구역|서울 강남구 수서동 700|서울 강남구 밤고개로 99|false",
            "서울특별시 강남구 테헤란로10 재건축구역|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|true",
            "서울특별시 강남구 테헤란로10일원|서울 강남구 수서동 700|서울 강남구 밤고개로 99|false",
            "서울특별시 강남구 테헤란로 10 동쪽|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|false",
            "서울특별시 강남구 테헤란로 10 및 밤고개로 99|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|false",
            "서울특별시 강남구 테헤란로 10 A1블록 B5블록|서울 강남구 역삼동 700|서울 강남구 테헤란로 10|false",
            "서울특별시 종로구 종로1가 10|서울 종로구 종로1가 24|서울 종로구 종로 1|true",
            "경기도 평택시 고덕로 10|경기 평택시 안중읍 현화리 700|경기 평택시 안중읍 서동대로 99|false"})
    void nameSearchForARoadAddressNeedsTheSameRoadAndNumber(String notice, String jibun, String road, boolean accepted) {
        keywordBody = page(place("테스트 단지", jibun)
                .replace("\"road_address_name\":\"\"", "\"road_address_name\":\"" + (road == null ? "" : road) + "\""));

        assertThat(geocoder().locate(new Query(notice.substring(0, notice.indexOf(' ')), notice, "테스트 단지")) instanceof Located)
                .isEqualTo(accepted);
    }

    @Test
    void severalPositionsOrMorePagesAreAmbiguous() {
        String first = address("ROAD_ADDR", "서울 구로구 오리로 1165", "126.8", "37.4");
        addressBody = page(first, address("ROAD_ADDR", "서울 구로구 오리로 1165", "126.9", "37.4"));
        assertThat(geocoder().locate(ORI_RO)).isEqualTo(UNRESOLVED);

        addressBody = page(first).replace("\"is_end\":true", "\"is_end\":false");
        assertThat(geocoder().locate(ORI_RO)).isEqualTo(UNRESOLVED);
    }

    @Test
    void complexNameIsSearchedWhenTheLotNumberIsNotFound() {
        addressBody = sample("lotNotFound");
        keywordBody = sample("placeFound");

        assertThat(geocoder().locate(new Query("서울특별시", "서울특별시 관악구 신림동 316-62번지 일대", "서울대벤처타운역 푸르지오")))
                .isInstanceOf(Located.class);
        assertThat(requests).hasSize(2).last().asString().contains("query=관악구 서울대벤처타운역 푸르지오 ");
    }

    @Test
    void completionDateInThePlaceNameIsIgnored() {
        keywordBody = sample("placeNamedWithCompletionDate");

        assertThat(geocoder().locate(new Query("서울특별시", "서울특별시 영등포구 문래동3가 27-1번지 일원", "해링턴 플레이스 문래")))
                .isInstanceOf(Located.class);
    }

    @ParameterizedTest
    @CsvSource({
            "서울 구로구 오류동 362, 천왕역 모아엘가 트레뷰아파트, true",
            "경기 구로구 오류동 362, 천왕역 모아엘가 트레뷰아파트, false",
            "서울 금천구 오류동 362, 천왕역 모아엘가 트레뷰아파트, false",
            "서울 구로구 천왕동 362, 천왕역 모아엘가 트레뷰아파트, false",
            "서울 구로구 오류동, 천왕역 모아엘가 트레뷰아파트, false",
            "서울 구로구 오류동 362, 천왕역 모아엘가 트레뷰 모델하우스, false",
            "서울 구로구 오류동 362, 천왕역 모아엘가, false"})
    void placeMustHaveTheSameNameAndDistrictAndANumber(String found, String name, boolean accepted) {
        keywordBody = page(place(name, found));

        assertThat(geocoder().locate(new Query("서울특별시", "서울특별시 구로구 오류동", "천왕역 모아엘가 트레뷰(12차)")) instanceof Located)
                .isEqualTo(accepted);
    }

    @Test
    void noticeListingSeveralPlacesIsNotSearchedAtAll() {
        assertThat(geocoder().locate(new Query("경기도",
                "경기도 수원시 권선구 금곡동, 당수동 일원 수원당수 공공주택지구 내 B-3블록", "수원당수지구 B-3블록 공공분양주택")))
                .isEqualTo(UNRESOLVED);
        assertThat(geocoder().locate(new Query("경기도", "경기도 하남시 감일동", "감일 1·2단지"))).isEqualTo(UNRESOLVED);
        assertThat(geocoder().locate(new Query("경기도",
                "경기도 의정부시 고산동 536번지, 고산동 698번지 의정부법조타운 공공주택지구 내 S3블록",
                "의정부법조타운지구 S3블록"))).isEqualTo(UNRESOLVED);
        assertThat(requests).isEmpty();
    }

    @Test
    void addressOutsideTheNoticeRegionIsNotSearched() {
        assertThat(geocoder().locate(new Query("경기도", "서울특별시 구로구 오리로 1165", "단지"))).isEqualTo(UNRESOLVED);
        assertThat(requests).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "429|{}|QUOTA_EXCEEDED",
            "400|{\"code\":-10}|QUOTA_EXCEEDED",
            "401|{\"code\":-401}|LOOKUP_FAILED",
            "403|{}|LOOKUP_FAILED",
            "500|not json|LOOKUP_FAILED",
            "200|not json|LOOKUP_FAILED",
            "200|{}|LOOKUP_FAILED"})
    void failuresAreNotReportedAsUnresolvedAddresses(int code, String body, Unavailable expected) {
        status = code;
        addressBody = body;

        assertThat(geocoder().locate(ORI_RO)).isEqualTo(expected);
        assertThat(requests).hasSize(1);
    }

    @Test
    void rejectedQueryIsUnresolvedBecauseRepeatingItCannotHelp() {
        status = 400;
        addressBody = "{\"errorType\":\"InvalidArgument\"}";

        assertThat(geocoder().locate(ORI_RO)).isEqualTo(UNRESOLVED);
    }

    @Test
    void slowResponseTimesOutWithoutRetry() {
        addressBody = sample("roadAddress");
        delayMillis = 1_000;

        assertThat(new KakaoAddressGeocoder(baseUrl(), "test-key", Duration.ofMillis(100)).locate(ORI_RO))
                .isEqualTo(Unavailable.LOOKUP_FAILED);
        assertThat(requests).hasSize(1);
    }

    @Test
    void blankKeyIsNotConfigured() {
        assertThat(new KakaoAddressGeocoder(baseUrl(), " ").configured()).isFalse();
        assertThat(geocoder().configured()).isTrue();
    }

    private KakaoAddressGeocoder geocoder() {
        return new KakaoAddressGeocoder(baseUrl(), "test-key");
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static Result located(String latitude, String longitude) {
        return new Located(new BigDecimal(latitude), new BigDecimal(longitude), "KAKAO_LOCAL");
    }

    private static String sample(String name) {
        try {
            JsonNode root = new JsonMapper().readTree(Files.readString(Path.of("fixtures/kakao-local-search-sample.json")));
            return root.required("responses").required(name).required("body").toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String page(String... documents) {
        return "{\"documents\":[" + String.join(",", documents) + "],\"meta\":{\"is_end\":true}}";
    }

    private static String address(String type, String name, String x, String y) {
        return """
                {"address_type":"%s","address_name":"%s","x":"%s","y":"%s","road_address":{"address_name":"%s"},
                 "address":{"address_name":"%s"}}""".formatted(type, name, x, y, name, name);
    }

    private static String place(String name, String address) {
        return """
                {"place_name":"%s","category_name":"부동산 > 주거시설 > 아파트","address_name":"%s","road_address_name":"",
                 "x":"126.8","y":"37.4"}""".formatted(name, address);
    }
}
