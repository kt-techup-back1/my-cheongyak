package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraft;
import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.databind.json.JsonMapper;
import java.security.SecureRandom;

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
 * 저장·조회 동작을 검증합니다. 201/409, 200/404, 만료 직전·정각, 다른 브라우저 쿠키, 삭제 204 반복, 403(Origin),
 * no-store, 앱 재시작 뒤 유지.
 *
 * <p>호출자: GuestDraftController(초안 API), 그리고 자격 분석({@code EligibilityService})이
 * 최신 답변을 얻을 때 {@link #requireActiveAnswers}를 사용합니다. 다른 도메인은 이 Service만 부르고 Repository는 직접 쓰지 않습니다.
 */
@Service
public class GuestDraftService {
    /** OpenAPI guestDraft 보안 스키마의 쿠키 이름. 초안 API와 자격 분석 API가 함께 씁니다. */
    public static final String COOKIE_NAME = "mycheongyak_draft";
    public static final String COOKIE_PATH = "/api/v1";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final SecureRandom TOKEN_RANDOM = new SecureRandom();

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
        OffsetDateTime now = OffsetDateTime.now(clock)
                .truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        if (currentToken != null) {
            String tokenHash = hashToken(currentToken);
            var existingDraft = repository.findByTokenHash(tokenHash);

            if (existingDraft.isPresent() && now.isBefore(existingDraft.get().expiresAt())) {
                throw ApiException.guestDraftExists();
            }
        }
        byte[] randomBytes = new byte[32];
        TOKEN_RANDOM.nextBytes(randomBytes);
        String token = HexFormat.of().formatHex(randomBytes);

        OffsetDateTime expiresAt = now.plusHours(168);
        // 쿠키 없는 동시 요청은 같은 브라우저에서 왔는지 구분할 수 없어 각각 새 초안을 저장할 수 있다.
        int insertedRows = repository.insertIfTokenHashAvailable(
                hashToken(token), JSON.writeValueAsString(answers.json()), now, expiresAt
        );
// 새 토큰의 해시가 기존 값과 충돌해 삽입되지 않으면 409를 반환한다.
        if (insertedRows == 0) {
            throw ApiException.guestDraftExists();
        }

        return new CreatedDraft(token, new Draft(answers, expiresAt));
    }

    /** @return 쿠키가 소유한 유효한 초안. 없거나 만료면 404 GUEST_DRAFT_NOT_FOUND */
    @Transactional(readOnly = true)
    public Draft get(String cookieToken) {
        if (cookieToken == null) {
            throw ApiException.guestDraftNotFound();
        }

        String tokenHash = hashToken(cookieToken);
        var draft = repository.findByTokenHash(tokenHash)
                .orElseThrow(() -> ApiException.guestDraftNotFound());

        return activeDraft(draft);
    }

    private Draft activeDraft(GuestDraft draft) {
        if (!OffsetDateTime.now(clock).isBefore(draft.expiresAt())) {
            throw ApiException.guestDraftNotFound();
        }

        GuestAnswers answers = new GuestAnswers(JSON.valueToTree(draft.answers()));
        return new Draft(answers, draft.expiresAt());
    }
    private String hashToken(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", exception);
        }
    }
    /** 답변 전체를 교체합니다. 만료 시각은 늘어나지 않습니다. */

    @Transactional
    public Draft replace(String cookieToken, GuestAnswers answers) {
        if (cookieToken == null) {
            throw ApiException.guestDraftNotFound();
        }

        String tokenHash = hashToken(cookieToken);
        OffsetDateTime now = OffsetDateTime.now(clock)
            .truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        int updatedRows = repository.replaceAnswersIfActive(
            tokenHash, JSON.writeValueAsString(answers.json()), now
        );

        if (updatedRows == 0) {
            throw ApiException.guestDraftNotFound();
        }

        var draft = repository.findByTokenHash(tokenHash)
            .orElseThrow(ApiException::guestDraftNotFound);

        return new Draft(answers, draft.expiresAt());
    }

    /** 쿠키가 소유한 초안을 삭제합니다. 없거나 만료여도 예외 없이 끝납니다(멱등). */
    @Transactional
    public void delete(String cookieToken) {

        if (cookieToken == null) {
            return;
        }

        repository.deleteByTokenHash(hashToken(cookieToken));
    }

    /**
     * 쿠키 토큰으로 현재 유효한 초안의 최신 답변을 돌려줍니다. 자격 분석의 첫 단계에서 사용합니다.
     *
     * @param cookieToken 브라우저 쿠키의 토큰 원문(null일 수 있음). 로그에 남기지 않습니다
     * @return 최신 답변의 방어 복사본
     * @throws kr.co.mycheongyak.common.ApiException 초안이 없거나 만료면 404
     */
    @Transactional(readOnly = true)
    public GuestAnswers requireActiveAnswers(String cookieToken) {
        return get(cookieToken).answers();
    }

    /** 회원 행 잠금과 완료 기록 확인 뒤 호출합니다. 초안 잠금은 호출자 트랜잭션이 끝날 때까지 유지됩니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public GuestAnswers requireActiveAnswersForImport(String cookieToken) {
        if (cookieToken == null) {
            throw ApiException.guestDraftNotFound();
        }
        var draft = repository.findByTokenHashForUpdate(hashToken(cookieToken))
                .orElseThrow(ApiException::guestDraftNotFound);
        return activeDraft(draft).answers();
    }

    /** 같은 트랜잭션에서 잠금 조회한 초안을 소비합니다. 삭제 건수가 다르면 이관을 롤백합니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteImportedDraft(String cookieToken) {
        if (cookieToken == null || repository.deleteImportedDraftByTokenHash(hashToken(cookieToken)) != 1) {
            throw ApiException.stateConflict();
        }
    }

    /**
     * 저장된 만료 시각이 지난 초안을 지웁니다. 이관 등으로 잠긴 행은 기다리지 않고 다음 실행에 맡깁니다.
     *
     * @return 지운 초안 수
     */
    @Transactional
    public int purgeExpired() {
        return repository.deleteExpired();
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
