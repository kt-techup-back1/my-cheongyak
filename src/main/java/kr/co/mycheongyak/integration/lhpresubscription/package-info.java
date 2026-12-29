/**
 * LH <strong>사전청약</strong> 분양·임대 공고 원천의 요청·정규화 경계입니다.
 *
 * <h2>왜 일반 패키지와 분리하나요?</h2>
 * 공공데이터포털의 사전청약 API는 일반 청약({@code lhLeaseNoticeInfo1} 등)과 서비스·경로·파라미터·응답이 다릅니다.
 * 한 Client에 섞으면 목록/상세/공급 호출과 누락 판정이 섞입니다. 일반은 {@code integration.lh},
 * 사전청약은 이 패키지에 둡니다.
 *
 * <h2>대상 오퍼레이션(사전청약)</h2>
 * {@code lhLeaseNoticeBfhInfo1}(목록) · {@code lhLeaseNoticeBfhDtlInfo1}(상세) ·
 * {@code lhLeaseNoticeBfhSplInfo1}(공급). 호스트는 일반과 같은 {@code B552555}입니다.
 *
 * <h2>MVP 범위와 합의 필요</h2>
 * 핵심 MVP(#189)에 승인된 LH 수집은 <strong>일반 3종</strong>입니다(07 §4, MVP_EXTERNAL_API_RESEARCH).
 * 관리자 수동 수집은 {@code LH_PRESUBSCRIPTION} 원천으로 실행합니다(#258).
 * 정기 수집 활성화와 마이홈 파이프라인 편입 여부는 승인 문서에 없으므로 담당자와 합의 필요합니다.
 *
 * <h2>흐름에서의 위치</h2>
 * {@code LhPresubscriptionClient} → {@code LhPresubscriptionMapper} → 공고 도메인 공개 계약.
 * 공고 저장과 교차 매칭은 housing이 하며, 이 패키지에서 DB를 직접 쓰지 않습니다.
 *
 * <h2>주의</h2>
 * <ul>
 *   <li>서비스 키는 환경변수로만 받고 코드·로그·Fixture에 넣지 않습니다.</li>
 *   <li>테스트는 실제 외부 API를 부르지 않고 대역을 씁니다.</li>
 *   <li>일반 청약 API({@code lhLeaseNoticeInfo1} 등)는 {@code integration.lh}에 둡니다.</li>
 * </ul>
 */
package kr.co.mycheongyak.integration.lhpresubscription;
