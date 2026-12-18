package kr.co.mycheongyak;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * 아직 구현되지 않은 MVP 기능의 테스트 목록입니다(07 MVP 구현 명세).
 *
 * <p>담당 이슈의 TODO와 Given·When·Then이 작성할 테스트의 내용입니다. 이 파일은 DB를 띄울 수 없는
 * {@code src/test}에 있으므로, DB·HTTP가 필요한 테스트는 {@code src/integrationTest}에 작성하고
 * 여기의 메서드는 같은 PR에서 지웁니다(각 이슈의 '테스트·완료 기준' 참고).
 */
class MvpFeatureAcceptanceTest {
    @Test
    @Disabled("미구현: #82 같은 토큰 동시 재발급은 한 번만 성공")
    void onlyOneConcurrentRefreshSucceeds() {
        // TODO(김한욱, #82): 같은 Refresh로 동시에 재발급해도 한 번만 성공하는지 확인합니다.
        //   - 예방하려는 오류: 탭 여러 개나 탈취한 토큰으로 새 토큰이 여러 벌 발급되거나, 늦은 요청이 방금 받은 쿠키를 지우는 문제.
        //   - 추가 테스트 항목: 발급 실패 시 교체가 되돌아가는지, 로그아웃한 세션만 401이 되고 다른 기기 세션은 유지되는지.

        // Given: 로그인한 회원이 유효한 Refresh 쿠키 1개를 가진 상태

        // When: 같은 쿠키로 POST /auth/reissue를 20개 동시에 호출

        // Then: 200은 1번, 401은 19번
        //   진 요청은 새 쿠키나 최신 세션을 지우지 않음
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 동시에 20번 재발급하면 1번만 성공");
    }

    @Test
    @Disabled("미구현: #180 이메일이 같아도 카카오 자동 연결 금지")
    void doesNotLinkExistingEmailWithoutReauthentication() {
        // TODO(김한욱, #180): 이메일이 같다는 이유만으로 카카오 계정이 연결되지 않는지 확인합니다.
        //   - 예방하려는 오류: 같은 이메일의 카카오 계정을 가진 사람이 남의 회원 계정에 들어가는 문제.
        //   - 카카오 서버 대신 Fake KakaoIdentityProvider를 씁니다.

        // Given: a@example.com으로 이메일 가입한 회원이 있고, 카카오 연결은 없음

        // When: 이메일이 a@example.com인 카카오 계정으로 로그인한 뒤 콜백 처리

        // Then: 로그인되지 않고 거래는 LINK_PENDING(본인 확인 대기), 외부 계정은 저장되지 않음
        //   재인증한 회원이 POST /auth/kakao/link를 호출해야 연결됨
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 본인 확인 전에는 기존 계정에 로그인·연결되지 않음");
    }

    @Test
    @Disabled("미구현: #181 비밀번호 재설정 링크는 한 번만 사용")
    void passwordResetTokenIsConsumedOnce() {
        // TODO(김한욱, #181): 비밀번호 재설정 링크가 한 번만 쓰이는지 확인합니다.
        //   - 예방하려는 오류: 옛 메일의 링크로 비밀번호가 다시 바뀌거나, 바꾼 뒤에도 기존 로그인이 살아 있는 문제.
        //   - 추가 테스트 항목: 가입·미가입 이메일의 요청 응답이 같은지, 만료·교체된 토큰이 실패하는지.

        // Given: 로그인 중인 회원이 유효한 재설정 토큰을 받은 상태

        // When: POST /auth/password-reset/confirm을 같은 토큰으로 두 번 호출

        // Then: 첫 번째만 성공, 두 번째는 실패
        //   바꾸기 전에 받은 Access·Refresh는 모두 401
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 두 번째 사용은 실패하고 기존 로그인은 모두 끊김");
    }

