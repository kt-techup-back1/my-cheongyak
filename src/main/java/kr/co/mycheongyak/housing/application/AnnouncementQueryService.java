package kr.co.mycheongyak.housing.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.persistence.AnnouncementRepository;
import kr.co.mycheongyak.housing.persistence.NoticeHousingModel;
import kr.co.mycheongyak.housing.web.AnnouncementDetail;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

@Service
public class AnnouncementQueryService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final AnnouncementRepository repository;

    public AnnouncementQueryService(AnnouncementRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AnnouncementDetail getAnnouncement(long id) {
        var notice = repository.findById(id).orElseThrow(ApiException::resourceNotFound);
        var supplies = notice.supplies().stream()
                .map(it -> new AnnouncementDetail.Supply(it.id().toString(), it.type())).toList();
        var complexes = notice.complexes().stream()
                .map(it -> new AnnouncementDetail.Complex(it.id().toString(), it.name(), it.address(),
                        it.associationStatus(), models(notice.models(), it.id()))).toList();
        var schedules = notice.schedules().stream()
                .map(it -> new AnnouncementDetail.Schedule(it.id().toString(), Objects.toString(it.supplyId(), null),
                        it.type(), it.startsOn(), it.endsOn(), it.area())).toList();
        var missingFields = notice.missingFields().stream()
                .map(it -> new AnnouncementDetail.MissingField(it.field(), it.cause())).toList();
        var evidence = notice.cancellationEvidence();
        String cancellationUrl = null;
        if ("CANCELED_CONFIRMED".equals(notice.sourceStatus()) && evidence != null) {
            cancellationUrl = publicLink(evidence.get("officialUrl"));
        }
        return new AnnouncementDetail(notice.id().toString(), notice.title(), notice.region(), notice.noticeDate(),
                publicLink(notice.officialUrl()), notice.sourceStatus(),
                supplies.stream().map(AnnouncementDetail.Supply::type).toList(),
                notice.updatedAt().atZoneSameInstant(SEOUL).toOffsetDateTime(), notice.revision(),
                notice.lastSeenAt().atZoneSameInstant(SEOUL).toOffsetDateTime(), notice.sourceAddress(), cancellationUrl,
                complexes, models(notice.models(), null), supplies, schedules, missingFields);
    }

    private static List<AnnouncementDetail.HousingModel> models(List<NoticeHousingModel> models, Long complexId) {
        return models.stream().filter(model -> Objects.equals(model.noticeComplexId(), complexId))
                .map(model -> new AnnouncementDetail.HousingModel(model.id().toString(), model.name(),
                        model.exclusiveAreaM2(), model.topPriceWon(), model.specialHouseholdTotal(),
                        model.quantities().stream().map(it -> new AnnouncementDetail.Quantity(it.supplyId().toString(),
                                it.householdCount(), it.status())).toList())).toList();
    }

    private static String publicLink(Object value) {
        if (!(value instanceof String link)) {
            return null;
        }
        try {
            URI uri = URI.create(link);
            if (uri.getHost() != null && uri.getUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
                return link;
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid stored source links are omitted from the public response.
        }
        return null;
    }

    /**
     * TODO [공고 2] 공고, 공급, 선택 주택형과 수량·일정을 동일 스냅샷으로 읽는다.
     * 다른 공고 소속 또는 확인된 공급 연결이 없는 주택형은 RESOURCE_NOT_FOUND.
     * AnnouncementListTest의 소속·버전 확인을 실제 구현으로 교체한다.
     */
    public EligibilitySource requireEligibilitySource(long announcementId, long supplyId, Long housingModelId) {
        throw ApiException.notImplemented();
    }
}
