package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.housing.application.AnnouncementImportService.Cancellation;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.RecordedSync;
import kr.co.mycheongyak.housing.application.AnnouncementImportService.Scope;
import kr.co.mycheongyak.housing.application.ManualImportRun;

import java.util.List;

/** 수동 수집이 LH 사전청약 모듈에서 쓰는 기능입니다. 모듈 내부 타입을 공개하지 않도록 필요한 메서드만 둡니다. */
public interface LhPresubscriptionCollector {

    /**
     * 수동 수집 실행권 아래에서 LH 사전청약 공고를 수집하고 저장합니다.
     *
     * @param run                   수동 수집 실행권
     * @param scope                 조회 범위(기간·지역). 기간이 없으면 수집기의 기본 기간을 씁니다
     * @param reviewedCancellations 검토된 공식 취소 근거 목록
     * @return 기록된 배치 증거와 저장 건수
     * @throws IllegalStateException 이미 다른 LH 사전청약 수집이 실행 중일 때
     */
    RecordedSync syncWithEvidence(ManualImportRun run, Scope scope, List<Cancellation> reviewedCancellations);
}
