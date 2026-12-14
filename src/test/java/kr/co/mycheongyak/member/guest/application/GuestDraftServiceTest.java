package kr.co.mycheongyak.member.guest.application;

import kr.co.mycheongyak.member.guest.persistence.GuestDraftRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.guest.persistence.GuestDraft;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
/**
 * 초안 서비스의 단위 테스트(담당: 심민승). Repository는 Mock, 시각은 {@code Clock.fixed}를 씁니다.
 *
 * <p>작성 방법: 구현하는 TODO 번호의 메서드에서 Given·When·Then 주석대로 코드를 쓴 뒤, 그 메서드의
 * {@code fail}·{@code @Disabled}·TODO 줄을 지웁니다. 자세한 절차는 docs/GUIDE.md 11절을 봅니다.
 */
@ExtendWith(MockitoExtension.class)
class GuestDraftServiceTest {
    @Mock
    GuestDraftRepository repository;

    /** 만료 1초 전은 유효, 만료 정각부터 GUEST_DRAFT_NOT_FOUND. */
    @Test
    void expiresExactlyAt168Hours() {
        OffsetDateTime createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        OffsetDateTime expiresAt = createdAt.plusHours(168);
        GuestDraft savedDraft = new GuestDraft(
                "test-hash", Map.of("birthDate", "1990-01-01"), createdAt, expiresAt
        );

        when(repository.findByTokenHash(anyString()))
                .thenReturn(Optional.of(savedDraft));

        // 만료 1초 전에는 답변을 불러올 수 있다.
        Clock beforeClock = Clock.fixed(expiresAt.minusSeconds(1).toInstant(), ZoneOffset.UTC);
        GuestDraftService beforeExpiry = new GuestDraftService(repository, beforeClock);
        var result = beforeExpiry.get("test-token");

        assertThat(result.answers().json().get("birthDate").asText()).isEqualTo("1990-01-01");
        assertThat(result.expiresAt()).isEqualTo(expiresAt);

        // 만료 정각에는 404에 해당하는 예외가 발생한다.
        Clock expiryClock = Clock.fixed(expiresAt.toInstant(), ZoneOffset.UTC);
        GuestDraftService atExpiry = new GuestDraftService(repository, expiryClock);
        ApiException error = assertThrows(ApiException.class, () -> atExpiry.get("test-token"));

        assertThat(error.status()).isEqualTo(404);
        assertThat(error.error().code()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
    }
    /** requireActiveAnswers는 최신 답변의 사본을 돌려준다. */
    @Test
    void returnsDefensiveCopyOfLatestAnswers() {
        OffsetDateTime createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z");

        var savedAnswers = new java.util.LinkedHashMap<String, Object>();
        savedAnswers.put("birthDate", "1990-01-01");
        savedAnswers.put("residence", null);

        GuestDraft savedDraft = new GuestDraft(
                "test-hash", savedAnswers, createdAt, createdAt.plusHours(168)
        );
        when(repository.findByTokenHash(anyString())).thenReturn(Optional.of(savedDraft));

        Clock clock = Clock.fixed(createdAt.plusHours(1).toInstant(), ZoneOffset.UTC);
        GuestDraftService service = new GuestDraftService(repository, clock);

        // 자격 분석에 돌려준 복사본만 바꾼다.
        var returnedAnswers = (tools.jackson.databind.node.ObjectNode)
                service.requireActiveAnswers("test-token").json();
        returnedAnswers.put("birthDate", "2000-01-01");

        var reloaded = service.requireActiveAnswers("test-token").json();
        assertThat(savedDraft.answers().get("birthDate")).isEqualTo("1990-01-01");
        assertThat(reloaded.get("birthDate").asText()).isEqualTo("1990-01-01");
        assertThat(reloaded.get("residence").isNull()).isTrue();
        assertThat(reloaded.has("subscriptionAccount")).isFalse();

        // 이제 저장된 답변 자체를 바꾸고, 조회에 반영되는지 확인한다.
        savedDraft.replaceAnswers(Map.of("birthDate", "1995-01-01"));
        var latest = service.requireActiveAnswers("test-token").json();
        assertThat(latest.get("birthDate").asText()).isEqualTo("1995-01-01");
    }
    @Test
    void returnsConflictWhenInsertFindsDuplicateHash() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        var answers = new GuestAnswers(json.readTree("{\"birthDate\":null}"));
        var service = new GuestDraftService(repository, Clock.systemUTC());

        when(repository.insertIfTokenHashAvailable(
                anyString(),
                anyString(),
                org.mockito.ArgumentMatchers.any(OffsetDateTime.class),
                org.mockito.ArgumentMatchers.any(OffsetDateTime.class)
        )).thenReturn(0);

        var error = assertThrows(ApiException.class, () -> service.create(answers, null));

        assertThat(error.status()).isEqualTo(409);
        assertThat(error.error().code()).isEqualTo("GUEST_DRAFT_EXISTS");
    }
    @Test
    void rejectsReplacementWhenNoActiveRowWasUpdated() {
        var now = OffsetDateTime.parse("2026-12-08T00:00:00Z");
        var service = new GuestDraftService(repository, Clock.fixed(now.toInstant(), ZoneOffset.UTC));
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        String replacement = "{\"birthDate\":null}";
        var answers = new GuestAnswers(json.readTree(replacement));
        when(repository.replaceAnswersIfActive(anyString(),
                eq(replacement), eq(now))).thenReturn(0);

        var error = assertThrows(ApiException.class, () -> service.replace("test-token", answers));

        assertThat(error.status()).isEqualTo(404);
        assertThat(error.error().code()).isEqualTo("GUEST_DRAFT_NOT_FOUND");
        verify(repository).replaceAnswersIfActive(anyString(), eq(replacement), eq(now));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void createdDraftNeverPrintsTheToken() {
        var created = new GuestDraftService.CreatedDraft("secret-token", null);

        assertThat(created.toString()).doesNotContain("secret-token");
    }
}
