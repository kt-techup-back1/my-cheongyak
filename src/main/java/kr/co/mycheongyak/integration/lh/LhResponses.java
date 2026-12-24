package kr.co.mycheongyak.integration.lh;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * LH 공고 API(일반·사전청약) 응답 본문에서 성공 코드·데이터셋 행·전체 건수를 꺼내는 공용 함수 모음입니다.
 *
 * <h2>왜 필요한가</h2>
 * LH 응답은 최상위가 배열이고 그 안에 {@code dsSch}·{@code dsList}·{@code resHeader} 같은 데이터셋이 중첩됩니다.
 * HTTP 200이어도 {@code SS_CODE}로 실패를 알리므로(07 MVP 구현명세 §5) 일반·사전청약 Client가 같은 판정을 써야 합니다.
 *
 * <h2>호출 관계와 하지 않는 일</h2>
 * {@link LhClient}·{@code integration.lhpresubscription.LhPresubscriptionClient}와
 * {@link LhMapper}·{@code integration.lhpresubscription.LhPresubscriptionMapper}가 호출합니다.
 * 필드 값의 의미 해석·정규화는 하지 않습니다(각 Mapper 책임).
 *
 * <h2>주의</h2>
 * 데이터셋 위치가 바뀌어도 동작하도록 중첩 구조를 깊이 우선으로 훑습니다. 같은 필드가 여러 번 나오면 첫 값만 씁니다.
 */
public final class LhResponses {
    private static final String SUCCESS_CODE = "Y";
    private static final String LIST_DATASET = "dsList";

    private LhResponses() {
    }

    /**
     * 본문 어딘가의 {@code SS_CODE}가 {@code Y}인지 확인합니다.
     *
     * @param root 응답 본문. null 허용
     * @return 성공 코드가 있으면 true
     */
    public static boolean isSuccess(JsonNode root) {
        return root != null && SUCCESS_CODE.equals(findText(root, "SS_CODE"));
    }

    /**
     * 목록 응답의 {@code dsList} 행을 모두 모읍니다.
     *
     * @param root 응답 본문
     * @return 목록 행. 없으면 빈 목록(범위를 넘는 페이지 등)
     */
    public static List<JsonNode> listRows(JsonNode root) {
        return dataset(root, LIST_DATASET);
    }

    /**
     * 이름이 같은 데이터셋 배열의 행을 모두 모읍니다. 상세·공급 응답의 {@code dsSbd}·{@code dsSplScdl}·
     * {@code dsList01} 같은 데이터셋을 Mapper가 읽을 때 씁니다.
     *
     * @param root 응답 본문. null 허용
     * @param name 데이터셋 이름(예: {@code dsList01})
     * @return 데이터셋 행. 없으면 빈 목록
     */
    public static List<JsonNode> dataset(JsonNode root, String name) {
        List<JsonNode> rows = new ArrayList<>();
        collectArray(root, name, rows, false);
        return rows;
    }

    /**
     * 상세·공급 데이터셋을 엄격하게 읽습니다. 본문이 없거나 키가 없으면 빈 목록이지만,
     * 키가 있는데 배열이 아닌 값(객체·문자열·null 등)이면 읽을 수 없는 형식으로 보고 예외를 던집니다.
     * 정상 빈 배열과 깨진 응답을 구분해 깨진 응답이 빈 일정·주택형으로 저장되는 것을 막습니다.
     *
     * @param root 응답 본문. null 허용
     * @param name 데이터셋 이름
     * @return 데이터셋 행. 없으면 빈 목록
     * @throws IllegalArgumentException 키가 있는데 배열이 아닌 경우
     */
    public static List<JsonNode> strictDataset(JsonNode root, String name) {
        List<JsonNode> rows = new ArrayList<>();
        collectArray(root, name, rows, true);
        return rows;
    }

    /**
     * 목록 행의 {@code ALL_CNT}(전체 건수)를 읽습니다. 사전청약 목록은 {@code TOTALCOUNT}를 쓰므로 없으면 그것도 봅니다.
     *
     * @param root 응답 본문
     * @return 전체 건수. 없거나 숫자가 아니면 null
     */
    public static Integer allCount(JsonNode root) {
        String text = findText(root, "ALL_CNT");
        if (text == null) {
            text = findText(root, "TOTALCOUNT");
        }
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Integer.valueOf(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String findText(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        if (node.isObject()) {
            JsonNode value = node.get(field);
            if (value != null && !value.isNull() && !value.isContainer()) {
                return value.asString();
            }
        }
        for (JsonNode child : node) {
            String found = findText(child, field);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static void collectArray(JsonNode node, String field, List<JsonNode> rows, boolean strict) {
        // TODO(강영훈, #268): 깨진 dsList(객체·문자열)를 정상 빈 페이지로 처리하지 않습니다.
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            JsonNode array = node.get(field);
            if (array != null && array.isArray()) {
                array.forEach(rows::add);
                return;
            }
            if (strict && array != null) {
                throw new IllegalArgumentException("데이터셋 " + field + " 형식이 배열이 아닙니다.");
            }
        }
        for (JsonNode child : node) {
            collectArray(child, field, rows, strict);
        }
    }
}
