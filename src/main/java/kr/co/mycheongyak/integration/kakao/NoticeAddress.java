package kr.co.mycheongyak.integration.kakao;

import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * 공고와 카카오 응답의 주소에서 행정구역과 번호를 읽습니다. 확인하지 못한 부분은 null입니다.
 *
 * <p>정리·판별 규칙은 화면의 지도 조회({@code frontend/src/shared/maps/notice-location.ts})와 같게 유지합니다.
 *
 * @param text     괄호·지역 약칭과 '번지'·'일원'·'외 N필지' 같은 접미 표현을 정리한 주소
 * @param sigungu  시·군·구. 일반구가 있으면 '성남시 중원구'처럼 함께 담습니다
 * @param eupMyeon 읍·면
 * @param locality 동·가·리
 */
record NoticeAddress(String text, String sido, String sigungu, String eupMyeon, String locality) {
    private static final Map<String, String> SIDO_FULL_NAMES = Map.ofEntries(
            Map.entry("서울", "서울특별시"), Map.entry("서울시", "서울특별시"), Map.entry("경기", "경기도"),
            Map.entry("인천", "인천광역시"), Map.entry("부산", "부산광역시"), Map.entry("대구", "대구광역시"),
            Map.entry("대전", "대전광역시"), Map.entry("광주", "광주광역시"), Map.entry("울산", "울산광역시"));
    private static final Pattern FULL_SIDO = Pattern.compile("[가-힣]+(?:특별시|광역시|특별자치시|특별자치도|도)");
    private static final Pattern SIGUNGU_PREFIX = Pattern.compile("^([가-힣]+시 [가-힣]+구|[가-힣]+[시군구])(?= |$)");
    private static final Pattern EUP_MYEON = Pattern.compile("^([가-힣0-9]+[읍면])(?: ([가-힣0-9]+리))?(?= |$)");
    private static final Pattern DONG = Pattern.compile("^([가-힣0-9]+(?:동\\d*가?|가|리))(?=[ ,]|$)");

    /** '4.19로', '3·15대로'처럼 점이 든 이름까지 읽습니다. 긴 입력에서 스택이 넘치지 않도록 반복 횟수를 제한합니다. */
    private static final String ROAD = "[가-힣0-9]+(?:[.·][가-힣0-9]+){0,3}(?:로|길)";
    private static final String LOCALITY_NAME = "[가-힣][가-힣0-9]*(?:동\\d*가?|가|리)";
    private static final String NUMBER = "\\d+(?:-\\d+)?";
    private static final String BEFORE = "(?<![가-힣0-9])";
    private static final String AFTER = "(?![가-힣0-9-])(?![.·]\\d)";
    private static final String JIBUN_AFTER =
            "(?:(?![가-힣0-9-])(?![.·]\\d)|(?=번지|(?:외|등) ?\\d{1,5} ?필지|일원|일대))";
    private static final Pattern NUMBERED = Pattern.compile(BEFORE + "(?:" + ROAD + " " + NUMBER + AFTER
            + "|" + LOCALITY_NAME + " (?:산 ?)?" + NUMBER + JIBUN_AFTER + ")");
    private static final Pattern ENDS_WITH_NUMBER = Pattern.compile(
            "(?:^| )(?:" + ROAD + " |" + LOCALITY_NAME + " (?:산 ?)?)" + NUMBER + "$");
    private static final Pattern ROAD_NUMBER = Pattern.compile(BEFORE + ROAD + " " + NUMBER + AFTER);
    private static final Pattern JIBUN_NUMBER = Pattern.compile(
            BEFORE + LOCALITY_NAME + " (?:산 ?)?" + NUMBER + JIBUN_AFTER);
    /** 건물번호 뒤에 덧붙인 단지명입니다. '10 ~ 20'이나 '10 인근'의 번호는 공고의 위치라고 볼 수 없어 제외합니다. */
    private static final Pattern TRAILING_NAME = Pattern.compile(
            "^[ ,]+(?!(?:인근|부근|주변|옆|앞|뒤|[동서남북앞뒤][쪽측편]|맞은편|건너편|일원|일대|및|외|등)(?![가-힣]))"
                    + "[가-힣A-Za-z]");
    /** 지번 뒤에 붙는 필지·일원 표현입니다. '외 537번지'처럼 다른 지번이 이어지면 떼지 않습니다. */
    private static final Pattern JIBUN_SUFFIX = Pattern.compile(
            "^(?: ?번지)?(?: ?(?:외|등)(?: ?\\d{1,5} ?필지|(?!(?: ?,? ?)\\d)))?(?: ?(?:일원|일대|일부|지상|지하))?");
    /** 지번 뒤 부기가 택지지구·구역·블록 설명인지 확인합니다. 일반 단지명이나 동·호는 제외합니다. */
    private static final Pattern JIBUN_DISTRICT_OR_BLOCK = Pattern.compile(
            "(?:지구|구역|신도시|블록|블럭|(?i:BL)(?![A-Za-z]))");
    /** 지번 뒤 지구·블록 부기에 다른 지번·범위·인접 표현이 섞여 있으면 대표 좌표로 쓰지 않습니다. */
    private static final Pattern JIBUN_TAIL_DISQUALIFIER = Pattern.compile(
            "\\d ?번지|~|(?:^|[ ,])\\d{1,5}(?:-\\d{1,5})?$"
                    + "|(?<![가-힣])(?:인근|부근|주변|맞은편|건너편|[동서남북앞뒤][쪽측편]|앞|뒤|옆)(?![가-힣])");
    private static final Pattern LOCALITIES = Pattern.compile(BEFORE + LOCALITY_NAME + "(?![가-힣0-9])");
    private static final Pattern BLOCKS = Pattern.compile(
            "(?<![A-Za-z0-9-])[A-Za-z]{0,3}-?\\d+(?:-\\d+)? ?(?:블록|블럭|단지|(?i:BL)(?![A-Za-z]))");
    /** 'A1·A2블록', '1, 2단지'처럼 단위를 한 번만 적은 나열입니다. 앞 번호는 마지막 숫자만 봐도 판별됩니다. */
    private static final Pattern SHARED_UNIT = Pattern.compile(
            "\\d ?(?:[,·ㆍ/&~]|및) ?[A-Za-z]{0,3}-?\\d+ ?(?:블록|블럭|단지|(?i:BL)(?![A-Za-z]))");