    @Test
    @Disabled("미구현: #182 탈퇴하면 본인 데이터만 모두 삭제")
    void withdrawalDeletesAllOwnedRows() {
        // TODO(김한욱, #182): 탈퇴하면 그 회원의 데이터만 모두 지워지는지 확인합니다.
        //   - 예방하려는 오류: 탈퇴 후 개인정보가 남거나, 다른 회원·공고 데이터까지 지워지는 문제.
        //   - 추가 테스트 항목: 재인증 기한이 지나면 거절되는지, 카카오 연결 해제가 실패해도 탈퇴는 유지되는지.

        // Given: 최근 재인증한 회원 A에게 프로필·설정·알림·세션이 있고, 회원 B의 데이터와 공고도 있음

        // When: 회원 A로 DELETE /members/me 호출

        // Then: A 소유 테이블은 모두 0건, B의 데이터와 공고는 그대로
        //   A의 기존 토큰은 401
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 본인 데이터는 0건, 다른 회원과 공고는 그대로");
    }

    @Test
    @Disabled("미구현: #183 구버전 저장이 주택 소유 관계를 지우지 않음")
    void oldProfileCannotReplaceVersionTwoOwnership() {
        // TODO(심민승, #183): 구버전 화면의 저장이 새 버전에서 입력한 소유 관계를 지우지 않는지 확인합니다.
        //   - 예방하려는 오류: 구버전 요청에는 memberKey(세대원 식별값)가 없어, 통째로 교체하면 '누구 소유의 집인지'가 사라지는 문제.
        //   - 참고: 입력 검사 단계의 단위 테스트는 ProfileWritePreflightTest에 있습니다. 여기서는 DB에 남은 값을 봅니다.

        // Given: 회원이 세대원과 그 세대원 소유의 주택을 v2 형식으로 저장한 상태

        // When: memberKey 없는 household를 clientSchemaVersion=1로 PUT /members/me/profile 호출

        // Then: 409 STATE_CONFLICT이며 저장된 세대원·주택·소유 관계는 그대로
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 409를 주고 세대원·주택·소유 관계는 그대로");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("draftImportScenarios")
    @Disabled("미구현: #184 임시 입력을 프로필로 옮긴 결과 (S07 시나리오)")
    void draftImportMatchesS07(String scenarioId, JsonNode scenario) {
        // TODO(심민승, #184): 임시 입력을 회원 프로필로 옮기는 8가지 상황의 결과를 확인합니다.
        //   - 상황: 첫 이관, 같은 키 재시도, 오래된 revision, 덮어쓰기 거부 등. fixtures/s07-profile-import.json의 각 항목이 테스트 1건입니다.
        //   - 예방하려는 오류: 기존 프로필이 덮어써지거나, 실패했는데 임시 입력이 지워지는 문제.

        // Given: 시나리오의 profileRevisionBefore(기존 프로필의 수정 번호, null이면 프로필 없음),
        //   draftExists(임시 입력 유무), completedBodyForSameKey(같은 키로 끝낸 이전 요청)대로 DB 준비

        // When: 로그인 인증, Origin, Idempotency-Key 헤더와 scenario.body로 POST /members/me/profile/import-draft 호출

        // Then: scenario.expected와 비교: HTTP 상태, 오류 코드, 쓰기 횟수, 이관 후 수정 번호,
        //   임시 입력 잔존(draftExists), 임시 쿠키 만료(expireCookie)
        fail("아직 작성하지 않은 테스트입니다. S07 " + scenarioId + " 시나리오의 기대 결과: " + scenario.path("expected"));
    }

    static Stream<Arguments> draftImportScenarios() throws IOException {
        try (var input = MvpFeatureAcceptanceTest.class.getResourceAsStream("/fixtures/s07-profile-import.json")) {
            return new JsonMapper().readTree(input).path("scenarios").valueStream()
                    .map(scenario -> Arguments.of(scenario.path("id").asString(), scenario));
        }
    }

    @Test
    @Disabled("미구현: #184 가져오기 중복 요청·중간 실패 처리")
    void concurrentDraftImportIsAtomic() {
        // TODO(심민승, #184): 이관이 동시에 들어오거나 중간에 실패해도 반쯤 옮겨지지 않는지 확인합니다.
        //   - 예방하려는 오류: '가져오기' 버튼을 두 번 눌러 두 번 저장되거나, 저장에 실패했는데 임시 입력만 사라지는 문제.

        // Given: 비회원으로 답변을 입력한 뒤 로그인한 회원 (아직 이관한 적 없음)

        // When: (1) 같은 Idempotency-Key의 이관 요청 두 개를 동시에 보냄
        //   (2) 별도 실행에서 프로필 저장 뒤 완료 기록이나 임시 입력 삭제가 실패하게 만듦

        // Then: (1) 저장은 한 번만
        //   (2) 프로필·완료 기록·임시 입력이 모두 이관 전 상태
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 저장은 한 번만, 실패하면 모두 이전 상태");
    }

    @Test
    @Disabled("미구현: #185 즐겨찾기를 해제해도 신청 기록 유지")
    void unbookmarkKeepsApplicationState() {
        // TODO(심민승, #185): 즐겨찾기를 해제해도 신청 기록이 남는지 확인합니다.
        //   - 예방하려는 오류: 별표를 껐더니 '신청함' 기록까지 지워지는 문제.
        //   - 추가 테스트 항목: 반복 저장은 한 행인지, 없는 공고는 404인지, 다른 회원의 행은 보이지 않는지.

        // Given: 회원이 한 공고를 즐겨찾기하고 신청 상태를 APPLIED(신청함)로 기록한 상태

        // When: DELETE /interests/{announcementId}를 두 번 호출

        // Then: 두 번 모두 성공, bookmarked=false, 상태는 APPLIED 그대로
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: bookmarked=false, 신청 상태 APPLIED는 그대로");
    }

    @Test
    @Disabled("미구현: #186 달력의 날짜별 건수와 상세 목록 일치")
    void calendarMonthAndDayUseSameOfficialEvents() {
        // TODO(심민승, #186): 달력의 날짜별 건수와 그 날짜의 상세 목록이 일치하는지 확인합니다.
        //   - 예방하려는 오류: 달력에는 '2건'인데 눌러 보면 1건만 나오거나, 정정 전 날짜가 남는 문제.

        // Given: 월말·월초에 걸친 접수 일정, 정정으로 날짜가 바뀐 일정, 기간 밖 일정이 있음

        // When: GET /announcements/calendar로 월을 조회하고, 각 날짜를 GET /announcements/calendar/{date}로 조회

        // Then: 날짜별 건수 = 상세 항목 수
        //   정정 전 일정과 기간 밖 일정은 없음
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 날짜별 건수가 상세 항목 수와 같고 정정 전 일정은 없음");
    }

    @Test
    @Disabled("미구현: #187 정정 한 번에 알림 한 건")
    void correctionAndRevisionOfOneIncidentCreateOneNotification() {
        // TODO(심민승, #187): 정정 한 번에 알림이 한 건만 생기는지 확인합니다.
        //   - 예방하려는 오류: 정정 전 공고 두 개를 즐겨찾기한 회원이 같은 알림을 여러 번 받는 문제.
        //   - 참고: 저장 계층 검증은 CorrectionOutboxIntegrationTest에 있습니다.

        // Given: 공고가 A → B → C로 두 번 정정됐고, 회원 한 명이 A와 B를 즐겨찾기함

        // When: C의 '계보 연결'과 'revision 갱신' 처리가 같은 정정 사건으로 동시에 실행되고, 같은 공고를 다시 수집함

        // Then: 회원의 CORRECTED(정정) 알림은 1건, 중복 방지 키는 superseded:{C의 공고 ID}
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 두 경로가 동시에 처리해도 정정 알림은 1건");
    }

    @Test
    @Disabled("미구현: #188 정정 전 납부 금액은 보여 주지 않음")
    void financeIgnoresPreviousRevisionInstallment() {
        // TODO(김동윤, #188): 정정 전 납부 일정을 확정 금액처럼 보여 주지 않는지 확인합니다.
        //   - 예방하려는 오류: 분양가나 일정이 정정됐는데 옛 금액으로 자금 계획을 안내하는 문제.
        //   - 추가 테스트 항목: 다른 공고의 주택형 ID는 404인지, 일부 회차만 있으면 paymentScheduleMatchesPrice=null인지.

        // Given: 공고의 revision(수정 번호)은 올라갔는데 저장된 납부 회차는 이전 revision임

        // When: POST /announcements/{announcementId}/housing-models/{modelId}/finance 호출

        // Then: 옛 금액은 반환하지 않고 UNKNOWN과 '정정 재확인' 안내를 반환
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 옛 금액 대신 UNKNOWN과 정정 재확인 안내");
    }

    @Test
    @Disabled("미구현: #189 근거 없이 비슷한 공고를 합치지 않음")
    void ambiguousLhCandidateDoesNotReplaceOriginalNotice() {
        // TODO(강영훈, #189): 비슷해 보이는 두 공고를 근거 없이 합치지 않는지 확인합니다.
        //   - 예방하려는 오류: 공공분양과 행복주택이 한 공고로 합쳐져 가격·일정이 뒤섞이는 문제.
        //   - 추가 테스트 항목: 진행 중 재요청은 409인지, LH 실패에도 마이홈 저장본이 남는지.

        // Given: 같은 지구·같은 공고일의 공공분양 공고와 행복주택 공고가 있고, 같은 공고라는 공식 식별 근거는 없음

        // When: 관리자가 POST /admin/announcements/sync로 MYHOME 수집 실행 (LH 상세 보강 포함)

        // Then: 원천별 공고 2건을 각각 유지하고 자동 통합하지 않음
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 원천별 공고 2건이 따로 남음");
    }

    @Test
    @Disabled("미구현: #190 도보 조회 실패와 10분 초과 구분")
    void walkingRouteDoesNotTurnProviderFailureIntoIneligibility() {
        // TODO(김한욱, #190): 도보 조회 실패와 '10분보다 멀다'를 구분하는지 확인합니다.
        //   - 예방하려는 오류: 지도 API 장애 때문에 가까운 시설이 조건 미달로 표시되는 문제.
        //   - 추가 테스트 항목: 좌표 없는 단지는 LOCATION_UNCONFIRMED이고 API를 호출하지 않는지.

        // Given: Fake 도보 공급자가 600초 경로, 601초 경로, TOO_FAR_AWAY(HTTP 200)를 돌려줌

        // When: 각 경우에 GET .../facilities/{facilityId}/walking-route 호출

        // Then: 600초는 MET, 601초는 NOT_MET, TOO_FAR_AWAY는 ROUTE_FAILED
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 600초는 MET, 601초는 NOT_MET, 조회 실패는 ROUTE_FAILED");
    }

    @Test
    @Disabled("미구현: #191 정보가 부족하면 가점 총점을 만들지 않음")
    void scoreSeparatesConfirmedTotalAndPartialPoints() {
        // TODO(박상민, #191): 정보가 부족할 때 가점 총점을 지어내지 않는지 확인합니다.
        //   - 예방하려는 오류: 통장 가입일을 모르는데 0점으로 더해 실제보다 낮은 총점을 보여 주는 문제.
        //   - 추가 테스트 항목: 64점·84점 경계, 배우자 통장 50% 가산, 미래 기준일.

        // Given: 무주택 기간은 확인되지만 통장 가입기간은 알 수 없는 회원

        // When: POST /announcements/{announcementId}/supplies/{supplyId}/score 호출

        // Then: totalPoints=null, partialConfirmedPoints에 확인된 점수만 있음
        //   현재 상태로 가정한 항목은 assumedCurrentStateGroups에 표시
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: totalPoints는 null, 확인된 점수만 partialConfirmedPoints에 표시");
    }

    @Test
    @Disabled("미구현: #192 세대원이 집을 가지면 무주택 세대가 아님")
    void familyOwnerBlocksConfirmedHomelessCondition() {
        // TODO(박상민, #192): 세대원이 집을 가지면 '무주택 세대'가 아니라고 판정하는지 확인합니다.
        //   - 예방하려는 오류: 본인만 보고 판정해 부모 집이 있는 세대를 무주택으로 안내하는 문제.

        // Given: 본인은 무주택이지만 같은 세대의 세대원 1명이 예외에 해당하지 않는 집을 가진 회원

        // When: 회원 토큰으로 POST /announcements/{announcementId}/supplies/{supplyId}/eligibility 호출

        // Then: 세대 무주택 조건은 NOT_MET
        //   세대원 목록이 미완성인 경우는 NOT_MET이 아니라 확인 보류
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 세대 무주택 조건이 NOT_MET");
    }

    @Test
    @Disabled("미구현: #193 지도에는 위치가 확인된 최신 공고만 표시")
    void mapPinsExcludeUnknownAndSupersededCoordinates() {
        // TODO(김동윤, #193): 위치가 확실한 최신 공고만 지도에 표시되는지 확인합니다.
        //   - 예방하려는 오류: 잘못된 위치의 핀이나 정정 전 공고 핀이 지도에 남는 문제.
        //   - 추가 테스트 항목: 범위 경계 위 좌표는 포함, 상한 초과는 truncated=true, 뒤집힌 범위는 400.

        // Given: 같은 지도 범위에 검증 좌표 공고, 미검증 좌표 공고, 좌표 없는 공고, 정정으로 대체된 공고가 있음

        // When: GET /announcements/map을 그 범위로 호출

        // Then: 검증 좌표를 가진 최신 공고의 단지 핀만 반환
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 미확인·없는 좌표와 정정 전 공고의 핀은 없음");
    }

    @Test
    @Disabled("미구현: #194 확정 후보와 예상 후보 건수 분리")
    void dashboardKeepsProjectedCandidatesSeparate() {
        // TODO(김동윤, #194): 확정 후보 수와 미래 예상 후보 수를 섞지 않는지 확인합니다.
        //   - 예방하려는 오류: 아직 공고일이 오지 않은 예상 결과까지 '지원 가능'으로 세거나, 비회원에게 회원 정보가 보이는 문제.
        //   - 방법: 하위 서비스를 대역으로 둔 단위 테스트로 작성할 수 있습니다.

        // Given: 확정 후보 공고와 미래 기준일 예상 후보 공고가 각각 있음

        // When: 회원과 비회원으로 GET /dashboard 호출

        // Then: candidateCount와 projectedCandidateCount에 각각 집계
        //   비회원 응답에는 회원 데이터가 없고 회원 데이터 조회도 하지 않음
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 두 건수를 따로 세고 비회원에게 회원 정보는 없음");
    }

    @Test
    @Disabled("미구현: #195 가능성이 남은 공고는 추천에서 제외하지 않음")
    void oneDeferredSupplyPreventsExclusion() {
        // TODO(김한욱, #195): 지원할 가능성이 남은 공고를 추천에서 빼지 않는지 확인합니다.
        //   - 예방하려는 오류: 일반공급에서 탈락했다는 이유로, 확인이 더 필요한 특별공급이 있는 공고까지 사라지는 문제.
        //   - 추가 테스트 항목: 도보 확인 실패·좌표 없음도 제외 사유가 아닌지.

        // Given: 한 공고의 일반공급은 확정 미충족(NOT_MET), 특별공급은 근거 미확인

        // When: POST /recommendations 호출

        // Then: 공고는 결과에 남고 보류 사유(deferralCauses)를 표시
        //   모든 신청 경로가 NOT_MET인 공고만 제외
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 모든 신청 경로가 NOT_MET인 공고만 제외");
    }

    @Test
    @Disabled("미구현: #215 근거가 확인된 잔여세대 공고만 판정")
    void remainingSupplyKeepsUnverifiedRulePending() {
        // TODO(박상민, #215): 검증한 근거가 있는 잔여세대 공고만 판정하는지 확인합니다.
        //   - 예방하려는 오류: 공고마다 다른 임의공급 조건을 일반 규칙으로 판정해 '신청 가능'으로 잘못 안내하는 문제.
        //   - 추가 테스트 항목: 잔여 특별공급은 UNSUPPORTED_SUPPLY인지.

        // Given: 서울·경기 임의공급 공고 표본 2건 중 하나는 검증 근거가 등록돼 있고, 다른 하나는 근거가 없음

        // When: 두 공고의 공급에 자격 분석 호출

        // Then: 근거가 있는 공고는 검증한 규칙으로 판정, 없는 공고는 보류
        fail("아직 작성하지 않은 테스트입니다. 확인할 것: 검증 근거가 없는 공고는 판정 보류");
    }
}
