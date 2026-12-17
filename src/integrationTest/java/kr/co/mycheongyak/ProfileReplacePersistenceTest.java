package kr.co.mycheongyak;

import kr.co.mycheongyak.member.account.persistence.MemberAccount;
import kr.co.mycheongyak.member.account.persistence.MemberAccountRepository;
import kr.co.mycheongyak.member.account.persistence.MemberSessionRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMember;
import kr.co.mycheongyak.member.profile.persistence.MemberHouseholdMemberRepository;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 프로필 전체 교체가 쓰는 세대원·보유 주택 재정렬과 세대원 삭제를 실제 PostgreSQL에서 검증합니다(#246).
 * 교체 순서와 revision 같은 업무 규칙은 여기서 검사하지 않습니다.
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class ProfileReplacePersistenceTest {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.flyway.enabled", () -> true);
    }

    @Autowired MemberAccountRepository accounts;
    @Autowired MemberSessionRepository sessions;
    @Autowired MemberHouseholdMemberRepository householdMembers;
    @Autowired MemberOwnedHomeRepository ownedHomes;
    @Autowired TransactionTemplate transaction;
    @Autowired JdbcTemplate jdbc;

    /** 세대원 두 명의 순서를 맞바꿔도 PK·안정 키·주택 연결이 그대로 남는지 확인합니다. */
    @Test
    void swappingHouseholdOrderKeepsIdsKeysAndHomeReferences() {
        // Given: 세대원 두 명과 첫 번째 세대원이 공동 소유한 주택이 있습니다.
        long member = newMember();
        long first = insertHousehold(member, "m-0", 0);
        long second = insertHousehold(member, "m-1", 1);
        insertHome(member, "h-0", 0, "JOINT_WITH_HOUSEHOLD", first, true);

        // When: 두 세대원의 순서를 한 번에 바꿉니다.
        transaction.executeWithoutResult(status -> householdMembers.reorderHouseholdMembers(member, List.of("m-1", "m-0")));

        // Then: 순서만 바뀌고 PK·키와 주택의 세대원 연결, 재확인 상태는 같습니다.
        var rows = householdMembers.findByMemberIdOrderBySortOrder(member);
        assertThat(rows).extracting(MemberHouseholdMember::memberKey).containsExactly("m-1", "m-0");
        assertThat(rows).extracting(MemberHouseholdMember::id).containsExactly(second, first);
        var home = ownedHomes.findByMemberIdAndHomeKey(member, "h-0").orElseThrow();
        assertThat(home.householdMemberId()).isEqualTo(first);
        assertThat(home.ownershipNeedsReconfirmation()).isTrue();
    }

    /** 최대 30명을 모두 뒤집어도 한 번에 재정렬되고 각 행의 사실 값이 유지되는지 확인합니다. */
    @Test
    void reversingMaximumHouseholdKeepsEveryRowAndFact() {
        // Given: 상한 30명이 각자 다른 생년월일로 저장돼 있습니다.
        long member = newMember();
        for (int i = 0; i < 30; i++) {
            jdbc.update("insert into member_household_member (member_id, member_key, sort_order, birth_date) "
                    + "values (?, ?, ?, ?::date)", member, "m-" + i, i, "2000-01-" + String.format("%02d", i + 1));
        }
        var reversed = new ArrayList<>(IntStream.range(0, 30).mapToObj(i -> "m-" + i).toList());
        Collections.reverse(reversed);

        // When: 순서를 전부 뒤집습니다.
        transaction.executeWithoutResult(status -> householdMembers.reorderHouseholdMembers(member, reversed));

        // Then: 키 순서만 바뀌고 생년월일은 키에 붙은 채 유지됩니다.
        var rows = householdMembers.findByMemberIdOrderBySortOrder(member);
        assertThat(rows).extracting(MemberHouseholdMember::memberKey).containsExactlyElementsOf(reversed);
        assertThat(rows).allSatisfy(row -> assertThat(row.facts().birthDate().getDayOfMonth())
                .isEqualTo(Integer.parseInt(row.memberKey().substring(2)) + 1));
    }

    /** 보유 주택 10채를 뒤섞어도 재확인 상태·세대원 연결이 키에 붙어 유지되는지 확인합니다. */
    @Test
    void reorderingMaximumOwnedHomesKeepsReconfirmationStateAndOwnerLinks() {
        // Given: 10채 중 짝수 번째는 재확인 대기, 홀수 번째는 세대원 소유입니다.
        long member = newMember();
        long owner = insertHousehold(member, "owner", 0);
        for (int i = 0; i < 10; i++) {
            boolean odd = i % 2 == 1;
            insertHome(member, "h-" + i, i, odd ? "HOUSEHOLD_MEMBER" : "JOINT_APPLICANT_SPOUSE",
                    odd ? owner : null, !odd);
        }
        var shuffled = List.of("h-3", "h-0", "h-9", "h-4", "h-1", "h-8", "h-2", "h-7", "h-5", "h-6");

        // When: 순서를 바꿉니다.
        transaction.executeWithoutResult(status -> ownedHomes.reorderOwnedHomes(member, shuffled));

        // Then: 지정한 순서가 되고 각 키의 소유자·재확인 상태는 그대로입니다.
        var rows = ownedHomes.findByMemberIdOrderBySortOrder(member);
        assertThat(rows).extracting(MemberOwnedHome::homeKey).containsExactlyElementsOf(shuffled);
        assertThat(rows).allSatisfy(row -> {
            boolean odd = Integer.parseInt(row.homeKey().substring(2)) % 2 == 1;
            assertThat(row.householdMemberId()).isEqualTo(odd ? owner : null);
            assertThat(row.ownershipNeedsReconfirmation()).isEqualTo(!odd);
        });
    }

    /** 중복·모르는 키·빠진 키·다른 회원의 키는 거부하고 기존 순서를 바꾸지 않는지 확인합니다. */
    @Test
    void invalidKeyListsAreRejectedWithoutChangingOrder() {
        // Given: 두 회원이 각각 세대원과 주택을 가지고 있습니다.
        long member = newMember();
        long other = newMember();
        insertHousehold(member, "m-0", 0);
        insertHousehold(member, "m-1", 1);
        insertHousehold(other, "other-0", 0);
        insertHome(member, "h-0", 0, "APPLICANT", null, false);
        insertHome(member, "h-1", 1, "APPLICANT", null, false);

        // When/Then: 잘못된 목록은 모두 거부되고 순서는 그대로입니다.
        for (var keys : List.of(List.of("m-0", "m-0"), List.of("m-1", "unknown"), List.of("m-1"),
                List.of("m-1", "m-0", "other-0"), List.of("m-1", "other-0"), List.<String>of())) {
            assertThatThrownBy(() -> transaction.executeWithoutResult(
                    status -> householdMembers.reorderHouseholdMembers(member, keys)))
                    .isInstanceOf(InvalidDataAccessApiUsageException.class)
                    .hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
        for (var keys : List.of(List.of("h-0", "h-0"), List.of("h-1", "unknown"), List.of("h-1"), List.<String>of())) {
            assertThatThrownBy(() -> transaction.executeWithoutResult(
                    status -> ownedHomes.reorderOwnedHomes(member, keys)))
                    .isInstanceOf(InvalidDataAccessApiUsageException.class)
                    .hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(member))
                .extracting(MemberHouseholdMember::memberKey).containsExactly("m-0", "m-1");
        assertThat(ownedHomes.findByMemberIdOrderBySortOrder(member))
                .extracting(MemberOwnedHome::homeKey).containsExactly("h-0", "h-1");
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(other))
                .extracting(MemberHouseholdMember::memberKey).containsExactly("other-0");
    }

    /** 호출자 트랜잭션이 없으면 재정렬을 시작하지 못하는지 확인합니다. */
    @Test
    void reorderRequiresCallerTransaction() {
        // Given: 순서를 바꿀 수 있는 세대원 두 명과 주택 두 채가 있습니다.
        long member = newMember();
        insertHousehold(member, "m-0", 0);
        insertHousehold(member, "m-1", 1);
        insertHome(member, "h-0", 0, "APPLICANT", null, false);
        insertHome(member, "h-1", 1, "APPLICANT", null, false);

        // When/Then: 트랜잭션 밖에서 호출하면 예외가 나고 순서는 바뀌지 않습니다.
        assertThatThrownBy(() -> householdMembers.reorderHouseholdMembers(member, List.of("m-1", "m-0")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> ownedHomes.reorderOwnedHomes(member, List.of("h-1", "h-0")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(member))
                .extracting(MemberHouseholdMember::memberKey).containsExactly("m-0", "m-1");
    }

    /** 재정렬 뒤 호출자가 실패하면 세대원·주택 순서가 모두 되돌아가는지 확인합니다. */
    @Test
    void callerFailureRollsBackReorder() {
        // Given: 세대원과 주택이 각각 두 건입니다.
        long member = newMember();
        insertHousehold(member, "m-0", 0);
        insertHousehold(member, "m-1", 1);
        insertHome(member, "h-0", 0, "APPLICANT", null, false);
        insertHome(member, "h-1", 1, "APPLICANT", null, false);

        // When: 둘 다 재정렬한 뒤 같은 트랜잭션에서 예외가 납니다.
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            householdMembers.reorderHouseholdMembers(member, List.of("m-1", "m-0"));
            ownedHomes.reorderOwnedHomes(member, List.of("h-1", "h-0"));
            throw new IllegalStateException("later step failed");
        })).isInstanceOf(IllegalStateException.class);

        // Then: 두 테이블 모두 원래 순서입니다.
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(member))
                .extracting(MemberHouseholdMember::memberKey).containsExactly("m-0", "m-1");
        assertThat(ownedHomes.findByMemberIdOrderBySortOrder(member))
                .extracting(MemberOwnedHome::homeKey).containsExactly("h-0", "h-1");
    }

    /** 같은 회원을 동시에 재정렬해도 교착이나 중복 순서 없이 한쪽 결과로 끝나는지 확인합니다. */
    @Test
    void concurrentReordersFinishWithOneConsistentOrder() throws Exception {
        // Given: 세대원 5명이 있고 두 요청이 서로 반대 순서를 원합니다.
        long member = newMember();
        for (int i = 0; i < 5; i++) {
            insertHousehold(member, "m-" + i, i);
        }
        var forward = List.of("m-0", "m-1", "m-2", "m-3", "m-4");
        var backward = List.of("m-4", "m-3", "m-2", "m-1", "m-0");
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                // When: 두 트랜잭션이 같은 순간에 서로 다른 순서로 재정렬합니다.
                var barrier = new CyclicBarrier(2);
                var first = pool.submit(() -> reorderAfter(barrier, member, forward));
                var second = pool.submit(() -> reorderAfter(barrier, member, backward));
                first.get(20, TimeUnit.SECONDS);
                second.get(20, TimeUnit.SECONDS);

                // Then: 둘 다 성공하고 최종 순서는 요청 중 하나이며 순서값은 0~4가 한 번씩입니다.
                var keys = householdMembers.findByMemberIdOrderBySortOrder(member).stream()
                        .map(MemberHouseholdMember::memberKey).toList();
                assertThat(keys).isIn(forward, backward);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("select sort_order from member_household_member where member_id = ? "
                + "order by sort_order", Integer.class, member)).containsExactly(0, 1, 2, 3, 4);
    }

    /** 공동 소유 세대원을 삭제해도 주택은 남고 재확인 대상으로 바뀌는지 확인합니다. */
    @Test
    void deletingJointOwnerKeepsHomeAndMarksItForReconfirmation() {
        // Given: 세대원이 지분 45.5%로 공동 소유한 주택과, 다른 세대원 소유 주택이 있습니다.
        long member = newMember();
        long leaving = insertHousehold(member, "leaving", 0);
        long staying = insertHousehold(member, "staying", 1);
        long joint = insertHome(member, "joint", 0, "JOINT_WITH_HOUSEHOLD", leaving, false);
        insertHome(member, "stayer-home", 1, "HOUSEHOLD_MEMBER", staying, false);
        jdbc.update("update member_owned_home set ownership_share_percent = 45.50, has_differing_co_owner_terms = true "
                + "where id = ?", joint);

        // When: 공동 소유 세대원을 삭제합니다.
        int deleted = transaction.execute(status -> householdMembers.deleteKeepingJointHomes(member, "leaving"));

        // Then: 세대원만 사라지고 공동 주택은 같은 PK·키·순서·지분으로 재확인 대기 상태가 됩니다.
        assertThat(deleted).isEqualTo(1);
        assertThat(householdMembers.findByMemberIdAndMemberKey(member, "leaving")).isEmpty();
        var home = ownedHomes.findByMemberIdAndHomeKey(member, "joint").orElseThrow();
        assertThat(jdbc.queryForObject("select id from member_owned_home where member_id = ? and home_key = 'joint'",
                Long.class, member)).isEqualTo(joint);
        assertThat(jdbc.queryForObject("select sort_order from member_owned_home where id = ?", Integer.class, joint))
                .isZero();
        assertThat(home.ownerRole()).isEqualTo(MemberOwnedHome.OwnerRole.JOINT_WITH_HOUSEHOLD);
        assertThat(home.householdMemberId()).isNull();
        assertThat(home.ownershipNeedsReconfirmation()).isTrue();
        assertThat(home.facts().ownershipSharePercent()).isEqualByComparingTo("45.50");
        assertThat(home.facts().hasDifferingCoOwnerTerms()).isTrue();
        var untouched = ownedHomes.findByMemberIdAndHomeKey(member, "stayer-home").orElseThrow();
        assertThat(untouched.householdMemberId()).isEqualTo(staying);
        assertThat(untouched.ownershipNeedsReconfirmation()).isFalse();
    }

    /** 단독 소유 주택이나 당첨 기록이 남은 세대원은 아무것도 바꾸지 않고 거부되는지 확인합니다. */
    @Test
    void deletingMemberStillReferencedByOwnHomeOrWinFailsAtomically() {
        // Given: 세대원 A는 공동 주택과 단독 주택을, 세대원 B는 당첨 기록을 가지고 있습니다.
        long member = newMember();
        long owner = insertHousehold(member, "owner", 0);
        long winner = insertHousehold(member, "winner", 1);
        insertHome(member, "joint", 0, "JOINT_WITH_HOUSEHOLD", owner, false);
        insertHome(member, "sole", 1, "HOUSEHOLD_MEMBER", owner, false);
        jdbc.update("insert into member_winning_record (member_id, owner_role, household_member_id) "
                + "values (?, 'HOUSEHOLD_MEMBER', ?)", member, winner);

        // When/Then: 두 삭제 모두 제약 위반으로 실패합니다.
        assertThatThrownBy(() -> transaction.execute(status -> householdMembers.deleteKeepingJointHomes(member, "owner")))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> transaction.execute(status -> householdMembers.deleteKeepingJointHomes(member, "winner")))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Then: 세대원·주택·당첨 기록과 공동 주택의 소유 연결이 그대로입니다.
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(member)).hasSize(2);
        var joint = ownedHomes.findByMemberIdAndHomeKey(member, "joint").orElseThrow();
        assertThat(joint.householdMemberId()).isEqualTo(owner);
        assertThat(joint.ownershipNeedsReconfirmation()).isFalse();
        assertThat(jdbc.queryForObject("select count(*) from member_winning_record where member_id = ?",
                Long.class, member)).isEqualTo(1L);
    }

    /** 없는 키나 다른 회원의 키로는 아무 행도 바뀌지 않고, 실패 시 롤백되는지 확인합니다. */
    @Test
    void deleteIgnoresUnknownOrForeignKeysAndRollsBackWithCaller() {
        // Given: 두 회원이 각자 세대원과 공동 주택을 가지고 있습니다.
        long member = newMember();
        long other = newMember();
        long mine = insertHousehold(member, "mine", 0);
        long theirs = insertHousehold(other, "theirs", 0);
        insertHome(member, "joint", 0, "JOINT_WITH_HOUSEHOLD", mine, false);
        insertHome(other, "their-joint", 0, "JOINT_WITH_HOUSEHOLD", theirs, false);

        // When: 없는 키와 다른 회원의 키로 삭제합니다.
        int unknown = transaction.execute(status -> householdMembers.deleteKeepingJointHomes(member, "missing"));
        int foreign = transaction.execute(status -> householdMembers.deleteKeepingJointHomes(member, "theirs"));

        // Then: 아무것도 바뀌지 않습니다.
        assertThat(unknown).isZero();
        assertThat(foreign).isZero();
        assertThat(householdMembers.findByMemberIdOrderBySortOrder(other)).hasSize(1);
        assertThat(ownedHomes.findByMemberIdAndHomeKey(other, "their-joint").orElseThrow().householdMemberId())
                .isEqualTo(theirs);

        // When: 정상 삭제 뒤 같은 트랜잭션에서 예외가 납니다.
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            householdMembers.deleteKeepingJointHomes(member, "mine");
            throw new IllegalStateException("later step failed");
        })).isInstanceOf(IllegalStateException.class);

        // Then: 세대원과 공동 주택의 연결이 모두 되돌아갑니다.
        assertThat(householdMembers.findByMemberIdAndMemberKey(member, "mine")).isPresent();
        var joint = ownedHomes.findByMemberIdAndHomeKey(member, "joint").orElseThrow();
        assertThat(joint.householdMemberId()).isEqualTo(mine);
        assertThat(joint.ownershipNeedsReconfirmation()).isFalse();
    }

    private void reorderAfter(CyclicBarrier barrier, long member, List<String> keys) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        transaction.executeWithoutResult(status -> householdMembers.reorderHouseholdMembers(member, keys));
    }

    private long newMember() {
        return accounts.save(new MemberAccount(null, null, sessions.databaseTime())).id();
    }

    private long insertHousehold(long member, String key, int order) {
        return jdbc.queryForObject("insert into member_household_member (member_id, member_key, sort_order) "
                + "values (?, ?, ?) returning id", Long.class, member, key, order);
    }

    private long insertHome(long member, String key, int order, String role, Long householdMember, boolean reconfirm) {
        return jdbc.queryForObject("""
                insert into member_owned_home (member_id, home_key, sort_order, owner_role, household_member_id,
                    ownership_needs_reconfirmation)
                values (?, ?, ?, ?, ?, ?) returning id
                """, Long.class, member, key, order, role, householdMember, reconfirm);
    }
}
