package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.answer.application.ProfileCollectionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileConfirmationPolicyTest {
    private final ProfileConfirmationPolicy confirmations = new ProfileConfirmationPolicy(new ProfileCollectionPolicy(false, true));
    private final JsonMapper json = JsonMapper.builder().build();

    private ObjectNode original() {
        return (ObjectNode) json.readTree("""
                {"childCount":0,"ownsHome":false,"monthlyApplicantIncomeWon":0,
                 "subscriptionAccount":{"hasAccount":false},"factConfirmationDates":{
                 "householdConfirmedOn":"2025-01-01","housingConfirmedOn":"2025-01-02",
                 "incomeAssetConfirmedOn":"2025-01-03","subscriptionConfirmedOn":"2025-01-04",
                 "incomeReferenceYear":2024,"assetReferenceYear":2025}}
                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {"householdConfirmedOn", "housingConfirmedOn", "incomeAssetConfirmedOn", "subscriptionConfirmedOn"})
    void rejectsNewDateOnPartialGroup(String field) {
        var input = json.createObjectNode().put("ownsHome", true);
        input.putObject("factConfirmationDates").put(field, "2025-02-01");
        assertThatThrownBy(() -> confirmations.apply(original(), input, input.deepCopy()))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(400));
    }

    @Test
    void invalidatesOnlyIncomeWithBothYearsAndKeepsIdenticalDates() {
        var old = original();
        var next = old.deepCopy();
        next.remove("factConfirmationDates");
        confirmations.apply(old, next.deepCopy(), next);
        assertThat(next).isEqualTo(old);
        next.putNull("monthlyApplicantIncomeWon");
        confirmations.apply(old, next.deepCopy(), next);
        var expected = original();
        expected.putNull("monthlyApplicantIncomeWon");
        var dates = expected.withObject("factConfirmationDates");
        dates.remove("incomeAssetConfirmedOn");
        dates.remove("incomeReferenceYear");
        dates.remove("assetReferenceYear");
        assertThat(next).isEqualTo(expected);
    }

    @Test
    void explicitNullBlocksLegacyFallback() {
        var previous = json.createObjectNode().put("factAsOfDate", "2025-01-01");
        var next = previous.deepCopy();
        next.putObject("factConfirmationDates").putNull("housingConfirmedOn");
        confirmations.apply(previous, next.deepCopy(), next);
        assertThat(next.has("factAsOfDate")).isFalse();
        assertThat(next.has("factConfirmationDates")).isFalse();
    }

    @Test
    void legacyOmissionKeepsBothHistoriesAndExplicitNullClearsTheDate() {
        var before = original().put("maritalStatus", "MARRIED").put("applyingWith", "SPOUSE")
                .put("hasDisqualifiedWinCancellation", true).put("disqualifiedWonOn", "2025-01-01");
        before.putObject("spouse").put("hasDisqualifiedWinCancellation", false);
        var input = json.createObjectNode().put("applyingWith", "SPOUSE");
        input.putObject("spouse");
        var merged = ProfileReplacementInput.merge(before, input);
        assertThat(merged.path("hasDisqualifiedWinCancellation").asBoolean()).isTrue();
        assertThat(merged.path("disqualifiedWonOn").asString()).isEqualTo("2025-01-01");
        assertThat(merged.path("spouse")).isEqualTo(before.path("spouse"));
        input.putNull("disqualifiedWonOn");
        assertThat(ProfileReplacementInput.merge(before, input).path("disqualifiedWonOn").isNull()).isTrue();
    }

    @Test
    void cancellationChangeInvalidatesOnlyHousing() {
        var next = original().put("hasDisqualifiedWinCancellation", false);
        confirmations.apply(original(), next.deepCopy(), next);
        var expected = original().put("hasDisqualifiedWinCancellation", false);
        expected.withObject("factConfirmationDates").remove("housingConfirmedOn");
        assertThat(next).isEqualTo(expected);
    }

    @Test
    void changingHousingDoesNotAdvanceConfirmation() {
        var next = original().put("ownsHome", true);
        confirmations.apply(original(), next.deepCopy(), next);
        var expected = original().put("ownsHome", true);
        expected.withObject("factConfirmationDates").remove("housingConfirmedOn");
        assertThat(next).isEqualTo(expected);
    }

    @Test
    void excludesGatedFieldsAndRequiresAnswersForApplicableFacts() {
        var disabled = new ProfileConfirmationPolicy(new ProfileCollectionPolicy(false, false));
        var input = (ObjectNode) json.readTree("""
                {"maritalStatus":"SINGLE","applyingWith":"ALONE","ownsHome":false,
                 "ownedHomePreviously":false,"hasWinningHistory":false,"subscriptionAccount":{"hasAccount":false},
                 "residence":{"current":{"sidoCode":"28","sigunguCode":"28110"}},
                 "monthlyHouseholdIncomeWon":0,"householdAssetsWon":0,"realEstateAssetsWon":0,"carValueWon":0,
                 "factConfirmationDates":{"householdConfirmedOn":"2025-01-01","housingConfirmedOn":"2025-01-01",
                 "incomeAssetConfirmedOn":"2025-01-01","subscriptionConfirmedOn":"2025-01-01",
                 "incomeReferenceYear":2024,"assetReferenceYear":2024}}
                """);
        var next = input.deepCopy();
        disabled.apply(json.createObjectNode(), input, next);
        assertThat(next).isEqualTo(input);
        invalid(confirmations, input);
        invalid(disabled, input.deepCopy().putNull("carValueWon"));
        invalid(disabled, input.deepCopy().put("maritalStatus", "PRE_MARRIED"));
        invalid(disabled, input.deepCopy().put("ownedHomePreviously", true));
        invalid(disabled, input.deepCopy().put("hasWinningHistory", true));
        invalid(disabled, input.deepCopy().put("ownsHome", true));
        invalid(disabled, input.deepCopy().put("applyingWith", "SPOUSE"));
        invalid(disabled, input.deepCopy().put("youthStatus", "EMPLOYED"));
        var seoul = input.deepCopy();
        seoul.withObject("residence").withObject("current").put("sidoCode", "11");
        invalid(disabled, seoul);
        var foreign = input.deepCopy();
        foreign.withObject("residence").put("overseasStayExceeded", "YES");
        invalid(disabled, foreign);
        var deposit = input.deepCopy();
        deposit.withObject("subscriptionAccount").put("hasAccount", true)
                .put("type", "SUBSCRIPTION_DEPOSIT").put("openedOn", "2020-01-01");
        invalid(disabled, deposit);
        deposit.withObject("subscriptionAccount").put("depositWon", 0);
        disabled.apply(json.createObjectNode(), deposit, deposit.deepCopy());
        deposit.withObject("subscriptionAccount").put("type", "SUBSCRIPTION_INSTALLMENT");
        invalid(disabled, deposit);
        deposit.withObject("subscriptionAccount").put("recognizedPaymentCount", 0).put("recognizedPaymentWon", 0);
        disabled.apply(json.createObjectNode(), deposit, deposit.deepCopy());
    }

    @Test
    void conditionalFamilyAndSensitiveFactsCountOnlyWhenApplicable() {
        var enabled = new ProfileConfirmationPolicy(new ProfileCollectionPolicy(true, true));
        var input = (ObjectNode) json.readTree("""
                {"maritalStatus":"MARRIED","applyingWith":"SPOUSE","householdSize":2,"childCount":0,
                 "householdMembersComplete":false,"unbornChildCount":0,
                 "spouse":{"marriedOn":"2020-01-01","sameResidentRegisterAsApplicant":false,"monthlyIncomeWon":0},
                 "dualIncome":true,"monthlyHouseholdIncomeWon":0,"householdAssetsWon":0,"realEstateAssetsWon":0,
                 "carValueWon":0,"factConfirmationDates":{"householdConfirmedOn":"2025-01-01",
                 "incomeAssetConfirmedOn":"2025-01-01","incomeReferenceYear":2024,"assetReferenceYear":2024}}
                """);
        enabled.apply(json.createObjectNode(), input, input.deepCopy());
        // 태아 수는 별도 동의를 거부할 수 있으므로 비어 있어도 확인일을 남기고, 0명으로 바꾸지 않습니다(#376).
        var refused = input.deepCopy();
        refused.remove("unbornChildCount");
        var next = refused.deepCopy();
        enabled.apply(json.createObjectNode(), refused, next);
        assertThat(next).isEqualTo(refused);
        var missing = input.deepCopy();
        missing.withObject("spouse").remove("monthlyIncomeWon");
        invalid(enabled, missing);
        var years = input.deepCopy();
        years.withObject("factConfirmationDates").putNull("assetReferenceYear");
        invalid(enabled, years);
    }

    @Test
    void withdrawingUnbornConsentKeepsHouseholdConfirmation() {
        var before = original().put("unbornChildCount", 1);
        var withdrawn = original().putNull("unbornChildCount");
        var next = withdrawn.deepCopy();
        confirmations.apply(before, withdrawn, next);
        assertThat(next).isEqualTo(withdrawn);

        // 다른 가구 사실이 함께 바뀌거나 태아 수가 다른 값이 되면 이전 확인일을 비웁니다.
        for (var changed : List.of(original().putNull("unbornChildCount").put("childCount", 7),
                original().put("unbornChildCount", 2))) {
            var result = changed.deepCopy();
            confirmations.apply(before, changed, result);
            assertThat(result.path("factConfirmationDates").has("householdConfirmedOn")).isFalse();
        }
    }

    private void invalid(ProfileConfirmationPolicy policy, ObjectNode input) {
        assertThatThrownBy(() -> policy.apply(json.createObjectNode(), input, input.deepCopy()))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.status()).isEqualTo(400));
    }
}
