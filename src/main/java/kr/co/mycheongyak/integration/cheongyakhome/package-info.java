/**
 * 청약홈(공공데이터) 공고를 가져오는 외부 연동 패키지입니다. 담당: 강영훈(공고 수집). 클래스 뼈대만 있고 로직은 미구현입니다.
 *
 * <h2>왜 integration 패키지를 따로 두나요?</h2>
 * 외부 API의 응답 형식·오류·재시도 같은 사정은 자주 바뀝니다. 이를 housing 도메인과 분리해 두면, 외부 형식이 바뀌어도
 * housing은 정해진 입력({@code AnnouncementImportService.AnnouncementBatch})만 받으면 됩니다.
 * 흐름: 외부 호출(Client) → 우리 형식으로 변환(Mapper) → 저장 요청(SyncJob → AnnouncementImportService).
 *
 * <h2>주의</h2>
 * <ul>
 *   <li>공공 API 키는 환경변수로만 받고 코드·로그·테스트 Fixture에 넣지 않습니다.</li>
 *   <li>테스트는 실제 외부 API를 부르지 않고 대역(가짜 응답, fixtures/s06.json)을 씁니다. 외부 장애가 CI를 깨뜨리지 않게 하기 위해서입니다.</li>
 *   <li>응답이 일부만 왔거나(부분 실패) 범위 밖이면 기존 공고를 누락 처리하지 않습니다. 자세한 상태 전이는 AnnouncementImportService 설명 참고.</li>
 * </ul>
 *
 * <h2>구현 순서</h2>
 * {@code CheongyakHomeClient} → {@code CheongyakHomeMapper} → {@code AnnouncementSyncJob} 순입니다. 할 일은 각 메서드 안에 있습니다.
 * 외부 호출은 대역으로 바꾸고 {@code AnnouncementSyncTest}(fixtures/s06.json)로 부분 실패와 중복을 검증합니다.
 */
package kr.co.mycheongyak.integration.cheongyakhome;
