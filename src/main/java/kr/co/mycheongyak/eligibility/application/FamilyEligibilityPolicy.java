package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.application.EligibilityResult.AssumedGroup;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Adoption;
import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Check;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.HouseholdFacts;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.RegisteredWith;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;

import java.util.HashSet;

/** 공고일 현재 신청 명의자의 가족 요건만 평가한다. 세대주·세대 무주택은 별도 조건이다. */
record FamilyEligibilityPolicy(ReferenceDatePolicy policy) {
    private enum Evidence { QUALIFIES, EXCLUDED, MISSING, DOCUMENT_REQUIRED, ADOPTION }

    Check evaluate(FamilySupply supply, ProfileAnswersSnapshot profile) {
        return evaluate(supply, profile, ApplicantRole.SELF);
    }

    Check evaluate(FamilySupply supply, ProfileAnswersSnapshot profile, ApplicantRole role) {
        return evaluate(supply, profile, role, false);
    }

    Check evaluate(FamilySupply supply, ProfileAnswersSnapshot profile, ApplicantRole role, boolean commonRules) {
        // 두 명의가 공유하는 혼인 사건은 자녀 목록의 완성 여부와 독립적으로 평가한다.
        if (supply == FamilySupply.NEWLYWED) {
            var spouse = profile.spouse() == null ? null : profile.spouse().facts();
            if (role == ApplicantRole.SPOUSE && spouse == null) {
                return pending("NOT_ANSWERED");
            }
            var marriage = policy.newlywed(profile.maritalStatus(), spouse == null ? null : spouse.marriedOn());
            if (commonRules && "MET".equals(marriage.status()) && !Boolean.FALSE.equals(spouse.remarriedToSamePerson())) {
                return new Check(marriage.group(), "UNKNOWN", false, "NOT_ANSWERED",
                        "현재 배우자와 이혼 후 재혼했다면 이전 혼인기간을 합산해 공고일 기준 7년 이내인지 확인하세요.");
            }
            return marriage;
        }
        if (!role.sharesHousehold(profile, policy.date())) {
            return pending(profile.spouse() == null ? "NOT_ANSWERED" : "RULE_NOT_VERIFIED");
        }
        var applicant = profile.applicant();
        if (applicant == null || !Boolean.TRUE.equals(applicant.householdMembersComplete())) {
            return pending("NOT_ANSWERED");
        }
        boolean elder = supply == FamilySupply.ELDERLY_PARENT_SUPPORT;
        int required = supply == FamilySupply.MULTI_CHILD ? 2 : 1;
        int confirmed = 0;
        int missing = 0;
        int documents = 0;
        int adoptions = 0;
        int unborn = 0;
        int descendants = 0;
        var keys = new HashSet<String>();
        for (var member : profile.household()) {
            if (member.memberKey() == null || !keys.add(member.memberKey())) {
                return pending("NOT_ANSWERED");
            }
            var facts = role.relative(profile, member.facts());
            if (facts == null || facts.relationship() == null) {
                missing++;
                continue;
            }
            if (facts.relationship() == Relationship.LINEAL_DESCENDANT) {
                descendants++;
            }
            var evidence = elder ? elder(profile, facts) : child(supply, facts);
            if (role == ApplicantRole.SPOUSE && !elder && evidence == Evidence.QUALIFIES) {
                // 이 프로필의 직계비속은 저장한 회원 기준이다. 혼인일이나 등본만으로 친자 관계를 증명할 수 없다.
                evidence = Evidence.DOCUMENT_REQUIRED;
            }
            if (role == ApplicantRole.SPOUSE && elder && evidence == Evidence.MISSING
                    && Boolean.FALSE.equals(profile.spouse().facts().sameResidentRegisterAsApplicant())
                    && Boolean.TRUE.equals(facts.sameResidentRegister())
                    && facts.birthDate() != null && facts.spouseOwnsHome() != null) {
                // 분리세대에서 배우자 기준으로 재사용할 수 없는 동거 기간·거주 사실만 증빙으로 확인한다.
                evidence = Evidence.DOCUMENT_REQUIRED;
            }
            switch (evidence) {
                case QUALIFIES -> confirmed++;
                case MISSING -> missing++;
                case DOCUMENT_REQUIRED -> documents++;
                case ADOPTION -> adoptions++;
                case EXCLUDED -> { }
            }
        }
        if (!elder) {
            // 총 자녀 수만으로 손자녀를 구별하거나 누락된 생년월일을 채울 수 없다.
            if (applicant.childCount() != null && applicant.childCount() < descendants) {
                return pending("NOT_ANSWERED");
            }
            if (applicant.childCount() != null && applicant.childCount() > descendants) {
                missing += Math.min(required, applicant.childCount() - descendants);
            }
            if (applicant.unbornChildCount() == null) {
                missing += required;
            } else {
                unborn = applicant.unbornChildCount();
            }
        }
        int possible = confirmed + documents + adoptions + unborn;
        if (confirmed < required && possible >= required) {
            if (adoptions == 0 && unborn == 0) {
                return pending("RULE_NOT_VERIFIED");
            }
            String guidance = "신청 명의자와 자녀의 가족관계를 확인하세요.";
            if (unborn > 0) {
                guidance += " 공고일 당시 임신 사실을 확인할 수 있는 임신진단서 또는 출생증명서를 확인하세요.";
            }
            if (adoptions > 0) {
                guidance += " 공고일 당시 입양관계를 입양관계증명서 또는 친양자입양관계증명서로 확인하세요.";
            }
            return new Check(AssumedGroup.HOUSEHOLD, "UNKNOWN", false, "RULE_NOT_VERIFIED", guidance);
        }
        if (confirmed < required && possible + missing >= required) {
            return pending("NOT_ANSWERED");
        }
        var snapshot = policy.householdComplete(true);
        if ("UNKNOWN".equals(snapshot.status())) {
            return snapshot;
        }
        return new Check(AssumedGroup.HOUSEHOLD, confirmed >= required ? "MET" : "NOT_MET",
                snapshot.assumedCurrentState(), null);
    }

