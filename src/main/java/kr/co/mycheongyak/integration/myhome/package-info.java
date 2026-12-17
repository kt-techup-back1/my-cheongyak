/**
 * 마이홈(공공주택 모집공고) 원천의 요청·정규화 경계입니다.
 *
 * <h2>왜 integration 패키지를 따로 두나요?</h2>
 * 외부 API의 응답 형식·오류·재시도 같은 사정은 자주 바뀝니다. housing 도메인과 분리해 두면
 * 외부 형식이 바뀌어도 housing은 정해진 입력({@code AnnouncementImportService.AnnouncementBatch})만 받으면 됩니다.
 * 흐름: {@code MyHomeClient} → {@code MyHomeMapper} → 저장 요청(수동 수집·SyncJob → AnnouncementImportService).
 *
 * <h2>대상 오퍼레이션</h2>
 * {@code HWSPR02/rsdtRcritNtcList}(공공임대 모집공고 목록). 핵심 MVP(#189)에서 청약홈 APT와 함께
 * 주 수집 원천이며, 같은 {@code MYHOME} 요청 안에서 LH 일반 3종({@code integration.lh}) 보강이 이어집니다
 * (07 MVP 구현명세 §4, ERD §5).
 *
 * <h2>주의</h2>
 * <ul>
 *   <li>공공 API 키는 환경변수로만 받고 코드·로그·테스트 Fixture에 넣지 않습니다.</li>
 *   <li>테스트는 실제 외부 API를 부르지 않고 대역(가짜 응답)을 씁니다.</li>
 *   <li>공고 키는 {@code (source=MYHOME, house_manage_no=pblancId, notice_no=region)}입니다.
 *       서울·경기 행만 남기고, 전국 다중 지역 응답은 지역별로 분리 저장합니다(ERD §5, 07 §5).</li>
 *   <li>LH 보강 장애 시 마이홈 저장본은 롤백하지 않습니다(07 §4).</li>
 * </ul>
 */
package kr.co.mycheongyak.integration.myhome;
