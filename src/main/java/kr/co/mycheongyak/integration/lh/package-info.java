/**
 * LH <strong>일반</strong> 분양·임대 공고 원천의 요청·정규화 경계입니다.
 *
 * <h2>왜 일반과 사전청약을 나누나요?</h2>
 * 공공데이터포털에서 LH 공고 API는 일반 청약 3종과 사전청약 3종이 서로 다른 서비스입니다.
 * 엔드포인트·요청 파라미터·응답 필드가 달라서 한 Client에 섞으면 누락 판정·매핑 오류가 나기 쉽습니다.
 * 일반은 이 패키지({@code integration.lh}), 사전청약은 {@code integration.lhpresubscription}에 둡니다.
 *
 * <h2>대상 오퍼레이션(일반)</h2>
 * {@code lhLeaseNoticeInfo1}(목록) · {@code lhLeaseNoticeDtlInfo1}(상세) · {@code lhLeaseNoticeSplInfo1}(공급).
 * 핵심 MVP(#189) 수집·보강 범위는 07 MVP 구현명세 §4·§5와 docs/MVP_EXTERNAL_API_RESEARCH.md에
 * 확정된 이 3종입니다.
 *
 * <h2>흐름에서의 위치</h2>
 * {@code ManualAnnouncementSyncService}의 {@code MYHOME} 파이프라인 안에서 보강·LH 단독 주거 보완 단계로 호출됩니다.
 * 흐름: {@code LhClient} → {@code LhMapper} → 공고 도메인({@code AnnouncementImportService} 등).
 * 공고 저장·청약홈/마이홈 교차 매칭·ID 보존은 housing 공개 계약을 쓰며, 이 패키지에서 DB를 직접 쓰지 않습니다.
 *
 * <h2>주의</h2>
 * <ul>
 *   <li>서비스 키는 환경변수로만 받고 코드·로그·Fixture에 넣지 않습니다. 키가 비어 있어도 앱은 시작되어야 합니다.</li>
 *   <li>테스트는 실제 LH API를 부르지 않고 대역(가짜 응답)을 씁니다.</li>
 *   <li>LH 장애 시 마이홈 저장본을 롤백하지 않습니다(07 §4 장애 격리).</li>
 *   <li>사전청약 API({@code lhLeaseNoticeBfh*})는 이 패키지에 넣지 않습니다.</li>
 * </ul>
 */
package kr.co.mycheongyak.integration.lh;
