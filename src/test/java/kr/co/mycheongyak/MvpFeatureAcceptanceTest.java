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

/** 07 MVP 구현 명세에 따른 후속 업무 인수 시나리오입니다. */
class MvpFeatureAcceptanceTest {
    @Test
    @Disabled("미구현: #81 담당 기능의 종단 동작")
    void signUpCommitsAccountAndNotificationChoices() {
        // TODO(김한욱, #81): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 사용자가 두 채널을 명시 선택하고 유효한 가입 요청을 보냅니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 회원과 12개 설정은 함께 커밋합니다. 저장 중 실패하면 함께 롤백합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #82 담당 기능의 종단 동작")
    void onlyOneConcurrentRefreshSucceeds() {
        // TODO(김한욱, #82): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 동일한 현재 Refresh로 20개 재발급을 동시에 보냅니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 200이 한 번이고 나머지는 401입니다. 재발급 경쟁은 새 쿠키나 최신 세션을 폐기하지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #180 담당 기능의 종단 동작")
    void doesNotLinkExistingEmailWithoutReauthentication() {
        // TODO(김한욱, #180): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 카카오 이메일이 기존 계정 이메일과 같고 아직 외부 연결이 없습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 거래는 연결 대기로 기록합니다. 유효한 재인증 전에는 외부 계정이 저장되지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #181 담당 기능의 종단 동작")
    void passwordResetTokenIsConsumedOnce() {
        // TODO(김한욱, #181): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 유효한 재설정 토큰과 로그인 세션이 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 최초 재설정만 성공하며 토큰 재사용과 기존 Access·Refresh가 거절됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #182 담당 기능의 종단 동작")
    void withdrawalDeletesAllOwnedRows() {
        // TODO(김한욱, #182): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 재인증한 회원에 프로필·설정·알림·세션이 저장돼 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 회원 삭제 후 종속 행은 모두 0건입니다. 공고와 공공 데이터는 남습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #183 담당 기능의 종단 동작")
    void oldProfileCannotReplaceVersionTwoOwnership() {
        // TODO(심민승, #183): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: v2 세대원과 귀속 주택을 저장하고 memberKey 없는 구버전 household를 보냅니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 409 STATE_CONFLICT이며 v2 데이터·관계는 유지됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("draftImportScenarios")
    @Disabled("미구현: #184 S07 초안 이관의 요청·응답과 저장 상태 검증")
    void draftImportMatchesS07(String scenarioId, JsonNode scenario) {
        // TODO(심민승, #184): S07의 revision, 초안 유무, 완료 본문으로 격리 DB를 준비합니다.

        // Given: S07의 profileRevisionBefore, draftExists와 completedBodyForSameKey를 적용합니다.

        // When: 회원 인증·Origin·멱등 키와 scenario.body를 이관 API에 보냅니다.

        // Then: scenario.expected의 HTTP 상태·오류 코드·쿠키·초안·프로필 버전·쓰기 횟수를 비교합니다.
        fail("S07 " + scenarioId + " 시나리오를 구현 후 활성화합니다: " + scenario.path("expected"));
    }

    static Stream<Arguments> draftImportScenarios() throws IOException {
        try (var input = MvpFeatureAcceptanceTest.class.getResourceAsStream("/fixtures/s07-profile-import.json")) {
            return new JsonMapper().readTree(input).path("scenarios").valueStream()
                    .map(scenario -> Arguments.of(scenario.path("id").asString(), scenario));
        }
    }

    @Test
    @Disabled("미구현: #184 초안 이관의 경합과 쓰기 중 장애")
    void concurrentDraftImportIsAtomic() {
        // TODO(심민승, #184): 같은 회원·멱등 키의 경합과 프로필 저장 중 오류를 검증합니다.

        // Given: 회원에게 유효한 임시 초안이 있고 아직 같은 키로 완료한 기록이 없습니다.

        // When: 같은 키 요청이 동시에 오거나 초안 삭제 전에 저장 오류가 발생합니다.

        // Then: 동시 요청은 한 번만 저장하며 실패 트랜잭션은 프로필·완료 기록·초안을 모두 복구합니다.
        fail("동시 이관과 롤백을 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #185 담당 기능의 종단 동작")
    void unbookmarkKeepsApplicationState() {
        // TODO(심민승, #185): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 같은 회원·공고에 즐겨찾기와 APPLIED가 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 해제 반복 뒤 즐겨찾기만 false이고 APPLIED는 유지됩니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #186 담당 기능의 종단 동작")
    void calendarMonthAndDayUseSameOfficialEvents() {
        // TODO(심민승, #186): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 월 경계 일정과 정정으로 날짜가 변경된 공식 일정이 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 월별 집계와 해당 일 상세가 동일한 이벤트 집합을 반환합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #187 담당 기능의 종단 동작")
    void correctionAndRevisionOfOneIncidentCreateOneNotification() {
        // TODO(심민승, #187): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: A→B→C에서 같은 회원이 A와 B를 즐겨찾고 C 정정 계보 연결과 revision 갱신이 한 사건에서 일어납니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 동시 처리와 재수집 뒤에도 CORRECTED 한 건이며 키는 superseded:{C.id}입니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #188 담당 기능의 종단 동작")
    void financeIgnoresPreviousRevisionInstallment() {
        // TODO(김동윤, #188): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 동일 공고의 revision이 늘었지만 회차는 이전 revision으로 남아 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 공식 확정 값을 반환하지 않고 UNKNOWN으로 정정 재확인을 표시합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #189 담당 기능의 종단 동작")
    void ambiguousLhCandidateDoesNotReplaceOriginalNotice() {
        // TODO(강영훈, #189): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 동일 지구·공고일의 공공분양과 행복주택이 발견되지만 동일 공식 식별 근거가 없습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 원천별 공고를 유지하고 자동 통합은 보류합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #190 담당 기능의 종단 동작")
    void walkingRouteDoesNotTurnProviderFailureIntoIneligibility() {
        // TODO(김한욱, #190): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 도보 공급자의 TOO_FAR_AWAY 응답 및 600초·601초 경계가 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 실패는 ROUTE_FAILED이며 정상 600초만 10분 이내입니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #191 담당 기능의 종단 동작")
    void scoreSeparatesConfirmedTotalAndPartialPoints() {
        // TODO(박상민, #191): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 가점 항목 일부만 확인 가능한 후보입니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 확정 총점과 부분 확인 점수를 구분하고 추정 그룹을 표시합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #192 담당 기능의 종단 동작")
    void familyOwnerBlocksConfirmedHomelessCondition() {
        // TODO(박상민, #192): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 같은 세대의 예외 미해당 유주택 세대원 한 명을 확인했습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 세대 무주택은 NOT_MET이며 가족 입력이 부족하면 확인 보류를 구분합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #193 담당 기능의 종단 동작")
    void mapPinsExcludeUnknownAndSupersededCoordinates() {
        // TODO(김동윤, #193): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 검증되지 않은 좌표와 대체된 공고가 조회 범위에 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 검증된 최신 공개 공고의 단지 핀만 반환합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #194 담당 기능의 종단 동작")
    void dashboardKeepsProjectedCandidatesSeparate() {
        // TODO(김동윤, #194): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 확정 후보와 미래 기준일 예상 후보가 함께 있습니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: candidateCount와 projectedCandidateCount가 구분되며 익명에 회원 정보가 노출되지 않습니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #195 담당 기능의 종단 동작")
    void oneDeferredSupplyPreventsExclusion() {
        // TODO(김한욱, #195): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 같은 공고에서 한 공급은 미충족, 다른 공급은 근거 미확인입니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 모든 관련 공급이 확정 NOT_MET인 경우와 구분하고 후보의 보류 사유를 보존합니다.
        fail("기능 구현 후 활성화합니다.");
    }

    @Test
    @Disabled("미구현: #215 미검증 잔여세대 판정의 종단 동작")
    void remainingSupplyKeepsUnverifiedRulePending() {
        // TODO(박상민, #215): 구현 이슈의 정상·실패 결과와 저장 상태를 확인합니다.

        // Given: 서울·경기 임의공급 표본 중 해당 공고의 검증 근거가 등록된 경우와 제거한 경우입니다.

        // When: 개발 API에서 해당 기능을 실행합니다.

        // Then: 등록 공고에는 검증된 규칙만 쓰고 근거를 제거한 공고는 보류합니다.
        fail("기능 구현 후 활성화합니다.");
    }
}