    /** '목감9단지 B5블록'처럼 같은 단지의 번호와 블록을 이어 적은 표기에서 앞의 단지 번호입니다. */
    private static final Pattern NUMBER_BEFORE_BLOCK = Pattern.compile(
            "(?<!\\d)\\d+단지(?= ?[A-Za-z]{0,3}-?\\d+(?:-\\d+)? ?(?:블록|블럭|(?i:BL)(?![A-Za-z])))");

    static NoticeAddress parse(String raw) {
        String text = normalize(raw == null ? "" : raw);
        int space = text.indexOf(' ');
        String first = space < 0 ? text : text.substring(0, space);
        String sido = FULL_SIDO.matcher(first).matches() ? first : null;
        String rest = sido == null ? text : text.substring(sido.length()).strip();
        String sigungu = find(SIGUNGU_PREFIX, rest, 1);
        if (sigungu == null) {
            return new NoticeAddress(text, sido, null, null, null);
        }
        String after = rest.substring(sigungu.length()).strip();
        String eupMyeon = find(EUP_MYEON, after, 1);
        return new NoticeAddress(text, sido, sigungu, eupMyeon,
                eupMyeon == null ? find(DONG, after, 1) : find(EUP_MYEON, after, 2));
    }

    /** 도로명 건물번호 뒤의 단지명이나 단일 지번 뒤의 지구·블록 부기를 뺍니다. 인접·범위·일반 단지명은 그대로 둡니다. */
    NoticeAddress withoutTrailingName() {
        if (listsSeveralPlaces() || NUMBERED.matcher(text).results().count() != 1) {
            return this;
        }
        var road = ROAD_NUMBER.matcher(text);
        if (road.find() && TRAILING_NAME.matcher(text.substring(road.end())).find()) {
            return new NoticeAddress(text.substring(0, road.end()), sido, sigungu, eupMyeon, locality);
        }
        var jibun = JIBUN_NUMBER.matcher(text);
        if (jibun.find() && hasDroppableJibunTail(text.substring(jibun.end()))) {
            return new NoticeAddress(text.substring(0, jibun.end()), sido, sigungu, eupMyeon, locality);
        }
        return this;
    }

    private static boolean hasDroppableJibunTail(String tail) {
        var suffix = JIBUN_SUFFIX.matcher(tail);
        String afterSuffix = suffix.find() ? tail.substring(suffix.end()) : tail;
        return TRAILING_NAME.matcher(afterSuffix).find()
                && JIBUN_DISTRICT_OR_BLOCK.matcher(afterSuffix).find()
                && !JIBUN_TAIL_DISQUALIFIER.matcher(afterSuffix).find();
    }

    /** 도로명 건물번호나 지번 하나로 끝나는 주소입니다. 블록·동까지만 있으면 대표 지점만 나오므로 조회하지 않습니다. */
    boolean specific() {
        return ENDS_WITH_NUMBER.matcher(text).find() && NUMBERED.matcher(text).results().count() == 1;
    }

