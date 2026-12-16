package kr.co.mycheongyak.housing.application;

import java.util.Objects;
import java.util.UUID;

/** 수집 요청을 시작한 워커의 실행권입니다. 외부 API에 이 값을 전달하지 않습니다. */
public record ManualImportRun(long requestId, UUID token) {
    public ManualImportRun {
        Objects.requireNonNull(token);
        if (requestId <= 0) {
            throw new IllegalArgumentException("수집 요청 ID가 필요합니다.");
        }
    }

    @Override
    public String toString() {
        return "ManualImportRun[requestId=" + requestId + "]";
    }

    public enum Stage {
        APPLYHOME_MAIN(true, "청약홈", "CHEONGYAKHOME"),
        APPLYHOME_REMAINING(true, "CHEONGYAKHOME_REMAINING"),
        APPLYHOME_OPTIONAL(true, "CHEONGYAKHOME_OPTIONAL"),
        MYHOME_MAIN(true, "MYHOME"),
        LH_NEW(true, "LH"),
        LH_DETAIL(false, "LH"),
        LH_SUPPLY(false, "LH");

        private final boolean required;
        private final java.util.Set<String> sources;

        Stage(boolean required, String... sources) {
            this.required = required;
            this.sources = java.util.Set.of(sources);
        }

        public boolean accepts(String source) {
            return sources.contains(source);
        }

        public boolean required() {
            return required;
        }

        public boolean applyHome() {
            return switch (this) {
                case APPLYHOME_MAIN, APPLYHOME_REMAINING, APPLYHOME_OPTIONAL -> true;
                case MYHOME_MAIN, LH_NEW, LH_DETAIL, LH_SUPPLY -> false;
            };
        }
    }
}
