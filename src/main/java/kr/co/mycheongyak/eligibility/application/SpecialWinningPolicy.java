package kr.co.mycheongyak.eligibility.application;

import kr.co.mycheongyak.eligibility.application.ReferenceDatePolicy.Adoption;
import kr.co.mycheongyak.eligibility.domain.ApplicantRole;
import kr.co.mycheongyak.eligibility.domain.ConditionCheck;
import kr.co.mycheongyak.eligibility.domain.FamilySupply;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.MaritalStatus;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Relationship;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.SpecialSupplyExemption;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.Winning;
import kr.co.mycheongyak.member.answer.application.ProfileAnswersSnapshot.WinningOwner;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 재당첨 제한, 특별공급 횟수, 1순위 제한은 각각 독립적으로 판단한다. */
record SpecialWinningPolicy(ReferenceDatePolicy policy, FamilySupply family, ApplicantRole role, String url) {
    private static final LocalDate CHILD_FROM = LocalDate.of(2024, 6, 19);
    private enum Decision { PASS, FAIL, MISSING, REVIEW, EXTRA }

    List<ConditionCheck> unregulatedGeneral(DisqualifiedWinPolicy.Answers cancellations) {
        return List.of(rewinningExemption(), disqualifiedWin(Optional.of(cancellations)));
    }

    private ConditionCheck rewinningExemption() {
        return new ConditionCheck("REWINNING_RESTRICTION", "재당첨 제한", "APPLICATION", "MET",
                "비규제지역 민영주택은 제54조 재당첨 제한 대상에서 제외됩니다.", url, null);
    }

    private ConditionCheck disqualifiedWin(Optional<DisqualifiedWinPolicy.Answers> cancellations) {
        var restriction = new DisqualifiedWinPolicy(policy.date(), url);
        var housingDate = policy.effectiveConfirmationDate(policy.dates().housingConfirmedOn());
        return cancellations.map(answers -> restriction.evaluate(role, answers.self(), answers.spouse(), housingDate))
                .orElseGet(restriction::unavailable);
    }

    List<ConditionCheck> evaluate(ProfileAnswersSnapshot profile, Optional<Set<String>> keys) {
        return evaluate(profile, keys, Optional.empty());
    }

    List<ConditionCheck> evaluate(ProfileAnswersSnapshot profile, Optional<Set<String>> keys,
                                  Optional<DisqualifiedWinPolicy.Answers> cancellations) {
        return evaluate(profile, keys, cancellations, false);
    }

    List<ConditionCheck> evaluate(ProfileAnswersSnapshot profile, Optional<Set<String>> keys,
                                  Optional<DisqualifiedWinPolicy.Answers> cancellations, boolean unregulated) {
        var history = householdWins(profile, keys);
        var records = history.records();
        var marriage = history.marriage();
        boolean missing = history.missing();
        boolean undated = history.undated();
        boolean duplicate = !simultaneousDays(records).isEmpty();
        var checks = new ArrayList<ConditionCheck>();
        if (duplicate) {
            checks.add(check("SIMULTANEOUS_WIN", "동일 발표일 당첨 유효성", Decision.REVIEW, false,
                    "제4조제1항제1호에서 정한 공공임대주택은 부부 중복 신청 예외에서 제외됩니다. "
                            + "제55조의2 적용 시 부부는 접수일시(분 단위)가 빠른 쪽, 같으면 생년월일이 빠른 쪽의 당첨이 유효합니다. "
                            + "그 외 세대원은 부적격 여부를 확인하세요."));
        }
        var pending = duplicate ? Decision.REVIEW : missing ? Decision.MISSING : null;
        var effective = new ArrayList<Winning>();
        if (pending == null) {
            var marriageUse = used(records, SpecialSupplyExemption.PRE_MARRIAGE_NEWLYWED);
            for (var win : records) {
                if (marriage != null && win.facts().wonOn().isBefore(marriage)) {
                    if (partner(win) && (family == FamilySupply.NEWLYWED || family == FamilySupply.NEWBORN
                            || family == FamilySupply.FIRST_TIME_BUYER)) {
                        continue;
                    }
                    if (family == FamilySupply.NEWLYWED && !partner(win) && win.role() != WinningOwner.HOUSEHOLD_MEMBER) {
                        if (marriageUse == Decision.MISSING) {
                            pending = Decision.MISSING;
                            break;
                        }
                        if (marriageUse == Decision.PASS) {
                            continue;
                        }
                    }
                }
                effective.add(win);
            }
        }
        boolean assumed = history.assumed();
        // 현재 공고의 비규제 민영 예외는 제54조에만 적용한다. 제58조와 특별공급 횟수는 별도로 검사한다.
        if (unregulated) {
            checks.add(rewinningExemption());
        } else {
            var rewinning = pending == null ? restriction(effective) : pending;
            if (undated && rewinning == Decision.PASS) {
                rewinning = Decision.MISSING;
            }
            checks.add(rewinningRestriction(effective, rewinning, assumed));
        }
        checks.add(disqualifiedWin(cancellations));
        if (family == null) {
            return checks;
        }
        var incomplete = pending == null && undated ? Decision.MISSING : pending;
        var child = childbirth(profile);
        var count = incomplete == null ? frequency(child, effective, records) : incomplete;
        checks.add(check("SPECIAL_SUPPLY_ONCE", "세대 특별공급 횟수", count, assumed,
                "종전 특별공급 유형과 혼인·출산 특례 사용 이력을 확인하세요."));
        // 제55조의3제3항제2호는 출산 요건과 제1호의 종전 특별공급 이력을 모두 전제로 한다.
        boolean possiblePriorWin = count == Decision.EXTRA || count == Decision.MISSING || count == Decision.REVIEW;
        if (family != FamilySupply.FIRST_TIME_BUYER && possiblePriorWin
                && (child == Decision.EXTRA || child == Decision.REVIEW)
                && profile.homes().stream().anyMatch(h -> h.role() != null
                && (ApplicantRole.SELF.owns(h) || ApplicantRole.SPOUSE.owns(h)))) {
            checks.add(check("CHILDBIRTH_HOME_REVIEW", "출산 특례 기존 주택", Decision.REVIEW, false,
                    "세대 내 다른 소유자, 기존 주택 처분 조건 및 부동산 가액 제외 여부를 확인하세요."));
        }
        if (family.requiresRecentWinCheck(unregulated)) {
            boolean recent = effective.stream().anyMatch(w -> w.facts().wonOn().isAfter(policy.date().minusYears(5)));
            var recentDecision = incomplete == null ? Decision.PASS : incomplete;
            if (recent && pending == null) {
                recentDecision = Decision.FAIL;
            }
            checks.add(check("NO_RECENT_WIN", "세대 내 최근 5년 당첨 없음", recentDecision, assumed,
                    "세대원별 최근 5년 당첨 이력을 확인하세요."));
        }
        return checks;
    }

