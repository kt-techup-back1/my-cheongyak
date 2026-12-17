package kr.co.mycheongyak.integration.lh;

import org.springframework.stereotype.Component;

/**
 * LH <strong>일반</strong> 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * LH JSON 필드명·단위·유형별 주소 칸이 마이홈·청약홈과 다릅니다. 외부 형식을 housing 입력으로
 * 정규화해야 저장·교차 매칭이 원천 API 변경에 흔들리지 않습니다(07 §4 유형별 주소·공급 추출).
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 {@link LhClient}, 저장은
 * {@code AnnouncementImportService} 등 housing이 합니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 * 사전청약 응답 매핑은 {@code integration.lhpresubscription}의 Mapper가 담당합니다.
 *
 * <h2>합의 필요</h2>
 * 유형별 필드 경로·비주거 필터·source 키 조합의 세부 매핑표는 구현 이슈(#189)에서
 * 실측 Fixture와 함께 확정합니다. 승인 문서에 없는 규칙은 여기서 만들지 않습니다.
 */
@Component
public class LhMapper {
}
