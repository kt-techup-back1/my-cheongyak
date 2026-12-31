package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.validation.RequestSchemaValidator;
import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** OpenAPI의 저장 대상 필드가 저장 → 조회를 거쳐 같은 이름과 값으로 돌아오는지 확인합니다(#242). */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ProfileFieldRoundTripIntegrationTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
        properties.add("my-cheongyak.privacy.family-profile-collection-enabled", () -> true);
        properties.add("my-cheongyak.privacy.sensitive-profile-collection-enabled", () -> true);
    }

    /** factAsOfDate는 그룹 확인일과 함께 보내면 사라지므로 따로 확인합니다. */
    private static final String EVERY_FIELD = """
            {"clientSchemaVersion":2,"maritalStatus":"MARRIED","applyingWith":"SPOUSE",
             "birthDate":"1990-01-02","isHouseholder":true,"ownsHome":true,"ownedHomePreviously":true,
             "disposedHomeOn":"2020-02-03","hasWinningHistory":true,"hasDisqualifiedWinCancellation":true,
             "disqualifiedWonOn":"2019-03-04",
             "winningHistory":[{"wonOn":"2018-01-01","type":"APT","supplyCategory":"SP_NEW",
                 "specialSupplyExemptionType":"NONE","rewinningRestrictionUntil":"2028-01-01"}],
             "subscriptionAccount":{"hasAccount":true,"type":"HOUSING_SUBSCRIPTION_SAVINGS",
                 "qualifyingJoinedOn":"2011-01-01","recognizedAmountWon":1100,"openedOn":"2010-01-01",
                 "recognizedPaymentCount":12,"recognizedPaymentWon":1200,"depositWon":1300,"wasUsedForWinning":false},
             "residence":{"current":{"sidoCode":"41","sigunguCode":"41135"},
                 "continuousSince":[{"level":"SIDO","regionCode":"41","since":"2015-01-01"},
                                    {"level":"HOUSING_AREA","regionCode":"41130","since":"2016-01-01"}],
                 "overseasStayExceeded":"YES","overseasStayBusinessExempt":true,"currentlyInKorea":false},
             "household":[{"relationship":"LINEAL_ASCENDANT","birthDate":"1960-01-01","ownsHome":true,
                 "joinedHouseholdOn":"2017-01-01","ownsHomePreviously":true,"disposedHomeOn":"2014-01-01",
                 "sameResidentRegister":true,"registeredWith":"APPLICANT","actuallyResidingTogether":true,
                 "isUnmarried":false,"overseasStayExceeded":"NO","spouseOwnsHome":true,"isAdopted":true,
                 "adoptedOn":"1995-01-01","winningHistory":[{"wonOn":"2017-05-05","type":"APT"}]}],
             "householdSize":3,"childCount":1,"unbornChildCount":1,"isSingleParentHousehold":false,
             "householdMembersComplete":true,"householdOwnedHomeCount":2,"ownedHomesComplete":true,
             "ownedHomes":[
                 {"ownerRole":"APPLICANT","assetKind":"HOUSE","housingKind":"APARTMENT","exclusiveAreaM2":59.99,
                  "officialPriceWon":2100,"officialPriceBaseYear":2024,"acquisitionPriceWon":2200,
                  "ownershipSharePercent":50.50,"acquisitionReason":"PURCHASE","acquiredFromOriginalSupply":true,
                  "locatedInMetroArea":true,"locatedInNonUrbanOrMyeon":false,"relocatedFromLocation":true,
                  "livedInBeforeAcquisitionOneYear":true,"useApprovedOn":"2001-01-01","builtYear":2000,
                  "acquiredOn":"2002-01-01","hasDifferingCoOwnerTerms":true},
                 {"ownerRole":"HOUSEHOLD_MEMBER","householdMemberIndex":0,"assetKind":"HOUSE","housingKind":"DETACHED"}],
             "monthlyApplicantIncomeWon":3100,"employmentStartedOn":"2012-01-01","totalEmploymentMonths":100,
             "marriagePlannedOn":"2015-01-01","paidIncomeTaxForFiveYears":true,"monthlyHouseholdIncomeWon":3200,
             "householdAssetsWon":3300,"realEstateAssetsWon":3400,"carValueWon":3500,"dualIncome":true,
             "youthStatus":"EMPLOYED","graduatedOn":"2011-02-01","monthlyParentIncomeWon":3600,
             "parentAssetsWon":3700,"supportStatus":"NONE",
             "spouse":{"marriedOn":"2015-05-05","remarriedToSamePerson":false,"sameResidentRegisterAsApplicant":true,"ownsHome":false,
                 "ownedHomePreviously":true,"disposedHomeOn":"2013-01-01","hasWinningHistory":true,
                 "hasDisqualifiedWinCancellation":true,"disqualifiedWonOn":"2012-01-01",
                 "winningHistory":[{"wonOn":"2011-01-01","type":"APT"}],"monthlyIncomeWon":4100,
                 "birthDate":"1991-01-01","isHouseholder":false,"paidIncomeTaxForFiveYears":false,
                 "residence":{"current":{"sidoCode":"11","sigunguCode":"11680"},
                     "continuousSince":[{"level":"SIDO","regionCode":"11","since":"2016-06-06"}],
                     "overseasStayExceeded":"NO","overseasStayBusinessExempt":false,"currentlyInKorea":true},
                 "subscriptionAccount":{"hasAccount":true,"type":"SUBSCRIPTION_DEPOSIT",
                     "openedOn":"2013-01-01","depositWon":4200}},
             "factConfirmationDates":{"householdConfirmedOn":"2025-01-01","housingConfirmedOn":"2025-02-01",
                 "incomeAssetConfirmedOn":"2025-03-01","subscriptionConfirmedOn":"2025-04-01",
                 "incomeReferenceYear":2024,"assetReferenceYear":2025}}
            """;

    @Autowired MemberProfileService service;
    @Autowired ProfileAnswerReader reader;
    @Autowired ProfileDraftStorage storage;
    @Autowired MemberAccountRepository members;
    @Autowired TransactionTemplate transactions;
    @Autowired RequestSchemaValidator schemas;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;

    @Test
    void everyProfileFieldSurvivesSaveAndRead() {
        // Given: 저장 대상 필드를 모두 채운 회원 입력입니다.
        var input = json.readTree(EVERY_FIELD);
        long id = newMember();

        // When: 저장한 뒤 새로 조회합니다.
        service.createProfile(id, input);
        JsonNode saved = service.profile(id);

        // Then: 보낸 필드가 같은 이름과 값으로 돌아오고 응답은 계약을 지킵니다.
        assertContains(input, saved, "$", Set.of("clientSchemaVersion", "householdMemberIndex"));
        schemas.validateResponse("Profile", saved);
        var answers = reader.findMemberAnswers(id).orElseThrow();
        assertThat(answers.applicant().paidIncomeTaxForFiveYears()).isTrue();
        assertThat(answers.spouse().facts().paidIncomeTaxForFiveYears()).isFalse();
        assertThat(answers.spouse().facts().remarriedToSamePerson()).isFalse();
        assertThat(answers.household().getFirst().facts().ownsHomePreviously()).isTrue();
        assertThat(saved.at("/ownedHomes/1/ownerMemberKey")).isEqualTo(saved.at("/household/0/memberKey"));
        assertThat(jdbc.queryForObject("select paid_income_tax_for_five_years from member_profile where member_id = ?",
                Boolean.class, id)).isTrue();
        assertThat(jdbc.queryForObject(
                "select paid_income_tax_for_five_years from member_profile_spouse where member_id = ?",
                Boolean.class, id)).isFalse();

        // When: 조회한 값을 바꾸지 않고 다시 교체합니다.
        var update = (ObjectNode) input.deepCopy();
        update.put("revision", 0);
        update.set("household", saved.get("household").deepCopy());
        update.set("ownedHomes", saved.get("ownedHomes").deepCopy());
        update.path("ownedHomes").forEach(home -> ((ObjectNode) home).remove("ownershipNeedsReconfirmation"));
        JsonNode replaced = service.updateProfile(id, update);

        // Then: 교체 경로에서도 값이 그대로입니다.
        assertContains(input, replaced, "$", Set.of("clientSchemaVersion", "householdMemberIndex"));
    }

    @Test
    void draftImportKeepsTheSameFieldNames() {
        // Given: 회원 전용 필드를 뺀 비회원 초안입니다.
        var draft = (ObjectNode) json.readTree(EVERY_FIELD);
        draft.remove("clientSchemaVersion");
        for (var person : new ObjectNode[]{draft, (ObjectNode) draft.get("spouse")}) {
            person.remove("hasDisqualifiedWinCancellation");
            person.remove("disqualifiedWonOn");
        }
        schemas.validate("GuestAnswers", draft);
        long id = newMember();

        // When: 초안 이관 저장 경로를 거쳐 조회합니다.
        transactions.executeWithoutResult(status -> storage.insert(id, draft, OffsetDateTime.now()));

        // Then: 같은 이름과 값이 남습니다.
        assertContains(draft, service.profile(id), "$", Set.of("householdMemberIndex"));
    }

    @Test
    void factAsOfDateSurvivesWithoutGroupDates() {
        long id = newMember();
        service.createProfile(id, json.readTree("{\"factAsOfDate\":\"2025-01-01\"}"));
        assertThat(service.profile(id).path("factAsOfDate").asString()).isEqualTo("2025-01-01");
    }

    /** 계약에 필드가 추가되면 왕복 입력도 함께 늘리도록 막습니다. */
    @Test
    void roundTripInputCoversEveryStoredContractField() throws IOException {
        JsonNode contract;
        try (var stream = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            contract = new YAMLMapper().readTree(stream).path("components").path("schemas");
        }
        var input = json.readTree(EVERY_FIELD);
        var profile = contract.path("Profile").path("properties");
        assertCovers(profile, input, "revision", "spouseResetConfirmed", "factAsOfDate");
        assertCovers(profile.path("spouse").path("properties"), input.path("spouse"));
        assertCovers(contract.path("HouseholdMember").path("properties"), input.at("/household/0"), "memberKey");
        assertCovers(contract.path("OwnedHome").path("properties"), input.at("/ownedHomes/0"), "homeKey",
                "ownerMemberKey", "householdMemberIndex", "ownershipNeedsReconfirmation",
                "reconfirmationResolution", "reconfirmedDisposedOn");
        assertCovers(contract.path("WinningRecord").path("properties"), input.at("/winningHistory/0"));
        assertCovers(contract.path("SubscriptionAnswer").path("properties"), input.path("subscriptionAccount"));
        assertCovers(contract.path("Residence").path("properties"), input.path("residence"));
        assertCovers(contract.path("FactConfirmationDates").path("properties"), input.path("factConfirmationDates"));
    }

    private static void assertCovers(JsonNode properties, JsonNode input, String... notStored) {
        assertThat(properties.isEmpty()).isFalse();
        assertThat(input.propertyNames())
                .containsAll(properties.propertyNames().stream().filter(name -> !Set.of(notStored).contains(name))
                        .toList());
    }

    private static void assertContains(JsonNode expected, JsonNode actual, String path, Set<String> ignored) {
        if (expected.isObject()) {
            expected.properties().stream().filter(field -> !ignored.contains(field.getKey())).forEach(field ->
                    assertContains(field.getValue(), actual.path(field.getKey()), path + "." + field.getKey(), ignored));
        } else if (expected.isArray()) {
            assertThat(actual.size()).as(path).isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertContains(expected.get(i), actual.get(i), path + "[" + i + "]", ignored);
            }
        } else if (expected.isNumber()) {
            assertThat(actual.isNumber()).as(path).isTrue();
            assertThat(actual.decimalValue()).as(path).isEqualByComparingTo(expected.decimalValue());
        } else {
            assertThat(actual).as(path).isEqualTo(expected);
        }
    }

    private long newMember() {
        return members.save(new MemberAccount(null, null, OffsetDateTime.now())).id();
    }
}