    /**
     * 응답이 같은 시·군·구인지 확인합니다. 공고는 화성시·용인시처럼 일반구가 있는 시도 시까지만 적기도 하므로,
     * 공고에 구가 없을 때만 응답의 구를 허용합니다. 공고에 적힌 구가 응답에 없거나 다르면 같은 곳으로 보지 않습니다.
     */
    boolean sameSigungu(NoticeAddress found) {
        return sigungu != null && found.sigungu != null && (sigungu.equals(found.sigungu)
                || (sigungu.endsWith("시") && found.sigungu.startsWith(sigungu + " ")));
    }

    /** 시·도와 시·군·구를 뺀 나머지 주소입니다. */
    String withinSigungu() {
        String rest = sido == null ? text : text.substring(sido.length()).strip();
        return sigungu == null ? rest : rest.substring(sigungu.length()).strip();
    }

    /** 도로명 건물번호나 지번이 들어 있는지 확인합니다. */
    boolean numbered() {
        return NUMBERED.matcher(text).find();
    }

    /** 동·번호·블록을 둘 이상 나열한 주소입니다. 한 좌표가 공고 전체를 대표할 수 없습니다. */
    boolean listsSeveralPlaces() {
        return distinct(LOCALITIES, text) > 1 || distinct(NUMBERED, text) > 1 || listsSeveralBlocks(text);
    }

    /** 이름이나 주소가 블록·단지를 둘 이상 나열하는지 확인합니다. */
    static boolean listsSeveralBlocks(String text) {
        return SHARED_UNIT.matcher(text).find() || distinct(NUMBER_BEFORE_BLOCK, text) > 1
                || distinct(BLOCKS, NUMBER_BEFORE_BLOCK.matcher(text).replaceAll("")) > 1;
    }

    private static long distinct(Pattern pattern, String text) {
        return pattern.matcher(text).results().map(MatchResult::group).distinct().count();
    }

    private static String find(Pattern pattern, String text, int group) {
        var matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(group) : null;
    }

    private static String normalize(String raw) {
        String text = withoutBrackets(raw).replaceAll("(\\d)\\s*-\\s*(\\d)", "$1-$2");
        int space = text.indexOf(' ');
        String first = space < 0 ? text : text.substring(0, space);
        text = SIDO_FULL_NAMES.getOrDefault(first, first) + text.substring(first.length());
        // 연속한 공백은 위에서 한 칸으로 줄었습니다.
        while (true) {
            String next = withoutTrailingMarks(text)
                    .replaceAll("(\\d|번지| )(?:외|등)(?: ?\\d+ ?필지)?$", "$1")
                    .replaceAll("(\\d|번지| )(?:일원|일대|일부|지상|지하)$", "$1")
                    .replaceAll("(\\d) ?번지$", "$1");
            if (next.equals(text)) {
                // '테헤란로10일원'처럼 접미 표현을 떼어야 번호로 끝나는 주소가 있어 마지막에 맞춥니다.
                return spacedLikeKakao(text);
            }
            text = next;
        }
    }

    /**
     * 카카오와 같은 띄어쓰기로 맞춥니다. '창훈로 20번길 21'은 도로명을 붙이고, '오리로1165'는 번호를 띄웁니다.
     * '신길10 재정비촉진구역', '구로1 재개발'처럼 도로명이 아닌 구역·사업 이름은 그대로 둡니다.
     * '로'로 끝나는 이름은 '구로'처럼 두 글자일 때만 구역 이름으로 보고, '테헤란로10 재건축구역'은 도로명으로 읽습니다.
     */
    private static String spacedLikeKakao(String text) {
        return text.replaceAll("(?<=[가-힣0-9]로) (?=\\d{1,4}(?:번길|길)(?: |$))", "")
                .replaceAll("(?<=[가-힣0-9]{2}로)(?=\\d{1,5}(?:-\\d{1,5})?(?:[ ,]|$))", " ")
                .replaceAll("(?<=[가-힣0-9][로길])(?!\\d{1,5} [가-힣]{0,20}(?:구역|지구|재개발|재건축|정비사업))"
                        + "(?=\\d{1,5}(?:-\\d{1,5})?(?:[ ,]|$))", " ");
    }

    private static String withoutTrailingMarks(String text) {
        int end = text.length();
        while (end > 0 && ",. ".indexOf(text.charAt(end - 1)) >= 0) {
            end--;
        }
        return text.substring(0, end);
    }

    static String withoutBrackets(String raw) {
        return raw.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ").replaceAll("\\s+", " ").strip();
    }
}
