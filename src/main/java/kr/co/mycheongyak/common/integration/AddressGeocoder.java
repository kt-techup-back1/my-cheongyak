package kr.co.mycheongyak.common.integration;

import java.math.BigDecimal;

/** 공고 주소를 단지 하나의 검증한 좌표로 바꾸는 외부 조회 계약입니다(#256). */
public interface AddressGeocoder {
    /** 조회할 설정이 있는지 알려 줍니다. false이면 {@link #locate}를 부르지 않습니다. */
    boolean configured();

    Result locate(Query query);

    /**
     * @param sido    공고 지역의 시·도 정식 이름(예: 서울특별시). 주소의 시·도가 다르면 채택하지 않습니다
     * @param address 원천 주소 원문
     * @param name    주소로 찾지 못할 때 쓰는 단지 이름. 없으면 null
     */
    record Query(String sido, String address, String name) { }

    sealed interface Result {
        /**
         * 좌표는 저장 열과 같은 소수 6자리입니다.
         *
         * @param source 좌표를 준 제공자. 나중에 그 제공자의 좌표만 골라 지우거나 바꾸는 데 씁니다
         */
        record Located(BigDecimal latitude, BigDecimal longitude, String source) implements Result { }

        /** 정상 응답을 받았지만 위치를 하나로 정하지 못했습니다. 같은 주소를 바로 다시 조회해도 결과가 같습니다. */
        record Unresolved(String source) implements Result { }

        /** 응답을 받지 못했습니다. QUOTA_EXCEEDED이면 이어서 조회해도 실패합니다. */
        enum Unavailable implements Result { LOOKUP_FAILED, QUOTA_EXCEEDED }
    }
}
