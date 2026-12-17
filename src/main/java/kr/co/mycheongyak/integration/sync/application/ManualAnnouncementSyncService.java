package kr.co.mycheongyak.integration.sync.application;

import kr.co.mycheongyak.common.ApiException;
import org.springframework.stereotype.Service;

/** 관리자 수동 수집 요청과 원천 실행의 시작점입니다. */
@Service
public class ManualAnnouncementSyncService {
    public void request(long administratorId, SyncRequest request) {
        // TODO(강영훈, #189): 관리자의 수동 수집 요청을 처리합니다.
        //   - 같은 원천(APPLYHOME/MYHOME)의 수집이 진행 중이면 409입니다.
        //   - 요청 기록을 먼저 커밋한 뒤 수집기를 실행합니다.
        //   - MYHOME 수집은 LH 상세로 보강합니다. LH가 실패해도 마이홈에서 저장한 공고는 남기고 PARTIAL 근거를 기록합니다.
        //   - 이미 저장한 공고의 ID(즐겨찾기·알림이 가리킴)와 정정 이력은 바꾸지 않습니다.
        //   - 같은 공고라는 근거가 확실하지 않으면 합치지 않습니다.
        throw ApiException.notImplemented();
    }

    public record SyncRequest(Source source) {
    }

    public enum Source {
        APPLYHOME, MYHOME
    }
}
