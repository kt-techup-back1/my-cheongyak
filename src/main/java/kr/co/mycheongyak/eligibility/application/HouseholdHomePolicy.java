package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Exemption;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.HeldHome;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Home;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HomeOwner;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 세대원 편입 시점과 주택 취득 시점을 먼저 적용하고 제53조의 세대당 주택 수를 계산한다. */
record HouseholdHomePolicy(ReferenceDatePolicy policy, Article53 article) {
    private record Owner(HomeOwner role, String key, Boolean owns, Boolean previous, LocalDate disposed,
                         boolean ascendant, LocalDate birth) {
        boolean holds(Home home) {
            return switch (role) {
                case APPLICANT -> ApplicantRole.SELF.owns(home);
                case SPOUSE -> ApplicantRole.SPOUSE.owns(home);
                case HOUSEHOLD_MEMBER -> (home.role() == HomeOwner.HOUSEHOLD_MEMBER
                        || home.role() == HomeOwner.JOINT_WITH_HOUSEHOLD) && key.equals(home.memberKey());
                default -> false;
            };
        }
    }

    Check evaluate(ProfileAnswersSnapshot input) {
        return evaluate(input, ApplicantRole.SELF);
    }

    Check evaluate(ProfileAnswersSnapshot input, ApplicantRole role) {
        return evaluate(input, role, false);
    }

    Check fewerThanTwo(ProfileAnswersSnapshot input, ApplicantRole role) {
        return evaluate(input, role, true);
    }

    private Check evaluate(ProfileAnswersSnapshot input, ApplicantRole role, boolean forRank) {
        if (!role.sharesHousehold(input, policy.date())) {
            return pending(input.spouse() == null ? "NOT_ANSWERED" : "RULE_NOT_VERIFIED");
        }
        var applicant = input.applicant();
        if (applicant == null || !Boolean.TRUE.equals(applicant.householdMembersComplete())
                || input.maritalStatus() == null || !completeHomes(input)) {
            return pending("NOT_ANSWERED");
        }
        boolean reviewFamily = role == ApplicantRole.SPOUSE && policy.registeredMembers(input.household()).stream()
                .map(member -> role.relative(input, member.facts()))
                .anyMatch(facts -> facts.relationship() == Relationship.LINEAL_DESCENDANT
                        && !Boolean.TRUE.equals(facts.sameResidentRegister()));
        // 법적 세대가 같을 때도 주택은 원래 소유자 키로 한 번만 센다.
        var owners = applicantOwners(applicant);
        if (reviewFamily) {
            // 등본이 다른 자녀의 세대 편입과 무관하게 부부의 확정 소유만 먼저 판단한다.
            owners.add(spouseOwner(input.spouse().facts()));
        } else if (!addFamily(input, owners)) {
            return pending("NOT_ANSWERED");
        }

        var current = input.homes().stream().filter(h -> owners.stream().anyMatch(o -> o.holds(h))).toList();
        var atNotice = current.stream().filter(h -> h.facts().acquiredOn() == null
                || !h.facts().acquiredOn().isAfter(policy.date())).toList();
        boolean changed = owners.stream().anyMatch(o -> o.disposed() != null && !o.disposed().isBefore(policy.date()));
        // 처분 주택의 취득일을 모르면 1호 한정 예외를 확정하지 않는다.
        boolean unknownAcquisition = atNotice.stream().anyMatch(h -> h.facts().acquiredOn() == null);
        // 부부 소유만으로 두 채 이상이면 자녀 편입 여부와 무관하게 1호 한정 예외를 배제한다.
        boolean uncertainSingleHome = reviewFamily && atNotice.size() == 1;
        Integer count = uncertainSingleHome || changed || unknownAcquisition ? null : atNotice.size();
        if (!changed && mixedSmallHomes(atNotice)) {
            return pending("RULE_NOT_VERIFIED");
        }
        var decisions = new ArrayList<Check>();
        for (Owner owner : owners) {
            List<Home> homes = current.stream().filter(owner::holds).toList();
            boolean listed = !homes.isEmpty();
            if (owner.owns() == null || owner.owns() != listed) {
                return pending("NOT_ANSWERED");
            }
            if (forRank) {
                continue;
            }
            var held = new ArrayList<HeldHome>();
            for (Home home : homes) {
                var facts = home.facts();
                var exemption = article.evaluate(facts, count, owner.ascendant(), owner.birth(), owner.previous());
                held.add(new HeldHome(facts.acquiredOn(), exemption));
            }
            decisions.add(policy.homeless(owner.owns(), owner.previous(), owner.disposed(), held));
        }
        if (forRank) {
            return countForRank(owners, atNotice, changed, count, reviewFamily);
        }
        if (reviewFamily) {
            decisions.add(pending("RULE_NOT_VERIFIED"));
        }
        var result = combine(decisions);
        if ("UNKNOWN".equals(policy.householdComplete(true).status()) && "MET".equals(result.status())) {
            return pending("NOT_ANSWERED");
        }
        if (!"UNKNOWN".equals(result.status()) && policy.householdComplete(true).assumedCurrentState()
                && !result.assumedCurrentState()) {
            return new Check(AssumedGroup.HOUSEHOLD, result.status(), true, null);
        }
        return result;
    }

