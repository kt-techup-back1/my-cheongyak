package kr.co.mycheongyak.integration.kakao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/** 화면의 지도 조회(notice-location.ts)와 같은 주소 정리·판별 규칙인지 확인합니다. */
class NoticeAddressTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "서울특별시 동대문구 청량리동 199번지 일원|서울특별시 동대문구 청량리동 199",
            "서울 강북구 미아동 8-373 외 12필지 일대|서울특별시 강북구 미아동 8-373",
            "경기 성남시 중원구 금광동 4071번지 (금광3구역)|경기도 성남시 중원구 금광동 4071",
            "서울특별시 영등포구 문래동3가 27 - 1번지 일원|서울특별시 영등포구 문래동3가 27-1"})
    void removesNoticeWordingThatKakaoCannotSearch(String raw, String expected) {
        assertThat(NoticeAddress.parse(raw).text()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "서울특별시 구로구 오리로 1165", "서울특별시 강북구 4.19로 12", "서울특별시 영등포구 문래로1길 3",
            "경기도 수원시 장안구 3·15대로 7", "서울특별시 영등포구 문래동3가 27-1번지 일원",
            "경기도 김포시 고촌읍 신곡리 산 12-3"})
    void addressEndingWithOneNumberIsSpecific(String address) {
        var parsed = NoticeAddress.parse(address);

        assertThat(parsed.specific()).isTrue();
        assertThat(parsed.listsSeveralPlaces()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "경기도 김포시 고촌읍 신곡리", "경기도 김포시 고촌읍 신곡리 김포신곡6지구 도시개발사업구역 A3BL",
            "서울특별시 구로구", "서울특별시 구로구 오리로", ""})
    void addressWithoutNumberIsNotSpecificButIsStillOnePlace(String address) {
        var parsed = NoticeAddress.parse(address);

        assertThat(parsed.specific()).isFalse();
        assertThat(parsed.listsSeveralPlaces()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "경기도 수원시 권선구 금곡동, 당수동 일원 수원당수 공공주택지구 내 B-3블록",
            "서울특별시 강북구 미아동 8-373, 미아동 9-1", "서울특별시 강북구 미아동 8-373, 번동 12",
            "경기도 하남시 감일동 A1블록, A4블록", "경기도 하남시 감일동 A1·A4블록", "경기도 하남시 감일동 1, 2단지"})
    void listedAddressesAreNotOnePlace(String address) {
        assertThat(NoticeAddress.parse(address).listsSeveralPlaces()).isTrue();
    }

    @Test
    void readsDistrictsDownToTheLocality() {
        var ri = NoticeAddress.parse("경기 김포시 고촌읍 신곡리 1-1");
        var gu = NoticeAddress.parse("경기도 성남시 중원구 금광동 4071");

        assertThat(ri).extracting(NoticeAddress::sido, NoticeAddress::sigungu, NoticeAddress::eupMyeon, NoticeAddress::locality)
                .containsExactly("경기도", "김포시", "고촌읍", "신곡리");
        assertThat(gu).extracting(NoticeAddress::sido, NoticeAddress::sigungu, NoticeAddress::eupMyeon, NoticeAddress::locality)
                .containsExactly("경기도", "성남시 중원구", null, "금광동");
    }

    /** 원천 주소의 길이는 믿을 수 없으므로, 비정상적으로 긴 값도 수집을 멈추거나 스택을 넘치게 하지 않아야 합니다. */
    @ParameterizedTest
    @ValueSource(strings = {"가.", ",", "1", " 외", "1,"})
    void longRepeatedTextIsReadQuickly(String unit) {
        String address = "서울특별시 구로구 " + unit.repeat(200_000) + "끝";

        var parsed = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            var found = NoticeAddress.parse(address);
            found.listsSeveralPlaces();
            return found;
        });

        assertThat(parsed.specific()).isFalse();
    }
}
