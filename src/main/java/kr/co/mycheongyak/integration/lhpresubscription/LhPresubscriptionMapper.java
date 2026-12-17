package kr.co.mycheongyak.integration.lhpresubscription;

import org.springframework.stereotype.Component;

/**
 * LH <strong>사전청약</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * 사전청약 응답 필드(지구·블록·사전청약 세대수 등)는 일반 LH·청약홈과 다릅니다.
 * 외부 형식을 housing 입력으로 바꿔야 저장 계층이 API 차이에 묶이지 않습니다.
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 {@link LhPresubscriptionClient},
 * 저장은 housing이 합니다. 확인하지 못한 값은 추정하지 않고 null과 누락 사유로 남깁니다.
 * 일반 LH 매핑은 {@code integration.lh.LhMapper}가 담당합니다.
 *
 * <h2>합의 필요</h2>
 * 사전청약의 저장 {@code source}·모집 유형·MVP 포함 여부는 승인 문서(#189)에 없습니다.
 * 필드 매핑표와 Fixture는 담당자와 합의한 뒤 구현합니다.
 */
@Component
public class LhPresubscriptionMapper {
}