    /** 공고일의 법적 세대에 속한 물리 주택을 공동 소유자 수와 무관하게 한 번씩 센다. */
    private Check countForRank(List<Owner> owners, List<Home> homes, boolean changed, Integer count,
                               boolean reviewFamily) {
        if (changed) {
            return pending("CHANGED_AFTER_REFERENCE_DATE");
        }
        var members = policy.householdComplete(true);
        int confirmed = 0;
        boolean uncertain = false;
        for (var home : homes) {
            if (home.facts().acquiredOn() == null) {
                continue;
            }
            var owner = owners.stream().filter(o -> o.holds(home)).findFirst().orElseThrow();
            var exemption = article.evaluate(home.facts(), count, owner.ascendant(), owner.birth(), owner.previous());
            if (exemption == Exemption.DOES_NOT_APPLY) {
                confirmed++;
                if (confirmed == 2) {
                    return new Check(AssumedGroup.HOUSING, "NOT_MET", members.assumedCurrentState(), null);
                }
            }
            uncertain |= exemption == Exemption.UNKNOWN;
        }

        // 부부만으로 비예외 2채가 확정되지 않으면 자녀의 세대 편입 여부를 먼저 확인한다.
        if (reviewFamily) {
            return pending("RULE_NOT_VERIFIED");
        }
        if ("UNKNOWN".equals(members.status())) {
            return pending("NOT_ANSWERED");
        }
        boolean assumed = members.assumedCurrentState();
        for (var owner : owners) {
            if (Boolean.FALSE.equals(owner.owns())) {
                var clear = policy.homeless(false, owner.previous(), owner.disposed(), List.of());
                if ("UNKNOWN".equals(clear.status())) {
                    return pending(clear.unknownCause());
                }
                assumed |= clear.assumedCurrentState();
            }
        }
        // 완전한 목록이 최대 한 채이면 취득일과 제53조 예외 여부는 결과를 바꾸지 않는다.
        if (homes.size() >= 2 && (count == null || uncertain)) {
            return pending(count == null ? "NOT_ANSWERED" : "RULE_NOT_VERIFIED");
        }
        return new Check(AssumedGroup.HOUSING, "MET", assumed, null);
    }

    private Check combine(List<Check> decisions) {
        for (Check decision : decisions) {
            if ("NOT_MET".equals(decision.status()) && !decision.assumedCurrentState()) {
                return decision;
            }
        }
        if (decisions.stream().anyMatch(c -> "CHANGED_AFTER_REFERENCE_DATE".equals(c.unknownCause()))) {
            return pending("CHANGED_AFTER_REFERENCE_DATE");
        }
        if (decisions.stream().anyMatch(c -> "RULE_NOT_VERIFIED".equals(c.unknownCause()))) {
            return pending("RULE_NOT_VERIFIED");
        }
        if (decisions.stream().anyMatch(c -> "UNKNOWN".equals(c.status()))) {
            return pending("NOT_ANSWERED");
        }
        boolean failed = decisions.stream().anyMatch(c -> "NOT_MET".equals(c.status()));
        boolean assumed = decisions.stream().anyMatch(Check::assumedCurrentState);
        return new Check(AssumedGroup.HOUSING, failed ? "NOT_MET" : "MET", assumed, null);
    }