    private record HouseholdWins(List<Winning> records, LocalDate marriage, boolean missing, boolean undated,
                                 boolean assumed) { }

    private HouseholdWins householdWins(ProfileAnswersSnapshot profile, Optional<Set<String>> keys) {
        var applicant = profile.applicant();
        var spouse = profile.spouse() == null ? null : profile.spouse().facts();
        var complete = policy.householdComplete(applicant == null ? null : applicant.householdMembersComplete());
        LocalDate marriage = profile.maritalStatus() == MaritalStatus.MARRIED && spouse != null
                && policy.spouseAtNotice(spouse).isPresent() ? spouse.marriedOn() : null;
        boolean missing = keys.isEmpty() || !"MET".equals(complete.status()) || !role.sharesHousehold(profile, policy.date())
                || !consistent(profile, WinningOwner.APPLICANT, applicant.hasWinningHistory())
                || marriage != null && !consistent(profile, WinningOwner.SPOUSE, spouse.hasWinningHistory());
        boolean undated = false;
        var records = new ArrayList<Winning>();
        for (var win : profile.winnings()) {
            if (win.role() == WinningOwner.SPOUSE && profile.maritalStatus() == MaritalStatus.PRE_MARRIED) {
                continue;
            }
            if (win.role() == null || win.facts() == null) {
                missing = true;
                continue;
            }
            if (win.facts().wonOn() == null) {
                undated = true;
                continue;
            }
            if (win.facts().wonOn().isAfter(policy.date())) {
                continue;
            }
            if (win.role() == WinningOwner.SPOUSE && marriage == null) {
                missing |= spouse == null || spouse.marriedOn() == null;
                continue;
            }
            if (win.role() == WinningOwner.HOUSEHOLD_MEMBER) {
                if (win.memberKey() == null || profile.household().stream()
                        .noneMatch(m -> win.memberKey().equals(m.memberKey()))) {
                    missing = true;
                    continue;
                }
                if (keys.isEmpty() || !keys.get().contains(win.memberKey())) {
                    continue;
                }
            }
            records.add(win);
        }
        return new HouseholdWins(records, marriage, missing, undated, complete.assumedCurrentState());
    }

    ConditionCheck remainingPostRestriction(ProfileAnswersSnapshot profile, Optional<Set<String>> keys) {
        if (!role.sharesHousehold(profile, policy.date())) {
            return rewinningRestriction(List.of(), Decision.REVIEW, false);
        }
        var history = householdWins(profile, keys);
        return remainingRestriction(profile, history.records(), history.missing() || history.undated(), history.assumed());
    }

