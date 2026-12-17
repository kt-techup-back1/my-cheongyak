package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.MissingField;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Model;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Notice;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.ScheduleSlot;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SourceKey;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnnouncementBatchTest {
    /** 변환한 공고 데이터는 만든 뒤 원본 목록이 바뀌어도 그대로이고, 수정할 수 없는지 확인합니다. */
    @Test
    void normalizedNoticeKeepsItsOriginalEvidenceWhenTheMapperReusesItsBuffers() {
        var counts = new HashMap<String, Integer>();
        counts.put("SUPLY_HSHLDCO", 0);
        counts.put("YGMN_HSHLDCO", null);
        var model = new Model("01", "84A", null, null, null, counts);
        var areaCodes = new ArrayList<>(List.of("11"));
        var models = new ArrayList<>(List.of(model));
        var schedules = new ArrayList<ScheduleSlot>();
        var missingFields = new ArrayList<MissingField>();
        var notice = new Notice(new SourceKey("house", "notice"), "문래", "SEOUL", null, null,
                null, "PRIVATE", areaCodes, models, schedules, missingFields);

        areaCodes.clear();
        models.clear();
        schedules.add(new ScheduleSlot("added-later", "GENERAL", "PRIORITY_1_RECEIPT", null, null, null));
        missingFields.add(new MissingField("noticeDate", "added-later"));
        counts.put("SUPLY_HSHLDCO", 10);
        counts.remove("YGMN_HSHLDCO");

        assertThat(notice.housingAreaCodes()).containsExactly("11");
        assertThat(notice.models()).containsExactly(model);
        assertThat(notice.schedules()).isEmpty();
        assertThat(notice.missingFields()).isEmpty();
        assertThat(model.sourceSupplyCounts()).containsEntry("SUPLY_HSHLDCO", 0).containsEntry("YGMN_HSHLDCO", null);
        assertThatThrownBy(() -> notice.models().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> model.sourceSupplyCounts().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
