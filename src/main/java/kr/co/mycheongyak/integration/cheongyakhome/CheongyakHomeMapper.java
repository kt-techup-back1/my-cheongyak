package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * 청약홈 원천 행을 공고 도메인의 입력 record로 바꿉니다. 담당: 강영훈(공고 수집). <b>현재 미구현</b>.
 *
 * <p>DB와 HTTP를 모르는 순수 변환이므로 저장한 원천 표본만으로 단위 테스트할 수 있습니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 */
@Component
public class CheongyakHomeMapper {
    /**
     * @param announcement 공고 API의 행 1건
     * @param models 같은 원천 키의 주택형 행
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, List<JsonNode> models) {
        // TODO(kyhdudgns113, #63): [수집 1] 원천 키·공급주소·공식 URL을 문자열 그대로 옮기고 수량·일정 슬롯을 정규화한다.
        //   HOUSE_DTL_SECD 01 → PRIVATE, 03 → NATIONAL, 그 밖은 UNKNOWN(ERD 3절).
        //   공급 수량 필드 대응과 전용면적 해석은 ERD 2절, 일정 슬롯 키는 ERD 3절 "청약홈 APT 일정 매핑"을 따른다.
        //   시작일이 없거나 날짜가 역전된 일정은 제외하고 missingFields에 사유를 남긴다.
        //   분양 최고가(LTTOT_TOP_AMOUNT)는 원천 단위를 확인한 뒤 원 단위로 바꾼다(04 기능정의서).
        throw ApiException.notImplemented();
    }
}