    private Evidence elder(ProfileAnswersSnapshot profile, HouseholdFacts facts) {
        if (facts.relationship() == Relationship.SPOUSE_LINEAL_ASCENDANT) {
            if (profile.maritalStatus() == MaritalStatus.PRE_MARRIED) {
                return Evidence.EXCLUDED;
            }
            var spouse = profile.spouse() == null ? null : profile.spouse().facts();
            if (profile.maritalStatus() != MaritalStatus.MARRIED
                    || spouse == null || spouse.marriedOn() == null) {
                return Evidence.MISSING;
            }
            if (policy.spouseAtNotice(spouse).isEmpty()) {
                return Evidence.EXCLUDED;
            }
        } else if (facts.relationship() != Relationship.LINEAL_ASCENDANT) {
            return Evidence.EXCLUDED;
        }
        if (facts.birthDate() != null && facts.birthDate().plusYears(65).isAfter(policy.date())
                || facts.joinedHouseholdOn() != null && facts.joinedHouseholdOn().plusYears(3).isAfter(policy.date())) {
            return Evidence.EXCLUDED;
        }
        if (Boolean.FALSE.equals(facts.sameResidentRegister()) || facts.registeredWith() == RegisteredWith.SPOUSE
                || Boolean.FALSE.equals(facts.actuallyResidingTogether()) || Boolean.TRUE.equals(facts.spouseOwnsHome())) {
            return Evidence.EXCLUDED;
        }
        if (facts.birthDate() == null || facts.joinedHouseholdOn() == null || facts.sameResidentRegister() == null
                || facts.actuallyResidingTogether() == null || facts.spouseOwnsHome() == null) {
            return Evidence.MISSING;
        }
        return Evidence.QUALIFIES;
    }

    private Evidence child(FamilySupply supply, HouseholdFacts facts) {
        if (facts.relationship() != Relationship.LINEAL_DESCENDANT) {
            return Evidence.EXCLUDED;
        }
        // 공고 이후 신고한 입양은 전입일이나 생년월일이 누락돼도 공고일의 입양 자녀로 셀 수 없다.
        var adoption = policy.adoption(facts.isAdopted(), facts.adoptedOn(), facts.birthDate());
        if (adoption == Adoption.AFTER_NOTICE) {
            return Evidence.EXCLUDED;
        }
        var birth = facts.birthDate();
        if (birth == null) {
            return Evidence.MISSING;
        }
        // 제35조의3은 두 번째 생일을 포함하고 제40조의 미성년은 열아홉 번째 생일을 제외한다.
        boolean withinAge = supply == FamilySupply.NEWBORN
                ? !birth.plusYears(2).isBefore(policy.date()) : birth.plusYears(19).isAfter(policy.date());
        if (birth.isAfter(policy.date()) || !withinAge) {
            return Evidence.EXCLUDED;
        }
        // 전입일만으로 이전의 법적 자녀 관계를 확정하지 않는다.
        if (facts.joinedHouseholdOn() != null && facts.joinedHouseholdOn().isAfter(policy.date())) {
            return Evidence.MISSING;
        }
        if (adoption == Adoption.MISSING) {
            return Evidence.MISSING;
        }
        return adoption == Adoption.DOCUMENT_REQUIRED ? Evidence.ADOPTION : Evidence.QUALIFIES;
    }

    private static Check pending(String cause) {
        return new Check(AssumedGroup.HOUSEHOLD, "UNKNOWN", false, cause);
    }
}
