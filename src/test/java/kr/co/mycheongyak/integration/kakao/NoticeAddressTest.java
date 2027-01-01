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
            "서울특별시 영등포구 문래동3가 27 - 1번지 일원|서울특별시 영등포구 문래동3가 27-1",
            "경기도 용인시 처인구 양지면 남곡리 147-19외 12필지(용인남곡2지구 H2BL)|경기도 용인시 처인구 양지면 남곡리 147-19",
            "경기도 시흥시 논곡동 162-3번지외 3필지|경기도 시흥시 논곡동 162-3",
            "경기도 안성시 공도읍 승두리 582-6외|경기도 안성시 공도읍 승두리 582-6",
            "서울특별시 서초구 남부순환로 323길 41-3일원(서초동 1451-65)|서울특별시 서초구 남부순환로323길 41-3"})
    void removesNoticeWordingThatKakaoCannotSearch(String raw, String expected) {
        assertThat(NoticeAddress.parse(raw).text()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "서울특별시 구로구 오리로1165|서울특별시 구로구 오리로 1165",
            "경기도 시흥시 장현천로155, 시흥장현 LH|경기도 시흥시 장현천로 155, 시흥장현 LH",
            "경기도 수원시 장안구 창훈로 20번길 21-18|경기도 수원시 장안구 창훈로20번길 21-18",
            "서울특별시 강서구 공항대로 42길 11|서울특별시 강서구 공항대로42길 11",
            "서울특별시 강남구 테헤란로10길 5|서울특별시 강남구 테헤란로10길 5",
            "서울특별시 종로구 종로1가 10|서울특별시 종로구 종로1가 10",
            "경기도 안산시 단원구 신길동 일원 안산신길2 공공주택지구 내 A-6블록"
                    + "|경기도 안산시 단원구 신길동 일원 안산신길2 공공주택지구 내 A-6블록",
            "서울특별시 강남구 테헤란로10일원|서울특별시 강남구 테헤란로 10",
            "서울특별시 강남구 테헤란로10외 2필지|서울특별시 강남구 테헤란로 10",
            "서울특별시 영등포구 신길10 재정비촉진구역|서울특별시 영등포구 신길10 재정비촉진구역",
            "서울특별시 강남구 테헤란로10 재건축구역|서울특별시 강남구 테헤란로 10 재건축구역",
            "서울특별시 강남구 테헤란로10 주택정비사업|서울특별시 강남구 테헤란로 10 주택정비사업",
            "서울특별시 영등포구 신길1 재개발|서울특별시 영등포구 신길1 재개발",
            "서울특별시 구로구 구로1 재건축|서울특별시 구로구 구로1 재건축",
            "서울특별시 구로구 구로12 주택정비사업|서울특별시 구로구 구로12 주택정비사업",
            "서울특별시 영등포구 신길1 재정비촉진구역|서울특별시 영등포구 신길1 재정비촉진구역"})
    void roadNameAndNumberAreSpacedLikeKakao(String raw, String expected) {
        assertThat(NoticeAddress.parse(raw).text()).isEqualTo(expected);
    }

    /** 건물번호 뒤의 단지명만 뺍니다. 그 번호의 위치가 아니라는 표현이나 다른 번호가 이어지면 그대로 둡니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "경기도 오산시 죽담로 11 중흥S-클래스 에듀파크|경기도 오산시 죽담로 11",
            "서울특별시 용산구 한강대로 66, 호반써밋 에이디션|서울특별시 용산구 한강대로 66",
            "경기도 시흥시 시청로 79(장현동), LH 트리플센텀|경기도 시흥시 시청로 79",
            "경기도 화성시 동탄대로 677-5 (영천동) 인근 97번지 일원|경기도 화성시 동탄대로 677-5 인근 97",
            "경기도 과천시 옥탑로 59 (갈현동) 262-1|경기도 과천시 옥탑로 59 262-1",
            "서울특별시 강남구 테헤란로 10 ~ 20|서울특별시 강남구 테헤란로 10 ~ 20",
            "서울특별시 강남구 테헤란로 10~20|서울특별시 강남구 테헤란로 10~20",
            "서울특별시 강남구 테헤란로 10 동쪽|서울특별시 강남구 테헤란로 10 동쪽",
            "서울특별시 강남구 테헤란로 10 북측|서울특별시 강남구 테헤란로 10 북측",
            "서울특별시 강남구 테헤란로 10 앞|서울특별시 강남구 테헤란로 10 앞",
            "서울특별시 강남구 테헤란로 10, 뒤|서울특별시 강남구 테헤란로 10, 뒤",
            "서울특별시 강남구 테헤란로 10 앞산마을|서울특별시 강남구 테헤란로 10",
            "서울특별시 강남구 역삼동 700 테스트 단지|서울특별시 강남구 역삼동 700 테스트 단지"})
    void complexNameAfterTheBuildingNumberIsDropped(String raw, String expected) {
        assertThat(NoticeAddress.parse(raw).withoutTrailingName().text()).isEqualTo(expected);
    }

    /** 지번 뒤의 부기가 택지지구·구역·블록 설명일 때만 뺍니다. 인접·범위·복수 지번·일반 단지명은 그대로 둡니다. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S3블록|경기도 의정부시 고산동 536",
            "경기도 의정부시 고산동 698번지 일원 의정부법조타운 공공주택지구 내 S1블록|경기도 의정부시 고산동 698",
            "경기도 용인시 처인구 양지면 남곡리 147-19외 12필지 용인남곡2지구 H2BL|경기도 용인시 처인구 양지면 남곡리 147-19",
            "경기도 광주시 탄벌동 203-4번지 일원 탄벌A지구 A5블럭|경기도 광주시 탄벌동 203-4",
            "서울특별시 강동구 강일동 174 일원 고덕강일공공주택지구 3단지|서울특별시 강동구 강일동 174",
            "경기도 의정부시 고산동 536번지 외 12필지 일원 의정부법조타운 공공주택지구 내 S3블록|경기도 의정부시 고산동 536",
            "경기도 의정부시 고산동 536번지 의정부법조타운 공공주택지구 내 S3블록|경기도 의정부시 고산동 536",
            "경기도 김포시 고촌읍 신곡리 산 12-3번지 일원 김포신곡6지구 A3BL|경기도 김포시 고촌읍 신곡리 산 12-3",
            "서울특별시 영등포구 문래동3가 27-1번지 일원, 문래재개발구역|서울특별시 영등포구 문래동3가 27-1",
            "서울특별시 강남구 역삼동 700, 역삼지구 A1블록|서울특별시 강남구 역삼동 700"})
    void districtOrBlockAfterOneJibunNumberIsDropped(String raw, String expected) {
        var parsed = NoticeAddress.parse(raw).withoutTrailingName();

        assertThat(parsed.text()).isEqualTo(expected);
        assertThat(parsed.specific()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "서울특별시 강남구 역삼동 700 테스트 단지",
            "경기도 의정부시 고산동 536번지 인근 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536번지 동쪽 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 인근",
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 앞",
            "경기도 의정부시 고산동 536, 537번지 일원 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536 ~ 540번지 일원 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536번지 외 537번지 의정부법조타운 공공주택지구 내 S3블록",
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 537번지",
            "경기도 의정부시 고산동 536번지 일원, 고산동 698번지 일원 의정부법조타운 공공주택지구",
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S1블록, S3블록"})
    void ambiguousOrPlainJibunSuffixIsKept(String raw) {
        var parsed = NoticeAddress.parse(raw).withoutTrailingName();

        assertThat(parsed.specific()).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "감일 9단지 B5블록 10단지 B5블록|true", "감일 9단지 B5블록 9단지B5블록|false",
            "시흥목감9단지 B5블록|false", "수원세류2단지 2BL|false", "시흥목감12단지A4블록|false",
            "감일 A1블록 A4블록|true", "감일 1단지 2단지|true",
            "감일 9단지 B5블록 10단지 B6블록|true", "감일 9단지 B5블록 10단지|true", "감일 1단지, B2블록|true"})
    void complexNumberFollowedByItsBlockIsOneComplex(String name, boolean several) {
        assertThat(NoticeAddress.listsSeveralBlocks(name)).isEqualTo(several);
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
            "경기도 하남시 감일동 A1블록, A4블록", "경기도 하남시 감일동 A1·A4블록", "경기도 하남시 감일동 1, 2단지",
            "경기도 의정부시 고산동 536번지 일원, 고산동 698번지 일원 의정부법조타운 공공주택지구",
            "경기도 의정부시 고산동 536번지 일원 의정부법조타운 공공주택지구 내 S1블록, S3블록"})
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
    @ValueSource(strings = {"가.", ",", "1", " 외", "1,", "로1", "1단지", "로 1", "동 1", "번지", "외 1필지"})
    void longRepeatedTextIsReadQuickly(String unit) {
        String address = "서울특별시 구로구 " + unit.repeat(200_000) + "끝";

        var parsed = assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            var found = NoticeAddress.parse(address);
            found.listsSeveralPlaces();
            found.withoutTrailingName();
            return found;
        });

        assertThat(parsed.specific()).isFalse();
    }
}
