package kr.co.mycheongyak.member.answer.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;

/**
 * 행정안전부 행정구역 코드표({@code src/main/resources/reference/residence-codes.properties}, 2026-12-08 기준)를 읽어 둔 조회용 클래스입니다.
 *
 * <ul>
 *   <li>파일 형식은 {@code 코드=주택건설지역 코드}입니다. 대부분 자기 자신을 가리키고,
 *       경기도의 일반구는 상위 시를 가리킵니다. 예: {@code 41111=41110}(수원시 장안구 → 수원시).</li>
 *   <li>{@code static final} 필드라 클래스가 처음 쓰일 때 한 번만 읽습니다. 파일이 없으면 앱이 바로 실패하게 해
 *       코드 검증 없이 잘못 동작하는 일을 막습니다.</li>
 *   <li>코드표를 갱신할 때는 출처와 기준일 주석을 함께 바꾸고 {@code GuestAnswersValidatorTest}를 실행합니다.</li>
 * </ul>
 */
public final class ResidenceCodes {
    private static final Properties CODES = load();

    private ResidenceCodes() { }

    static boolean contains(String code) {
        return CODES.containsKey(code);
    }

    /** 일반구를 상위 시로 변환하며, 코드표에 없으면 null을 반환합니다. */
    public static String housingArea(String city) {
        return city == null ? null : CODES.getProperty(city);
    }

    private static Properties load() {
        var codes = new Properties();
        try (var input = ResidenceCodes.class.getResourceAsStream("/reference/residence-codes.properties")) {
            if (input == null) {
                throw new IllegalStateException("Missing residence codes");
            }
            codes.load(input);
            return codes;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
