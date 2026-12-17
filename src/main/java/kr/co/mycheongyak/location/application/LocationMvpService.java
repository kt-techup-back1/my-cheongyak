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
        // TODO(김한욱, #190): 단지 주변의 생활시설 목록을 돌려줍니다.
        //   - 검증된 단지 좌표로 사각 범위 후보를 읽고(findCandidates), 직선거리(하버사인) 1,500m 안만 남깁니다.
        //   - 좌표가 없는 단지는 LOCATION_UNCONFIRMED입니다. 동 중심점 같은 값으로 대신하지 않습니다.
        throw ApiException.notImplemented();
    }

    public WalkingResult walkingRoute(long announcementId, long complexId, long facilityId) {
        announcements.requireComplexLocation(announcementId, complexId);
        // TODO(김한욱, #190): 단지에서 시설까지의 실제 도보 경로를 확인합니다.
        //   - 공고·단지·시설 소속과 좌표를 확인한 뒤 카카오 도보 API를 호출합니다. 좌표가 없으면 호출하지 않습니다.
        //   - 600초 이하는 MET, 601초부터 NOT_MET입니다.
        //   - 타임아웃·오류·TOO_FAR_AWAY(HTTP 200)는 ROUTE_FAILED, 호출 한도 소진은 QUOTA_PARTIAL입니다. 실패를 NOT_MET으로 바꾸지 않습니다.
        //   - 약관이 허용하지 않는 경로는 캐시에 저장하지 않습니다.
        throw ApiException.notImplemented();
    }
}
