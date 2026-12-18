package kr.co.mycheongyak.integration.myhome;

import org.springframework.stereotype.Component;

/**
 * 마이홈 원천 행을 공고 도메인의 입력 record로 바꿉니다.
 *
 * <h2>왜 필요한가</h2>
 * 마이홈 필드는 청약홈·LH와 이름·단위·의미가 다릅니다({@code pblancId}, {@code houseSn}, {@code rentGtn} 등).
 * 외부 형식을 housing 입력으로 바꿔야 저장·정정 계보·지역 분리가 원천 API에 묶이지 않습니다(ERD §5, 07 §5).
 *
 * <h2>책임과 하지 않는 일</h2>
 * DB와 HTTP를 모르는 순수 변환입니다. 호출은 {@link MyHomeClient}, 저장은
 * {@code AnnouncementImportService} 등 housing이 합니다.
 * 확인하지 못한 값은 추정해서 채우지 않고 null과 누락 사유로 남깁니다.
 * 예: 매입·전세임대에서 {@code rentGtn=0}/{@code mtRntchrg=0}은 무료가 아니라 미확인 → null(07 §5).
 *
 * <h2>합의 필요</h2>
 * 시도명 → {@code SEOUL}/{@code GYEONGGI} 매핑표·두 시도 외 행 제외·{@code houseSn} 키 충돌 접미 규칙은 07 §5와 Fixture로
 * 구현 이슈(#189)에서 확정합니다. 승인 문서에 없는 규칙은 여기서 만들지 않습니다.
 */
@Component
public class MyHomeMapper {
}