    private static List<Owner> applicantOwners(ProfileAnswersSnapshot.Applicant applicant) {
        var owners = new ArrayList<Owner>();
        owners.add(new Owner(HomeOwner.APPLICANT, null, applicant.ownsHome(), applicant.ownedHomePreviously(),
                applicant.disposedHomeOn(), false, applicant.birthDate()));
        return owners;
    }

    /** 제43조·제55조의3. 명의를 바꿔도 원본의 주택 소유자 키는 유지한다. */
    Check firstPurchaseHistory(ProfileAnswersSnapshot input, ApplicantRole role) {
        var applicant = input.applicant();
        if (applicant == null || !role.sharesHousehold(input, policy.date()) || input.maritalStatus() == null
                || !Boolean.TRUE.equals(applicant.householdMembersComplete())
                || input.household().stream().anyMatch(m -> m.facts() == null)) {
            return pending("NOT_ANSWERED");
        }
        var owners = applicantOwners(applicant);
        if (!addFamily(input, owners)) {
            return pending("NOT_ANSWERED");
        }
        var partner = role == ApplicantRole.SELF ? HomeOwner.SPOUSE : HomeOwner.APPLICANT;
        boolean missingHistory = false;
        boolean changedAfterNotice = false;
        for (var owner : owners) {
            var sale = owner.disposed();
            if (owner.previous() == null || !owner.previous() && sale != null) {
                missingHistory = true;
                continue;
            }
            if (!owner.previous()) {
                continue;
            }
            if (sale != null && !sale.isBefore(policy.date())) {
                changedAfterNotice = true;
                continue;
            }
            if (owner.role() == partner) {
                if (sale == null) {
                    missingHistory = true;
                    continue;
                }
                if (sale.isBefore(input.spouse().facts().marriedOn())) {
                    continue;
                }
            }
            return policy.householdHistory(false);
        }
        if (changedAfterNotice) {
            return pending("CHANGED_AFTER_REFERENCE_DATE");
        }
        return missingHistory ? pending("NOT_ANSWERED") : policy.householdHistory(true);
    }

    /** 공고일 세대원 키만 반환한다. 미확인 세대와 세대원 없는 경우를 구별한다. */
    java.util.Optional<Set<String>> winningMemberKeys(ProfileAnswersSnapshot input) {
        var keys = new HashSet<String>();
        for (var member : input.household()) {
            if (member.facts() == null || member.memberKey() == null || !keys.add(member.memberKey())) {
                return java.util.Optional.empty();
            }
        }
        var owners = new ArrayList<Owner>();
        if (input.maritalStatus() == null || !addFamily(input, owners)) {
            return java.util.Optional.empty();
        }
        keys.clear();
        for (var owner : owners) {
            if (owner.role() == HomeOwner.HOUSEHOLD_MEMBER) {
                keys.add(owner.key());
            }
        }
        return java.util.Optional.of(keys);
    }

    private static Owner spouseOwner(ProfileAnswersSnapshot.SpouseFacts spouse) {
        return new Owner(HomeOwner.SPOUSE, null, spouse.ownsHome(), spouse.ownedHomePreviously(),
                spouse.disposedHomeOn(), false, spouse.birthDate());
    }

