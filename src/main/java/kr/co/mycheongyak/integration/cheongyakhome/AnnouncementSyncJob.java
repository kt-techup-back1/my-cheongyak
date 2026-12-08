package kr.co.mycheongyak.integration.cheongyakhome;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.housing.application.AnnouncementImportService;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.SyncResult;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 수집 1회를 진행합니다: 페이지 조회 → 변환 → 완전성 증거 작성 → 저장 요청. 담당: 강영훈(공고 수집). <b>현재 미구현</b>.
 *
 * <p>외부 통신을 모두 끝낸 뒤 {@code AnnouncementImportService.apply}를 부릅니다. 통신 중에는 DB 트랜잭션을 열지 않습니다.
 * 수동 수집 API는 후속 MVP이므로 만들지 않습니다.
 */
@Component
public class AnnouncementSyncJob {
    private final CheongyakHomeClient client;
    private final CheongyakHomeMapper mapper;
    private final AnnouncementImportService importService;

    public AnnouncementSyncJob(CheongyakHomeClient client, CheongyakHomeMapper mapper,
                               AnnouncementImportService importService) {
        this.client = client;
        this.mapper = mapper;
        this.importService = importService;
    }

    /**
     * @param scope 이번 실행의 조회 범위
     * @param reviewedCancellations 사람이 검토한 공식 취소 근거(첫 통합은 내부 입력으로 받음)
     * @return 저장 결과 건수
     */
    public SyncResult sync(Scope scope, List<Cancellation> reviewedCancellations) {
        // TODO(kyhdudgns113, #63): [수집 1] 전체 페이지를 읽어 변환하고 AnnouncementBatch를 만들어 importService.apply에 넘긴다.
        //   COMPLETE는 기대 건수 확인, 전체 페이지 성공, 건수·고유 키 일치, 중복·범위 이탈·건수 변동 없음일 때만 쓴다.
        //   그 밖에는 PARTIAL 또는 FAILED로 기록한다(ERD 4절).
        // TODO(kyhdudgns113, #63): [수집 1] 주기를 팀에서 정한 뒤 스케줄 실행을 연결하고 같은 원천의 실행이 겹치지 않게 한다.
        throw ApiException.notImplemented();
    }
}
