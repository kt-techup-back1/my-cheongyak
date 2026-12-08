package kr.co.mycheongyak.common.dev;

public final class ScaffoldingProfiles {
    public static final String DEVELOPMENT = "(local | shared-dev | development | test) & !demo";
    public static final String DOCUMENTATION = "(" + DEVELOPMENT + ") | demo";

    private ScaffoldingProfiles() { }
}
