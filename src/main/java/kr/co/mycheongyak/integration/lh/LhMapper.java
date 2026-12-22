package kr.co.mycheongyak.integration.lh;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.lh.LhClient.NoticeKey;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * LH <strong>일반</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * LH JSON 필드명·단위·유형별 주소 칸이 마이홈·청약홈과 다릅니다. 외부 형식을 housing 입력으로
 * 정규화해야 저장·교차 매칭이 원천 API 변경에 흔들리지 않습니다(07 MVP 구현명세 §4).
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 수집 단계({@link LhClient} 응답을 넘기는 쪽),
 * 저장은 {@code AnnouncementImportService} 등 housing이 합니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 * 비주거 필터({@code UPP_AIS_TP_CD}·{@code 가정어린이집} 제외)와 후보 매칭·확정 근거 판정은 수집 단계와
 * 계보 서비스의 책임이라 여기서 하지 않습니다.
 * 사전청약 응답 매핑은 {@code integration.lhpresubscription}의 Mapper가 담당합니다.
 * 주택형·일정·날짜·세대수처럼 두 원천이 함께 쓰는 변환은 {@link LhMapperSupport}에 모읍니다.
 *
 * <h2>입력 데이터셋</h2>
 * 목록 행은 분양임대공고조회 명세(공공데이터포털 15058530)의 {@code dsList} 행 1건,
 * 상세 본문은 분양임대공고별상세정보조회 명세(15057999)의 {@code dsSbd}·{@code dsSplScdl},
 * 공급 본문은 분양임대공고별공급정보조회 명세(15056765)의 {@code dsList01}부터 {@code dsList03}입니다.
 * 상세·공급 본문이 없으면(신규 등록 단계) 목록 정보만으로 변환합니다.
 *
 * <h2>합의 필요</h2>
 * <ul>
 *   <li>주택 분류({@code housingClassification})의 LH 매핑표는 승인 문서에 없어 {@code UNKNOWN}을 유지합니다.</li>
 *   <li>{@link SourceKey}는 이슈 #189의 {@code (LH, panId, region)} 표기를 따라
 *       {@code (PAN_ID, 지역)}으로 만듭니다. 원천 식별자 통일(#162)이 확정되면 조정합니다.</li>
 *   <li>주택형의 단지 구분 키와 일정 구분별 {@code event_key} 규칙은 이 변환의 규칙을 기준으로 하며,
 *       실측 표본으로 확정할 때 함께 바꿉니다.</li>
 *   <li>임대보증금·월임대료는 {@code Model}에 자리가 없고 LH 값은 {@code "공고문 참조"}가 많아 매핑하지 않습니다(07 §4).</li>
 * </ul>
 */
@Component
public class LhMapper {

    /**
     * 목록 행 1건과 상세·공급 응답 본문을 {@link Notice}로 바꿉니다.
     *
     * <p>목록에서 공고명·지역·모집공고일·공식 URL·식별 코드를 읽고, 상세에서 공급주소와 일정을,
     * 공급에서 주택형을 꺼냅니다. 상세·공급이 null이면 해당 정보는 비어 있습니다.
     * 날짜는 {@code yyyyMMdd}·{@code yyyy.MM.dd}·{@code yyyy-MM-dd}와 시각이 붙은 값을 모두 받습니다.
     * 해석할 수 없는 값은 추정하지 않고 {@code missingFields}에 사유를 남깁니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건. null이면 null 필드만으로 변환합니다
     * @param detail       상세 응답 본문. 없으면 null
     * @param supply       공급 응답 본문. 없으면 null
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, JsonNode detail, JsonNode supply) {
        List<MissingField> missingFields = new ArrayList<>();

        String panId = LhMapperSupport.textOrNull(announcement, "PAN_ID");
        String region = LhMapperSupport.toStoredRegion(
            LhMapperSupport.textOrNull(announcement, "CNP_CD_NM"));
        LocalDate noticeDate = LhMapperSupport.firstDate(announcement, missingFields, "PAN_DT", "PAN_NT_ST_DT");

        List<Model> models = LhMapperSupport.toModels(supply, missingFields);
        List<ScheduleSlot> schedules = LhMapperSupport.toSchedules(detail, missingFields, true);
        String sourceAddress = toSourceAddress(announcement, detail, supply);

        RecruitmentMetadata recruitment = new RecruitmentMetadata(
            LhMapperSupport.housingTypeOf(announcement), RecruitmentType.MAIN, null, null, panId);

        return new Notice(
            new SourceKey(panId, region),
            LhMapperSupport.textOrNull(announcement, "PAN_NM"),
            region,
            noticeDate,
            LhMapperSupport.textOrNull(announcement, "DTL_URL"),
            sourceAddress,
            "UNKNOWN",
            null,
            models,
            schedules,
            missingFields,
            recruitment);
    }

    /**
     * 목록 행에서 상세·공급 조회에 필요한 식별 코드를 꺼냅니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건
     * @return 상세·공급 요청용 공고 식별 코드
     * @throws IllegalArgumentException {@code PAN_ID}·{@code SPL_INF_TP_CD}·{@code CCR_CNNT_SYS_DS_CD}·
     *                                  {@code UPP_AIS_TP_CD} 중 하나라도 비어 있을 때
     */
    public NoticeKey toNoticeKey(JsonNode announcement) {
        return new NoticeKey(
            LhMapperSupport.textOrNull(announcement, "PAN_ID"),
            LhMapperSupport.textOrNull(announcement, "SPL_INF_TP_CD"),
            LhMapperSupport.textOrNull(announcement, "CCR_CNNT_SYS_DS_CD"),
            LhMapperSupport.textOrNull(announcement, "UPP_AIS_TP_CD"),
            LhMapperSupport.textOrNull(announcement, "AIS_TP_CD"));
    }

    /**
     * 공급주소를 유형별 원천 칸에서 꺼냅니다(07 §4-2). 상세 단지의 도로명·지번 주소가 먼저이고,
     * 없으면 공급 행의 주택정보와 시군구명을 붙입니다.
     */
    private String toSourceAddress(JsonNode announcement, JsonNode detail, JsonNode supply) {
        JsonNode complex = LhMapperSupport.firstRow(LhResponses.strictDataset(detail, "dsSbd"));
        if (complex != null) {
            String road = LhMapperSupport.joinAddress(
                LhMapperSupport.textOrNull(complex, "LGDN_ADR"),
                LhMapperSupport.textOrNull(complex, "LGDN_DTL_ADR"));
            if (road != null) {
                return road;
            }
            String lot = LhMapperSupport.joinAddress(
                LhMapperSupport.textOrNull(complex, "LCT_ARA_ADR"),
                LhMapperSupport.textOrNull(complex, "LCT_ARA_DTL_ADR"));
            if (lot != null) {
                return lot;
            }
        }
        String housingInfo = LhMapperSupport.firstSupplyAddress(supply);
        if (housingInfo != null) {
            return housingInfo;
        }
        if ("133".equals(LhMapperSupport.textOrNull(announcement, "SPL_INF_TP_CD"))) {
            JsonNode firstSupply = LhMapperSupport.firstRow(LhResponses.strictDataset(supply, "dsList01"));
            if (firstSupply != null) {
                String remodelRoad = LhMapperSupport.textOrNull(firstSupply, "SBD_LGO_ADR");
                if (remodelRoad != null) {
                    return remodelRoad;
                }
            }
        }
        return LhMapperSupport.secondSupplyAddress(supply);
    }
}
