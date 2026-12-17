package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

/**
 * 관리자 수동 수집 요청과 원천 실행의 시작점입니다.
 */
@Service
public class ManualAnnouncementSyncService {
    public void request(long administratorId, SyncRequest request) {
        // TODO(강영훈, #189): 원천별 진행 중 요청을 409로 거절하고 등록을 커밋한 뒤 기존 수집기를 실행합니다.
        // TODO(강영훈, #189): MYHOME 처리에서 LH 상세 보강 장애를 격리하고 기존 공고 식별자와 정정 이력을 보존합니다.
        throw ApiException.notImplemented();
    }

    public record SyncRequest(Source source) {
    }

    public enum Source {
        APPLYHOME, LH, MYHOME
    }
}
