package kr.co.mycheongyak.eligibility.domain;

/** 문래 공고 4-2, 4-3, 4-4, 4-5, 4-6의 가족 조건. 일반공급 평가기와 구분한다. */
public enum FamilySupply {
    FIRST_TIME_BUYER("SP-FIRST", "세대 전원의 과거 주택 소유 이력", true),
    NEWLYWED("SP-MARRY", "공고일 현재 혼인신고 후 7년 이내", false),
    MULTI_CHILD("SP-MULTI", "미성년 자녀 2명 이상", false),
    ELDERLY_PARENT_SUPPORT("SP-ELDER", "65세 이상 직계존속 3년 계속 부양 및 피부양자 배우자 무주택", true),
    NEWBORN("SP-NEW", "2세 생일 이내 자녀", true);

    private final String code;
    private final String label;
    private final boolean requiresHead;

    FamilySupply(String code, String label, boolean requiresHead) {
        this.code = code;
        this.label = label;
        this.requiresHead = requiresHead;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public boolean requiresHead() {
        return requiresHead;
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
