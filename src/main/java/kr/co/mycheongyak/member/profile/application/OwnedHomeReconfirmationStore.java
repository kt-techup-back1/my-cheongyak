package kr.co.mycheongyak.member.profile.application;

import kr.co.mycheongyak.common.ApiException;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHome.OwnerRole;
import kr.co.mycheongyak.member.profile.persistence.MemberOwnedHomeRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** 재확인 대기 주택에 적용할 명시적 처분·귀속 변경을 저장하는 프로필 이관 기반입니다. */
@Component
public class OwnedHomeReconfirmationStore {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final JdbcClient jdbc;
    private final Clock clock;
    private final MemberOwnedHomeRepository homes;

    public OwnedHomeReconfirmationStore(JdbcClient jdbc, Clock clock, MemberOwnedHomeRepository homes) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.homes = homes;
    }

    /**
     * 프로필 잠금 → 현재 revision 확인 → 같은 회원의 주택만 처리합니다.
     * 호출자는 주택 변경을 모두 마친 뒤 프로필을 다시 읽고 마지막에 한 번만 버전을 올립니다.
     *
     * @param memberId 인증된 회원
     * @param expectedRevision 사용자가 확인한 프로필 revision
     * @param homeKey 서버가 발급한 보유 주택의 안정 키
     * @param change v2로 명시 제출하고 유효성을 확인한 재확인 지시
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void apply(long memberId, long expectedRevision, String homeKey, Change change) {
        long revision = jdbc.sql("select revision from member_profile where member_id = ? for update")
                .param(memberId).query(Long.class).optional().orElseThrow(ApiException::stateConflict);
        if (revision != expectedRevision) {
            throw ApiException.stateConflict();
        }
        long homeId = jdbc.sql("""
                select id from member_owned_home
                where member_id = ? and home_key = ? and ownership_needs_reconfirmation for update
                """).params(memberId, homeKey).query(Long.class).optional().orElseThrow(ApiException::stateConflict);

        switch (change) {
            case KeepSole ignored -> setOwner(memberId, homeId, OwnerRole.APPLICANT, null, new BigDecimal("100.00"), false);
            case KeepJoint joint -> {
                if (joint.householdMemberId() != null) {
                    boolean valid = jdbc.sql("select exists (select 1 from member_household_member where member_id = ? and id = ?)")
                            .params(memberId, joint.householdMemberId()).query(Boolean.class).single();
                    if (!valid) {
                        throw ApiException.invalidRequest();
                    }
                }
                setOwner(memberId, homeId, joint.householdMemberId() == null ? OwnerRole.JOINT_APPLICANT_SPOUSE : OwnerRole.JOINT_WITH_HOUSEHOLD,
                        joint.householdMemberId(), joint.ownershipSharePercent(), joint.hasDifferingCoOwnerTerms());
            }
            case Disposed disposed -> dispose(memberId, homeId, disposed.on());
            case StillUncertain ignored -> { /* 주택과 재확인 표시를 그대로 둡니다. */ }
        }
    }

    private void setOwner(long memberId, long homeId, OwnerRole role, Long householdMemberId,
                          BigDecimal ownershipSharePercent, boolean hasDifferingCoOwnerTerms) {
        if (homes.resolveReconfirmationKeep(memberId, homeId, role, householdMemberId, ownershipSharePercent, hasDifferingCoOwnerTerms) != 1) {
            throw ApiException.stateConflict();
        }
    }

    private void dispose(long memberId, long homeId, LocalDate on) {
        if (on == null || on.isAfter(LocalDate.now(clock.withZone(SEOUL)))) {
            throw ApiException.invalidRequest();
        }
        jdbc.sql("""
                update member_profile set owned_home_previously = true,
                    disposed_home_on = greatest(disposed_home_on, :disposal)
                where member_id = :memberId
                """).param("disposal", on).param("memberId", memberId).update();
        if (homes.deleteReconfirmedDisposedHome(memberId, homeId) != 1) {
            throw ApiException.stateConflict();
        }
        jdbc.sql("""
                update member_profile set household_owned_home_count = greatest(household_owned_home_count - 1, 0)
                where member_id = :memberId and household_owned_home_count is not null
                """).param("memberId", memberId).update();
        jdbc.sql("""
                update member_profile p set owns_home = false
                where p.member_id = :memberId and p.owned_homes_complete and not exists (
                        select 1 from member_owned_home h where h.member_id = p.member_id
                          and h.owner_role in ('APPLICANT', 'JOINT_APPLICANT_SPOUSE', 'JOINT_WITH_HOUSEHOLD')
                    )
                """).param("memberId", memberId).update();
    }

    public sealed interface Change permits KeepSole, KeepJoint, Disposed, StillUncertain {
    }

    public record KeepSole() implements Change {
    }

    /** null이면 본인과 배우자의 공동 소유, 값이 있으면 확인된 세대원과의 공동 소유입니다. */
    public record KeepJoint(Long householdMemberId, BigDecimal ownershipSharePercent, boolean hasDifferingCoOwnerTerms)
            implements Change {
        public KeepJoint {
            if (ownershipSharePercent == null || ownershipSharePercent.signum() <= 0 || ownershipSharePercent.scale() > 2
                    || ownershipSharePercent.compareTo(BigDecimal.valueOf(100)) > 0) {
                throw ApiException.invalidRequest();
            }
        }
    }

    public record Disposed(LocalDate on) implements Change {
    }

    public record StillUncertain() implements Change {
    }
}
