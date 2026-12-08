package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

/**
 * 비회원 임시 답변(초안)을 저장·조회·교체·삭제하는 서비스입니다. 담당: 심민승(임시 입력).
 *
 * <h2>비회원 초안이란?</h2>
 * 로그인 없이 자격 분석을 해 보려는 사용자의 답변을 서버에 잠시(최초 저장 후 168시간 = 7일) 보관합니다.
 * 브라우저에는 무작위 토큰을 쿠키로 주고, DB에는 토큰 원문이 아니라 해시만 저장합니다.
 * DB가 유출되어도 해시만으로는 쿠키를 만들 수 없게 하려는 것입니다(03 보안 요구사항(산출물/02_설계문서/03_보안요구사항.md) 2절).
 *
 * <h2>지켜야 할 규칙(계약)</h2>
 * <ul>
 *   <li>만료 시각은 최초 저장 시 정해지고, 답변을 교체해도 늘어나지 않습니다.</li>
 *   <li>현재 시각은 {@code java.time.Clock}으로 받습니다. 테스트에서 시계를 고정해 "만료 1초 전/정각" 경계를 재현하기 위해서입니다.</li>
 *   <li>쿠키가 없거나, 다른 브라우저의 토큰이거나, 만료되었으면 모두 같은 404(GUEST_DRAFT_NOT_FOUND)입니다.
 *       "있지만 만료됨"을 따로 알려 주면 남의 토큰이 유효했는지 추측할 단서가 되기 때문입니다.</li>
 * </ul>
 *
 * <h2>작성할 테스트와 확인할 경계</h2>
 * {@code GuestDraftServiceTest}(단위, 고정 Clock), {@code GuestDraftApiTest}·{@code GuestDraftPersistenceTest}(통합)의
 * 비활성 시나리오를 채웁니다. 201/409, 200/404, 만료 직전·정각, 다른 브라우저 쿠키, 삭제 204 반복, 403(Origin),
 * no-store, 앱 재시작 뒤 유지.
 *
 * <p>호출자: GuestDraftController(초안 API), 그리고 자격 분석({@code EligibilityService})이
 * 최신 답변을 얻을 때 {@link #requireActiveAnswers}를 사용합니다. 다른 도메인은 이 Service만 부르고 Repository는 직접 쓰지 않습니다.
 */
@Service
public class GuestDraftService {
    /** OpenAPI guestDraft 보안 스키마의 쿠키 이름. 초안 API와 자격 분석 API가 함께 씁니다. */
    public static final String COOKIE_NAME = "mycheongyak_draft";

    private final GuestDraftRepository repository;
    private final Clock clock;

    public GuestDraftService(GuestDraftRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * 새 초안을 저장합니다.
     *
     * @param answers 검증된 답변
     * @param currentToken 요청에 실려 온 쿠키 토큰(없으면 null)
     * @return 새로 발급한 토큰 원문과 저장 결과. 토큰은 쿠키 발급에만 쓰고 저장·로그에 남기지 않습니다
     * @throws ApiException 유효한 기존 초안이 있으면 409 GUEST_DRAFT_EXISTS
     */
    @Transactional
    public CreatedDraft create(GuestAnswers answers, String currentToken) {
        // TODO(minseung0521, #66): [임시 1] 유효한 기존 초안이 있으면 ApiException.guestDraftExists, 없거나 만료면 새로 저장한다.
        //   암호학적으로 안전한 불투명 토큰을 만들고 해시만 저장한다.
        //   만료는 clock 기준 최초 저장 + 168시간이다(DB CHECK와 같아야 함).
        //   answers.json()을 Entity의 Map으로 바꿀 때 키 생략과 명시적 null을 보존한다.
        throw ApiException.notImplemented();
    }

    /** @return 쿠키가 소유한 유효한 초안. 없거나 만료면 404 GUEST_DRAFT_NOT_FOUND */
    @Transactional(readOnly = true)
    public Draft get(String cookieToken) {
        // TODO(minseung0521, #66): [임시 2] 토큰 해시로 찾고 서버 시각이 expiresAt 이상이면 없는 것으로 본다.
        //   누락·무효·만료는 모두 ApiException.guestDraftNotFound. requireActiveAnswers와 같은 확인을 공유한다.
        throw ApiException.notImplemented();
    }

    /** 답변 전체를 교체합니다. 만료 시각은 늘어나지 않습니다. */
    @Transactional
    public Draft replace(String cookieToken, GuestAnswers answers) {
        // TODO(minseung0521, #67): [임시 3] 유효한 초안의 답변 전체를 교체하고 만료 시각은 유지한다.
        //   수정 조건에도 만료·토큰을 적용한다(03 보안 요구사항 2절). 삭제나 만료와 경합한 경우를 함께 검증한다.
        throw ApiException.notImplemented();
    }

    /** 쿠키가 소유한 초안을 삭제합니다. 없거나 만료여도 예외 없이 끝납니다(멱등). */
    @Transactional
    public void delete(String cookieToken) {
        // TODO(minseung0521, #67): [임시 4] 토큰 해시의 행만 삭제한다. 토큰 누락·없는 행·반복 호출도 정상 종료한다.
        throw ApiException.notImplemented();
    }

    /**
     * 쿠키 토큰으로 현재 유효한 초안의 최신 답변을 돌려줍니다. 자격 분석의 첫 단계에서 사용합니다.
     *
     * @param cookieToken 브라우저 쿠키의 토큰 원문(null일 수 있음). 로그에 남기지 않습니다
     * @return 최신 답변의 방어 복사본
     * @throws kr.co.mycheongyak.common.ApiException 초안이 없거나 만료면 404, 현재는 구현 전이라 501
     */
    @Transactional(readOnly = true)
    public GuestAnswers requireActiveAnswers(String cookieToken) {
        // TODO(minseung0521, #66): [임시 2] 쿠키 해시와 clock으로 현재 초안의 소유·만료를 확인하고 최신 답변의 방어 복사를 반환한다.
        //   GuestDraftApiTest에서 다른 브라우저·만료 경계·교체 이후 최신 값을 검증한다.
        throw ApiException.notImplemented();
    }

    /** 저장된 초안의 답변과 만료 시각. */
    public record Draft(GuestAnswers answers, OffsetDateTime expiresAt) { }

    /** 새로 만든 초안. token은 쿠키 발급에만 씁니다. */
    public record CreatedDraft(String token, Draft draft) {
        @Override
        public String toString() {
            return "CreatedDraft[token=***]";
        }
    }
}