    private ConditionCheck remainingRestriction(ProfileAnswersSnapshot profile, List<Winning> records,
                                                boolean missing, boolean assumed) {
        // 이력 여부와 상세 기록이 모순된 명의는 제외하되, 다른 명의의 확인된 제한은 유지한다.
        var verified = records.stream().filter(win -> switch (win.role()) {
            case APPLICANT -> profile.applicant() != null && Boolean.TRUE.equals(profile.applicant().hasWinningHistory());
            case SPOUSE -> Boolean.TRUE.equals(profile.spouse().facts().hasWinningHistory());
            case HOUSEHOLD_MEMBER -> true;
        }).toList();
        // 같은 날의 중복 당첨이 미확정이어도 다른 날짜의 확정 제한은 유효하다.
        var conflicts = simultaneousDays(verified);
        var independent = verified.stream().filter(win -> !conflicts.contains(win.facts().wonOn())).toList();
        var result = rewinningRestriction(independent, missing ? Decision.MISSING : null, assumed);
        return conflicts.isEmpty() || "NOT_MET".equals(result.status())
                ? result : rewinningRestriction(List.of(), Decision.REVIEW, false);
    }

    ConditionCheck illegalResupplyRestriction(ProfileAnswersSnapshot profile) {
        var applicant = profile.applicant();
        var spouse = profile.spouse() == null ? null : profile.spouse().facts();
        boolean married = profile.maritalStatus() == MaritalStatus.MARRIED;
        boolean partnerAtNotice = married && spouse != null && policy.spouseAtNotice(spouse).isPresent();
        boolean missing = applicant == null || profile.maritalStatus() == null
                || !consistent(profile, WinningOwner.APPLICANT, applicant.hasWinningHistory())
                || married && (spouse == null || spouse.marriedOn() == null)
                || partnerAtNotice && !consistent(profile, WinningOwner.SPOUSE, spouse.hasWinningHistory());
        if (!role.sharesHousehold(profile, policy.date())) {
            return rewinningRestriction(List.of(), Decision.REVIEW, false);
        }
        var records = new ArrayList<Winning>();
        boolean unresolved = false;
        for (var win : profile.winnings()) {
            if (win.role() == WinningOwner.SPOUSE && !partnerAtNotice) {
                continue;
            }
            if (win.role() == null || win.facts() == null || win.facts().wonOn() == null) {
                missing = true;
                continue;
            }
            if (win.facts().wonOn().isAfter(policy.date())) {
                continue;
            }
            if (win.role() == WinningOwner.HOUSEHOLD_MEMBER) {
                // 다른 세대원의 당첨으로 신청자·배우자까지 제한받는지 확인되지 않은 경우 보류한다.
                var until = win.facts().rewinningRestrictionUntil();
                unresolved |= until == null || !until.isBefore(policy.date());
            } else {
                records.add(win);
            }
        }
        var result = remainingRestriction(profile, records, missing,
                policy.householdComplete(true).assumedCurrentState());
        return unresolved && "MET".equals(result.status())
                ? rewinningRestriction(List.of(), Decision.REVIEW, false) : result;
    }

    private static boolean consistent(ProfileAnswersSnapshot input, WinningOwner owner, Boolean history) {
        return history != null && history == input.winnings().stream().anyMatch(w -> w.role() == owner);
    }

    private boolean partner(Winning win) {
        return win.role() == (role == ApplicantRole.SELF ? WinningOwner.SPOUSE : WinningOwner.APPLICANT);
    }

    private static Set<LocalDate> simultaneousDays(List<Winning> records) {
        var conflicts = new HashSet<LocalDate>();
        var days = new HashMap<LocalDate, Winning>();
        for (var win : records) {
            var other = days.putIfAbsent(win.facts().wonOn(), win);
            if (other != null && (other.role() != win.role()
                    || !java.util.Objects.equals(other.memberKey(), win.memberKey()))) {
                conflicts.add(win.facts().wonOn());
            }
        }
        return conflicts;
    }

    private Decision restriction(List<Winning> records) {
        var result = Decision.PASS;
        for (var win : records) {
            var until = win.facts().rewinningRestrictionUntil();
            if (until == null || until.isBefore(win.facts().wonOn())) {
                result = Decision.MISSING;
            } else if (!until.isBefore(policy.date())) {
                return Decision.FAIL;
            }
        }
        return result;
    }


