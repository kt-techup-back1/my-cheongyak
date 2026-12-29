package kr.co.mycheongyak.location.web;

import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityCategory;
import kr.co.mycheongyak.location.application.LocationMvpContract.FacilityList;
import kr.co.mycheongyak.location.application.LocationMvpContract.WalkingResult;
import kr.co.mycheongyak.location.application.LocationMvpService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 단지와 시설의 공개 ID 형식을 검증합니다. 실제 소속 확인은 위치 서비스가 수행합니다. */
@RestController
@RequestMapping("/api/v1/announcements/{announcementId}/complexes/{complexId}/facilities")
@Profile(ScaffoldingProfiles.GUEST_ANALYSIS)
class LocationMvpController {
    private final LocationMvpService locations;

    LocationMvpController(LocationMvpService locations) {
        this.locations = locations;
    }

    @GetMapping
    FacilityList listNearbyFacilities(@PathVariable String announcementId, @PathVariable String complexId,
                                     @RequestParam(required = false) FacilityCategory category) {
        return locations.listFacilities(ApiInput.id(announcementId), ApiInput.id(complexId), category);
    }

    @GetMapping("/{facilityId}/walking-route")
    WalkingResult getWalkingRoute(@PathVariable String announcementId, @PathVariable String complexId,
                                  @PathVariable String facilityId) {
        return locations.walkingRoute(ApiInput.id(announcementId), ApiInput.id(complexId), ApiInput.id(facilityId));
    }
}
