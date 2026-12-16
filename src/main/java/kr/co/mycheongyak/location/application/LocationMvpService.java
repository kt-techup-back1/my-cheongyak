package kr.co.mycheongyak.location.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementQueryService;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityList;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResult;
import kr.co.mycheongyak.location.application.LocationMvpContract.NearbyFacility;
import kr.co.mycheongyak.location.application.LocationMvpContract.Point;
import kr.co.mycheongyak.location.persistence.Facility;
import kr.co.mycheongyak.location.persistence.FacilityRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

/** 시설 후보와 도보 조회의 구현 시작점입니다. 위치가 미확인인 경우 후보 충족으로 분류하지 않습니다. */
@Service
public class LocationMvpService {
    private final AnnouncementQueryService announcements;

    private final FacilityRepository facilities;

    public LocationMvpService(AnnouncementQueryService announcements, FacilityRepository facilities) {
        this.announcements = announcements;
        this.facilities = facilities;
    }

    /** 확인된 시설 좌표의 후보 조회입니다. 거리 계산·후보 탈락·정렬은 호출자 정책으로 남깁니다. */
    public List<NearbyFacility> findCandidates(FacilityCategory category, BigDecimal south, BigDecimal north,
                                               BigDecimal west, BigDecimal east) {
        return facilities.findCandidates(Facility.Category.valueOf(category.name()), south, north, west, east).stream()
                .map(row -> new NearbyFacility(Long.toString(row.id()), row.name(), category,
                        new Point(row.longitude(), row.latitude()), null))
                .toList();
    }

    public FacilityList listFacilities(long announcementId, long complexId, FacilityCategory category) {
        announcements.requireComplexLocation(announcementId, complexId);
        // TODO(김한욱, #190): 공고에 속한 검증 단지 좌표로 범위 후보를 확인한 뒤 실제 직선거리와 조회 한계를 적용합니다.
        throw ApiException.notImplemented();
    }

    public WalkingResult walkingRoute(long announcementId, long complexId, long facilityId) {
        announcements.requireComplexLocation(announcementId, complexId);
        // TODO(김한욱, #190): 소속·좌표 확인 이후 도보 공급자를 호출하고 실패·쿼터·정상 경로를 구분합니다.
        // TODO(김한욱, #190): 저장이 허용된 경로만 캐시에 보존하고 검증된 600초 경계를 사용합니다.
        throw ApiException.notImplemented();
    }
}