    private ConditionCheck rewinningRestriction(List<Winning> records, Decision pending, boolean assumed) {
        var result = pending == null ? Decision.PASS : pending;
        LocalDate latestEnd = null;
        if (pending != Decision.REVIEW) {
            for (var win : records) {
                var until = win.facts().rewinningRestrictionUntil();
                if (until == null || until.isBefore(win.facts().wonOn())) {
                    result = Decision.MISSING;
                } else if (!until.isBefore(policy.date()) && (latestEnd == null || until.isAfter(latestEnd))) {
                    latestEnd = until;
                }
            }
        }
        // 제54조 제한은 종료일 당일까지 적용한다. 다른 이력이 미확인이면 전체 해제일을 단정하지 않는다.
        if (latestEnd != null) {
            String message = "확인된 재당첨 제한은 " + latestEnd + "까지 적용됩니다.";
            if (result == Decision.MISSING) {
                message += " 다른 당첨 이력의 제한 종료일도 확인하세요.";
            }
            // 확정된 종료일로 판정한 제한에는 세대 확인일에 따른 추정 표시를 붙이지 않는다.
            return new ConditionCheck("REWINNING_RESTRICTION", "재당첨 제한", "APPLICATION", "NOT_MET",
                    message, url, null, false);
        }
        return check("REWINNING_RESTRICTION", "재당첨 제한", result, assumed,
                "청약홈에서 당첨일과 재당첨 제한 종료일을 확인하세요.");
    }

    private static Decision used(List<Winning> records, SpecialSupplyExemption type) {
        boolean missing = false;
        for (var win : records) {
            var exemption = win.facts().specialSupplyExemptionType();
            if (exemption == type) {
                return Decision.FAIL;
            }
            missing |= exemption == null;
        }
        return missing ? Decision.MISSING : Decision.PASS;
    }

    private Decision frequency(Decision child, List<Winning> effective, List<Winning> records) {
        boolean prior = false;
        boolean uncertain = false;
        for (var win : effective) {
            var category = win.facts().supplyCategory();
            if (category == null) {
                uncertain = true;
                continue;
            }
            switch (category) {
                case GENERAL_POINT, GENERAL_LOTTERY -> { }
                case SP_ORG, PUBLIC_RENTAL, OTHER -> uncertain = true;
                default -> {
                    if (win.role() == WinningOwner.HOUSEHOLD_MEMBER || family == FamilySupply.FIRST_TIME_BUYER) {
                        return Decision.FAIL;
                    }
                    prior = true;
                }
            }
        }
        if (!prior) {
            return uncertain ? Decision.MISSING : Decision.PASS;
        }
        var used = used(records, SpecialSupplyExemption.CHILDBIRTH_EXTRA_ONCE);
        if (used == Decision.FAIL || child == Decision.FAIL) {
            return Decision.FAIL;
        }
        if (uncertain || used == Decision.MISSING) {
            return Decision.MISSING;
        }
        return child;
    }

    private Decision childbirth(ProfileAnswersSnapshot profile) {
        var applicant = profile.applicant();
        var unborn = applicant == null ? null : applicant.unbornChildCount();
        var result = unborn == null ? Decision.MISSING : unborn > 0 ? Decision.REVIEW : Decision.FAIL;
        int children = 0;
        for (var member : profile.household()) {
            var facts = member.facts();
            if (facts.relationship() != Relationship.LINEAL_DESCENDANT) {
                continue;
            }
            children++;
            var birth = facts.birthDate();
            var adoption = policy.adoption(facts.isAdopted(), facts.adoptedOn(), birth);
            if (adoption == Adoption.AFTER_NOTICE
                    || birth != null && (birth.isBefore(CHILD_FROM) || birth.isAfter(policy.date()))) {
                continue;
            }
            if (birth == null || adoption == Adoption.MISSING) {
                if (result != Decision.REVIEW) {
                    result = Decision.MISSING;
                }
            } else if (role == ApplicantRole.SPOUSE || adoption == Adoption.DOCUMENT_REQUIRED) {
                result = Decision.REVIEW;
            } else {
                return Decision.EXTRA;
            }
        }
        var count = applicant == null ? null : applicant.childCount();
        return count == null || count != children ? Decision.MISSING : result;
    }

    private ConditionCheck check(String code, String label, Decision decision, boolean assumed, String detail) {
        var status = switch (decision) {
            case PASS, EXTRA -> "MET";
            case FAIL -> "NOT_MET";
            case MISSING -> "NOT_ANSWERED";
            case REVIEW -> "UNKNOWN";
        };
        var message = switch (decision) {
            case EXTRA -> "출산 특례로 특별공급 횟수 1회 추가가 가능합니다. 재당첨 제한은 별도입니다.";
            case PASS -> "확인된 이력상 해당 제한에 걸리지 않습니다.";
            case FAIL -> "당첨 이력에 따른 제한에 해당합니다.";
            default -> detail;
        };
        return new ConditionCheck(code, label, "APPLICATION", status, message, url,
                decision == Decision.REVIEW ? "RULE_NOT_VERIFIED" : null, assumed);
    }
}
