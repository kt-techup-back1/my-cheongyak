package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AcquisitionReason;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.AssetKind;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HousingKind;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.EnumSet;

import static kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption.APPLIES;
import static kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption.DOES_NOT_APPLY;
import static kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption.UNKNOWN;

/** 주택공급규칙 제53조. 한 예외가 확인되면 다른 예외의 증빙 누락과 관계없이 인정한다. */
record Article53(LocalDate date, Purpose purpose, Integer priceYear) {
    enum Purpose { GENERAL, ELDER_SUPPORT, PUBLIC_RENTAL, DEPENDENT }

    Exemption evaluate(HomeFacts home, Integer count, boolean ascendant, LocalDate birth, Boolean previouslyOwned) {
        if (home.assetKind() == null || home.housingKind() == HousingKind.OFFICETEL) {
            return UNKNOWN;
        }
        var outcomes = EnumSet.noneOf(Exemption.class);
        if (ascendant && purpose == Purpose.GENERAL) {
            outcomes.add(birth == null ? UNKNOWN : decision(!birth.plusYears(60).isAfter(date)));
        }
        if (home.exclusiveAreaM2() == null || home.exclusiveAreaM2().signum() <= 0) {
            return outcomes.contains(APPLIES) ? APPLIES : UNKNOWN;
        }
        if (count == null || count == 1) {
            if (atMost(home, 20)) {
                outcomes.add(count == null ? UNKNOWN : APPLIES);
            }
            if (purpose != Purpose.PUBLIC_RENTAL) {
                var cheap = smallAndCheap(home);
                outcomes.add(count == null && cheap == APPLIES ? UNKNOWN : cheap);
            }
        }
        outcomes.add(rural(home));
        outcomes.add(acquisition(home, previouslyOwned));
        if (outcomes.contains(APPLIES)) {
            return APPLIES;
        }
        return outcomes.contains(UNKNOWN) ? UNKNOWN : DOES_NOT_APPLY;
    }

    // 제9호. 도시형생활주택은 일반 아파트 기준에서 제외한다.
    Exemption smallAndCheap(HomeFacts home) {
        if (home.housingKind() == null || home.housingKind() == HousingKind.OTHER
                || home.housingKind() == HousingKind.OFFICETEL || home.exclusiveAreaM2() == null) {
            return UNKNOWN;
        }
        boolean apartment = home.housingKind() == HousingKind.APARTMENT;
        if (!atMost(home, apartment ? 60 : 85)) {
            return DOES_NOT_APPLY;
        }
        return apartment ? officialPrice(home, 160_000_000, 100_000_000)
                : officialPrice(home, 500_000_000, 300_000_000);
    }

    private Exemption officialPrice(HomeFacts home, long metro, long other) {
        if (priceYear == null || home.officialPriceBaseYear() == null
                || home.officialPriceBaseYear().intValue() != priceYear || home.officialPriceWon() == null
                || home.locatedInMetroArea() == null) {
            return UNKNOWN;
        }
        return decision(home.officialPriceWon() <= (home.locatedInMetroArea() ? metro : other));
    }

    private Exemption rural(HomeFacts home) {
        if (home.assetKind() != AssetKind.HOUSE || Boolean.TRUE.equals(home.locatedInMetroArea())
                || Boolean.FALSE.equals(home.locatedInNonUrbanOrMyeon())
                || Boolean.FALSE.equals(home.relocatedFromLocation())) {
            return DOES_NOT_APPLY;
        }
        if (home.housingKind() == null || home.housingKind() == HousingKind.OTHER) {
            return UNKNOWN;
        }
        if (home.housingKind() != HousingKind.DETACHED) {
            return DOES_NOT_APPLY;
        }
        if (home.locatedInMetroArea() == null || home.locatedInNonUrbanOrMyeon() == null
                || home.relocatedFromLocation() == null) {
            return UNKNOWN;
        }
        if (atMost(home, 85)) {
            return APPLIES;
        }
        if (home.useApprovedOn() != null) {
            if (!home.useApprovedOn().plusYears(20).isAfter(date)) {
                return APPLIES;
            }
        } else if (home.builtYear() == null || date.getYear() - home.builtYear() == 20) {
            return UNKNOWN;
        } else if (date.getYear() - home.builtYear() > 20) {
            return APPLIES;
        }
        return home.acquisitionReason() == AcquisitionReason.INHERITANCE ? UNKNOWN : DOES_NOT_APPLY;
    }

    private Exemption acquisition(HomeFacts home, Boolean previouslyOwned) {
        // 제1·3·4·7·8호의 사후 처분·외부 증빙은 프로필에서 확인할 수 없다.
        if (home.acquisitionReason() == null || home.housingKind() == HousingKind.OTHER) {
            return UNKNOWN;
        }
        return switch (home.acquisitionReason()) {
            case OTHER -> UNKNOWN;
            case INHERITANCE -> home.ownershipSharePercent() == null
                    || home.ownershipSharePercent().compareTo(BigDecimal.valueOf(100)) < 0 ? UNKNOWN : DOES_NOT_APPLY;
            case FIRST_COME_UNSOLD -> {
                Boolean original = home.acquiredFromOriginalSupply();
                yield home.assetKind() != AssetKind.PRESALE_RIGHT || original == null ? UNKNOWN : decision(original);
            }
            case JEONSE_DEPOSIT_UNRETURNED_AUCTION -> purpose == Purpose.PUBLIC_RENTAL
                    || home.assetKind() != AssetKind.HOUSE || !atMost(home, 85)
                    ? DOES_NOT_APPLY : officialPrice(home, 300_000_000, 150_000_000);
            case TENANT_LIFETIME_FIRST_PURCHASE -> tenant(home, previouslyOwned);
            default -> DOES_NOT_APPLY;
        };
    }

    private static Exemption tenant(HomeFacts home, Boolean previouslyOwned) {
        if (home.assetKind() != AssetKind.HOUSE || !atMost(home, 60) || Boolean.TRUE.equals(previouslyOwned)
                || Boolean.FALSE.equals(home.livedInBeforeAcquisitionOneYear())
                || (home.acquiredOn() != null && home.acquiredOn().getYear() != 2024)) {
            return DOES_NOT_APPLY;
        }
        if (home.housingKind() == null || previouslyOwned == null || home.acquiredOn() == null
                || home.livedInBeforeAcquisitionOneYear() == null || home.acquisitionPriceWon() == null
                || home.locatedInMetroArea() == null || home.housingKind() == HousingKind.URBAN_HOUSING) {
            return UNKNOWN;
        }
        return decision(home.housingKind() != HousingKind.APARTMENT
                && home.acquisitionPriceWon() <= (home.locatedInMetroArea() ? 300_000_000L : 200_000_000L));
    }

    private static boolean atMost(HomeFacts home, int limit) {
        return home.exclusiveAreaM2().compareTo(BigDecimal.valueOf(limit)) <= 0;
    }

    private static Exemption decision(boolean met) {
        return met ? APPLIES : DOES_NOT_APPLY;
    }
}
