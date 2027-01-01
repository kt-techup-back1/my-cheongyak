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
/** 초안 서비스의 단위 테스트입니다(담당: 심민승). Repository는 Mock, 시각은 {@code Clock.fixed}로 고정합니다. */
@ExtendWith(MockitoExtension.class)
class GuestDraftServiceTest {
    @Mock
    GuestDraftRepository repository;

    /** 초안은 만료 1초 전까지만 읽히고, 만료 시각부터는 404 GUEST_DRAFT_NOT_FOUND인지 확인합니다. */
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
    @Test
    void readsPreviouslyStoredAnswersWithoutRevalidatingInputLimits() {
        var createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        var answers = new java.util.LinkedHashMap<String, Object>();
        answers.put("birthDate", "0000-01-01");
        answers.put("subscriptionAccount", Map.of("qualifyingJoinedOn", "+10000-01-01"));
        answers.put("firstTimeBuyer", Map.of("qualifyingIncomeTaxPaymentYears", 2147483648L));
        answers.put("residence", null);
        var draft = new GuestDraft("test-hash", answers, createdAt, createdAt.plusHours(168));
        when(repository.findByTokenHash(anyString())).thenReturn(Optional.of(draft));
        var service = new GuestDraftService(repository, Clock.fixed(createdAt.toInstant(), ZoneOffset.UTC));

        var restored = service.get("test-token").answers().json();

        assertThat(restored.path("birthDate").asString()).isEqualTo("0000-01-01");
        assertThat(restored.path("subscriptionAccount").path("qualifyingJoinedOn").asString()).isEqualTo("+10000-01-01");
        assertThat(restored.path("firstTimeBuyer").path("qualifyingIncomeTaxPaymentYears").longValue())
                .isEqualTo(2147483648L);
        assertThat(restored.path("residence").isNull()).isTrue();
        assertThat(restored.has("ownsHome")).isFalse();
    }

    /** 자격 분석에 넘긴 답변을 고쳐도 저장본이 안 바뀌고, 조회는 항상 최신 답변인지 확인합니다. */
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
    /** 같은 토큰의 초안이 이미 있으면 409 GUEST_DRAFT_EXISTS인지 확인합니다. */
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
    /** 수정하는 사이 만료·삭제된 초안은 성공으로 처리하지 않고 404인지 확인합니다. */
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

    /** 객체를 로그에 찍어도 초안 토큰이 노출되지 않는지 확인합니다. */
    @Test
    void createdDraftNeverPrintsTheToken() {
        var created = new GuestDraftService.CreatedDraft("secret-token", null);

        assertThat(created.toString()).doesNotContain("secret-token");
    }
}