    private boolean addFamily(ProfileAnswersSnapshot input, List<Owner> owners) {
        boolean married = input.maritalStatus() == MaritalStatus.MARRIED;
        if (married) {
            var spouse = input.spouse() == null ? null : input.spouse().facts();
            if (spouse == null || spouse.marriedOn() == null) {
                return false;
            }
            married = policy.spouseAtNotice(spouse).isPresent();
            if (married) {
                owners.add(spouseOwner(spouse));
            }
        }
        for (var member : policy.registeredMembers(input.household())) {
            HouseholdFacts facts = member.facts();
            if (facts.relationship() == null) {
                return false;
            }
            if (facts.relationship() == Relationship.OTHER
                    || (!married && facts.relationship() == Relationship.SPOUSE_LINEAL_ASCENDANT)) {
                continue;
            }
            if (facts.sameResidentRegister() == null || facts.isUnmarried() == null
                    || facts.actuallyResidingTogether() == null) {
                return false;
            }
            boolean spouseRegister = facts.registeredWith() == RegisteredWith.SPOUSE;
            if (facts.registeredWith() != null && spouseRegister == facts.sameResidentRegister()) {
                return false;
            }
            if (facts.registeredWith() == RegisteredWith.BOTH && input.spouse() == null) {
                return false;
            }
            if (spouseRegister && !married) {
                continue;
            }
            if (facts.registeredWith() == null && !Boolean.TRUE.equals(facts.sameResidentRegister())) {
                if (married) {
                    return false;
                }
                continue;
            }
            owners.add(new Owner(HomeOwner.HOUSEHOLD_MEMBER, member.memberKey(), facts.ownsHome(),
                    facts.ownedHomePreviously(), facts.disposedHomeOn(),
                    facts.relationship() == Relationship.LINEAL_ASCENDANT
                            || facts.relationship() == Relationship.SPOUSE_LINEAL_ASCENDANT, facts.birthDate()));
        }
        return true;
    }

    private static boolean completeHomes(ProfileAnswersSnapshot input) {
        var applicant = input.applicant();
        if (!Boolean.TRUE.equals(applicant.ownedHomesComplete()) || applicant.householdOwnedHomeCount() == null
                || applicant.householdOwnedHomeCount() != input.homes().size() || input.homes().size() > 10) {
            return false;
        }
        var keys = new HashSet<String>();
        for (var member : input.household()) {
            if (member.memberKey() == null || !keys.add(member.memberKey()) || member.facts() == null) {
                return false;
            }
        }
        var homeKeys = new HashSet<String>();
        for (var home : input.homes()) {
            if (home.homeKey() == null || !homeKeys.add(home.homeKey()) || home.role() == null || home.facts() == null
                    || home.ownershipNeedsReconfirmation() || Boolean.TRUE.equals(home.facts().hasDifferingCoOwnerTerms())) {
                return false;
            }
            if ((home.role() == HomeOwner.JOINT_APPLICANT_SPOUSE || home.role() == HomeOwner.JOINT_WITH_HOUSEHOLD)
                    && home.facts().hasDifferingCoOwnerTerms() == null) {
                return false;
            }
            boolean family = home.role() == HomeOwner.HOUSEHOLD_MEMBER || home.role() == HomeOwner.JOINT_WITH_HOUSEHOLD;
            if (family ? !keys.contains(home.memberKey()) : home.memberKey() != null) {
                return false;
            }
            if ((home.role() == HomeOwner.SPOUSE || home.role() == HomeOwner.JOINT_APPLICANT_SPOUSE)
                    && (input.spouse() == null || (input.maritalStatus() != MaritalStatus.MARRIED
                    && input.maritalStatus() != MaritalStatus.PRE_MARRIED))) {
                return false;
            }
        }
        return true;
    }

    private boolean mixedSmallHomes(List<Home> homes) {
        if (homes.size() != 2) {
            return false;
        }
        for (int i = 0; i < 2; i++) {
            var area = homes.get(i).facts().exclusiveAreaM2();
            if (area != null && area.compareTo(BigDecimal.valueOf(20)) <= 0
                    && article.smallAndCheap(homes.get(1 - i).facts()) != Exemption.DOES_NOT_APPLY) {
                return true;
            }
        }
        return false;
    }

    private static Check pending(String cause) {
        return new Check(AssumedGroup.HOUSING, "UNKNOWN", false, cause);
    }
}
