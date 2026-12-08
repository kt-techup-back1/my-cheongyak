package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.List;

/**
 * 청약홈 APT 분양정보 API를 호출해 원천 응답을 그대로 돌려줍니다. 담당: 강영훈(공고 수집). <b>현재 미구현</b>.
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
    private final RestClient http;
    private final String serviceKey;

    public CheongyakHomeClient(@Value("${my-cheongyak.cheongyakhome.base-url}") String baseUrl,
                               @Value("${my-cheongyak.cheongyakhome.service-key}") String serviceKey) {
        this.http = RestClient.builder().baseUrl(baseUrl).build();
        this.serviceKey = serviceKey;
    }

    /** 모집공고일 범위의 공고 한 페이지를 읽습니다. */
    public RawPage fetchAnnouncements(LocalDate from, LocalDate to, String region, int page) {
        // TODO(kyhdudgns113, #63): [수집 1] 모집공고일 범위(cond[RCRIT_PBLANC_DE::GTE·LTE])와 지역 조건으로 공고 API를 호출한다.
        //   지역 조건 필드는 공식 명세로 확인한다. 타임아웃·제한된 재시도를 설정하고,
        //   실패한 페이지는 빈 성공으로 바꾸지 않고 succeeded=false로 돌려준다.
        //   필터 조회의 기대 건수는 matchCount를 쓴다(totalCount는 필터 전 건수).
        throw ApiException.notImplemented();
    }

    /** 공고 하나의 주택형 한 페이지를 읽습니다. */
    public RawPage fetchModels(String houseManageNo, String noticeNo, int page) {
        // TODO(kyhdudgns113, #63): [수집 1] HOUSE_MANAGE_NO·PBLANC_NO 조건으로 주택형 API를 호출한다. 실패 처리는 공고 조회와 같다.
        throw ApiException.notImplemented();
    }

    /** 원천 한 페이지. matchCount는 응답에 없으면 null입니다. */
    public record RawPage(int page, boolean succeeded, Integer matchCount, List<JsonNode> rows) {
        public RawPage {
            rows = List.copyOf(rows);
        }
    }
}
