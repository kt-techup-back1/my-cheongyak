package kr.co.mycheongyak.integration.lhpresubscription;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentMetadata;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecruitmentType;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import kr.co.mycheongyak.integration.lh.LhMapperSupport;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * LH <strong>사전청약</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * 사전청약 응답 필드(지구·블록·사전청약 세대수 등)는 일반 LH·청약홈과 다릅니다.
 * 외부 형식을 housing 입력으로 바꿔야 저장 계층이 API 차이에 묶이지 않습니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 {@link LhPresubscriptionClient} 응답을 넘기는 수집 단계,
 * 저장은 housing이 합니다. 확인하지 못한 값은 추정하지 않고 null과 누락 사유로 남깁니다.
 * 일반 LH 매핑은 {@code integration.lh.LhMapper}가 담당합니다.
 * 접수처 주소는 공급주소가 아니므로 {@code sourceAddress}에 넣지 않습니다.
 * 주택형·일정·날짜·세대수처럼 두 원천이 함께 쓰는 변환은 {@link LhMapperSupport}에 모읍니다.
 *
 * <h2>입력 데이터셋</h2>
 * 목록 행은 사전청약 분양임대공고조회 명세(공공데이터포털 15124599)의 {@code dsList} 행 1건,
 * 상세 본문은 같은 사전청약 상세정보조회 명세의 {@code dsSplScdl}입니다.
 * 공급 본문의 데이터셋 이름과 필드는 일반 LH 공급 명세로 실호출 확인하지 않았으므로
 * {@code dsList01}부터 {@code dsList03}의 주택형·전용면적·세대수 칸을 같은 이름으로 읽습니다.
 *
 * <h2>합의 필요</h2>
 * <ul>
 *   <li>사전청약의 저장 {@code source}·모집 유형·MVP 포함 여부는 승인 문서(#189)에 없습니다.
 *       이 변환은 {@code PAN_ID}를 {@code lhPanId}로 보존할 뿐 저장하고 저장하지 않을지는 정하지 않습니다.</li>
 *   <li>주택 분류({@code housingClassification})의 매핑표가 없어 {@code UNKNOWN}을 유지합니다.</li>
 *   <li>{@link SourceKey}는 {@code (PAN_ID, 지역)}으로 만듭니다. 원천 식별자 통일(#162)이 확정되면 조정합니다.</li>
 *   <li>공급 본문의 필드 확인과 공급주소 칸은 실측 표본으로 확정할 때 함께 바꿉니다.</li>
 * </ul>
 */
@Component
public class LhPresubscriptionMapper {

    /**
     * 목록 행 1건과 상세·공급 응답 본문을 {@link Notice}로 바꿉니다.
     *
     * <p>목록에서 공고명·게시일·공식 URL·식별 코드를 읽고, 상세에서 일정을, 공급에서 주택형을 꺼냅니다.
     * 원본 공고 식별자({@code OTXT_PAN_ID})가 자기 식별자와 다르면 정정 계보의 이전 공고로 보존합니다.
     * 상세·공급이 null이면 해당 정보는 비어 있습니다. 해석할 수 없는 값은 추정하지 않고
     * {@code missingFields}에 사유를 남깁니다.
     *
     * @param announcement 목록 {@code dsList} 행 1건. null이면 null 필드만으로 변환합니다
     * @param detail       상세 응답 본문. 없으면 null
     * @param supply       공급 응답 본문. 없으면 null
     * @return 정규화된 공고
     */
    public Notice toNotice(JsonNode announcement, JsonNode detail, JsonNode supply) {
        List<MissingField> missingFields = new ArrayList<>();

        String panId = LhMapperSupport.textOrNull(announcement, "PAN_ID");
        String region = regionOf(announcement);
        LocalDate noticeDate = LhMapperSupport.parseDateValue(
            LhMapperSupport.textOrNull(announcement, "PAN_NT_ST_DT"), "PAN_NT_ST_DT", missingFields);

        List<Model> models = LhMapperSupport.toModels(supply, missingFields);
        List<ScheduleSlot> schedules = LhMapperSupport.toSchedules(detail, missingFields, false);

        String originalPanId = LhMapperSupport.textOrNull(announcement, "OTXT_PAN_ID");
        String beforeSourceNoticeNo = originalPanId != null && !originalPanId.equals(panId) ? originalPanId : null;
        RecruitmentMetadata recruitment = new RecruitmentMetadata(
            LhMapperSupport.housingTypeOf(announcement), RecruitmentType.MAIN, null, beforeSourceNoticeNo, panId);

        return new Notice(
            new SourceKey(panId, region),
            LhMapperSupport.textOrNull(announcement, "PAN_NM"),
            region,
            noticeDate,
            LhMapperSupport.textOrNull(announcement, "DTL_URL"),
            toSourceAddress(supply),
            "UNKNOWN",
            null,
            models,
            schedules,
            missingFields,
            recruitment);
    }

    /**
     * 공급본문에서 공급주소 후보를 꺼냅니다. 공급주소 칸은 실측으로 확정하지 않았으므로
     * 일반 LH와 같은 주소 칸이 있을 때만 쓰고, 없으면 null입니다.
     */
    private String toSourceAddress(JsonNode supply) {
        String housingInfo = LhMapperSupport.firstSupplyAddress(supply);
        if (housingInfo != null) {
            return housingInfo;
        }
        return LhMapperSupport.secondSupplyAddress(supply);
    }

    /**
     * 목록의 시도 코드({@code CNP_CD})가 있으면 그것으로, 없으면 지역명으로 지역을 정합니다.
     * 사전청약 목록은 지역이 {@code 전국}인 경우가 많아 코드가 비면 원문을 그대로 둡니다.
     */
    private String regionOf(JsonNode announcement) {
        String code = LhMapperSupport.textOrNull(announcement, "CNP_CD");
        if ("11".equals(code)) {
            return "SEOUL";
        }
        if ("41".equals(code)) {
            return "GYEONGGI";
        }
        return toStoredRegion(LhMapperSupport.textOrNull(announcement, "CNP_CD_NM"));
    }

    /**
     * 원천 지역명·코드를 DB·API가 요구하는 SEOUL·GYEONGGI로 맞춥니다. 모르는 값은 그대로 둡니다.
     * 수집 단계의 지역 필터가 쓰는 진입점입니다.
     */
    static String toStoredRegion(String raw) {
        return LhMapperSupport.toStoredRegion(raw);
    }
}
