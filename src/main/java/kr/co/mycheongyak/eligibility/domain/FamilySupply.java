package kr.co.mycheongyak.eligibility.domain;

/** 민영 특별공급 유형별 가족 조건과 1순위 요건. */
public enum FamilySupply {
    FIRST_TIME_BUYER("SP-FIRST", "세대 전원의 과거 주택 소유 이력", true),
    NEWLYWED("SP-MARRY", "공고일 현재 혼인신고 후 7년 이내", false),
    MULTI_CHILD("SP-MULTI", "미성년 자녀 2명 이상", false),
    ELDERLY_PARENT_SUPPORT("SP-ELDER", "65세 이상 직계존속 3년 계속 부양 및 피부양자 배우자 무주택", true),
    NEWBORN("SP-NEW", "2세 생일 이내 자녀", true);

    private final String code;
    private final String label;
    private final boolean requiresFirstRank;

    FamilySupply(String code, String label, boolean requiresFirstRank) {
        this.code = code;
        this.label = label;
        this.requiresFirstRank = requiresFirstRank;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    boolean requiresFirstRank() {
        return requiresFirstRank;
    }

    public boolean requiresHead(boolean unregulated) {
        // 노부모 부양은 1순위와 별개로 신청자가 세대주여야 한다.
        return this == ELDERLY_PARENT_SUPPORT || (requiresFirstRank && !unregulated);
    }

    public boolean requiresRecentWinCheck(boolean unregulated) {
        return requiresFirstRank && !unregulated;
    }

    public static FamilySupply from(String type) {
        for (var supply : values()) {
            if (supply.name().equals(type)) {
                return supply;
            }
        }
        return null;
    }
}
