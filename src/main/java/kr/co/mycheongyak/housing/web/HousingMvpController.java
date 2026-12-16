package kr.co.mycheongyak.housing.web;

import jakarta.servlet.http.HttpServletRequest;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.common.ApiInput;
import kr.co.mycheongyak.common.dev.ScaffoldingProfiles;
import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.common.web.ContractJsonRequest;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceAssumptions;
import kr.co.mycheongyak.housing.application.HousingMvpContract.FinanceResult;
import kr.co.mycheongyak.housing.application.HousingMvpContract.MapPins;
import kr.co.mycheongyak.housing.application.HousingMvpService;
import kr.co.mycheongyak.housing.application.HousingMvpService.MapQuery;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.node.StringNode;

import java.math.BigDecimal;
import java.util.Set;

/** 지도 검색 범위와 자금 가정을 검증합니다. */
@RestController
@RequestMapping("/api/v1/announcements")
@Profile(ScaffoldingProfiles.DEVELOPMENT)
class HousingMvpController {
    private static final Set<String> MAP_PARAMETERS = Set.of("keyword", "region", "districtCode", "housingType",
            "recruitmentType", "supplyType", "minExclusiveAreaM2", "maxExclusiveAreaM2", "receiptStatus", "bbox");

    private final HousingMvpService housing;
    private final RequestSchemaValidator schemas;
    private final ContractJsonRequest input;

    HousingMvpController(HousingMvpService housing, RequestSchemaValidator schemas, ContractJsonRequest input) {
        this.housing = housing;
        this.schemas = schemas;
        this.input = input;
    }

    @GetMapping("/map")
    MapPins listAnnouncementMapPins(HttpServletRequest request) {
        ApiInput.queryKeys(request, MAP_PARAMETERS, Set.of("bbox"));
        String region = ApiInput.queryValue(request, "region");
        String code = ApiInput.queryValue(request, "districtCode");
        String keyword = ApiInput.queryValue(request, "keyword");
        if ((region != null && !Set.of("SEOUL", "GYEONGGI").contains(region))
                || (code != null && !code.matches("[0-9]{5}"))
                || (keyword != null && keyword.codePointCount(0, keyword.length()) > 80)) {
            throw ApiException.invalidRequest();
        }
        String housingType = option(request, "housingType", "HousingType");
        String recruitmentType = option(request, "recruitmentType", "RecruitmentType");
        String supplyType = option(request, "supplyType", "SupplyType");
        String receiptStatus = option(request, "receiptStatus", "ReceiptStatus");
        var min = number(ApiInput.queryValue(request, "minExclusiveAreaM2"));
        var max = number(ApiInput.queryValue(request, "maxExclusiveAreaM2"));
        if ((min != null && min.signum() < 0) || (max != null && max.signum() < 0)
                || (min != null && max != null && min.compareTo(max) > 0)) {
            throw ApiException.invalidRequest();
        }
        String[] bounds = ApiInput.queryValues(request, "bbox");
        if (bounds == null || bounds.length != 4) {
            throw ApiException.invalidRequest();
        }
        BigDecimal west = number(bounds[0]);
        BigDecimal south = number(bounds[1]);
        BigDecimal east = number(bounds[2]);
        BigDecimal north = number(bounds[3]);
        ApiInput.bounds(west, south, east, north);
        return housing.listMapPins(new MapQuery(keyword, region, code, housingType, recruitmentType, supplyType,
                min, max, receiptStatus, west, south, east, north));
    }

    @PostMapping("/{announcementId}/housing-models/{modelId}/finance")
    FinanceResult estimateFinances(@PathVariable String announcementId, @PathVariable String modelId,
                                   HttpServletRequest request) {
        return housing.estimateFinances(ApiInput.id(announcementId), ApiInput.id(modelId),
                input.read(request, FinanceAssumptions.class));
    }

    private String option(HttpServletRequest request, String name, String schema) {
        String raw = ApiInput.queryValue(request, name);
        if (raw != null) {
            schemas.validate(schema, StringNode.valueOf(raw));
        }
        return raw;
    }

    private static BigDecimal number(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException ex) {
            throw ApiException.invalidRequest();
        }
    }
}
