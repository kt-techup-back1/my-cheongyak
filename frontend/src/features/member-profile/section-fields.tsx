import { useState, type ReactNode } from 'react';
import { Link } from 'react-router';
import type { HouseholdMember, OwnedHome, Profile } from '../../shared/api/types';
import { isUnbornEnabled } from '../../shared/config/runtime';
import { PrivacyLink } from '../../shared/ui/Links';
import { bind, ChoiceInput, DateInput, NumberInput, SelectInput, YesNoInput } from './inputs';
import {
  analyzesPartner,
  asksPartner,
  hasPartnerStatus,
  isAscendant,
  isFutureDate,
  isSingleStatus,
  type Spouse,
} from './model';
import {
  applyingWithNames,
  assetNames,
  housingKindNames,
  maritalNames,
  reconfirmationNames,
  relationshipNames,
} from './names';
import {
  AccountFields,
  CancellationFields,
  HomeHistoryFields,
  ResidenceFields,
  WinningFields,
} from './person-fields';
import type { ProfileSection } from './sections';

interface SectionProps {
  profile: Profile;
  /** 가족 정보를 보관하는 기간의 안내입니다. */
  retention: string;
  onChange: (next: Profile) => void;
}

function BasicFields({ profile, onChange }: SectionProps) {
  const field = bind(profile, onChange);
  return (
    <>
      <DateInput {...field('birthDate')} label="생년월일" />
      <YesNoInput
        {...field('isHouseholder')}
        label="세대주인가요?"
        hint="주민등록등본에서 확인할 수 있습니다."
      />
      <h2>사는 곳</h2>
      <ResidenceFields
        value={profile.residence}
        onChange={(residence) => onChange({ ...profile, residence })}
      />
      <h2>청약통장</h2>
      <AccountFields
        value={profile.subscriptionAccount}
        onChange={(subscriptionAccount) => onChange({ ...profile, subscriptionAccount })}
      />
    </>
  );
}

// 안내에 적는 항목입니다. 입력이 늘거나 줄면 처리방침(PrivacyPage)과 함께 고칩니다.
const householdItems =
  '혼인 상태, 혼인 예정일, 누구 이름으로 청약할지, 세대원 수, 자녀 수, 한부모가족 여부, 가족을 모두 적었는지를 저장합니다. 가족마다 나와의 관계, 생년월일, 같은 등본인지, 전입일, 실제로 함께 사는지, 미혼 여부, 입양 여부와 입양 신고일, 주택 소유·처분 여부와 처분일, 부모·조부모는 그 배우자의 주택 소유 여부를 저장합니다.';
const spouseItems =
  '배우자의 혼인신고일, 같은 등본인지, 주택 소유·처분 여부와 처분일, 당첨 여부와 당첨자 발표일·공급 유형·재당첨 제한 종료일, 월평균 소득, 청약통장의 종류·가입일·가입기간 계산 시작일·예치금·인정 납입 회차와 금액·당첨에 쓴 적이 있는지를 저장합니다. 배우자 이름으로도 비교할 때는 생년월일, 세대주 여부, 사는 시·도와 시·군·구, 거주 시작일, 해외 장기 체류 여부와 이유, 현재 국내 거주 여부, 5년 이상 소득세 납부 여부, 부적격 당첨 취소 여부와 발표일을 더 받습니다.';
const housingItems =
  '이 화면에서 가족에 대해 받는 것은 ‘세대가 가진 주택’입니다. 세대가 가진 주택 수와, 주택마다 소유자, 형태, 주택 유형, 전용면적, 취득일, 공동 소유자끼리 지분이나 취득 이유가 다른지를 저장합니다. 소유 관계를 다시 확인할 때는 지금 소유 관계와 지분이나 처분일도 받습니다. 그 밖의 주택·당첨 이력 질문은 나에 대한 답입니다.';

/** 가족의 동의 없이 대신 입력하므로 목적·항목·기간을 먼저 알립니다(보안 요구사항 6절). */
function FamilyNotice({ items, retention }: { items: string; retention: string }) {
  return (
    <div className="note">
      <p>
        <strong>가족 정보는 청약 자격을 분석하는 데만 씁니다.</strong> {items} 이름, 주민등록번호,
        연락처는 받지 않습니다.
      </p>
      <p>
        {retention} 이 화면에서 언제든 고치거나 지울 수 있습니다. 가족에게 입력 사실을 알려 주세요.{' '}
        <PrivacyLink />
      </p>
    </div>
  );
}

function MemberFields({
  member,
  onChange,
}: {
  member: HouseholdMember;
  onChange: (next: HouseholdMember) => void;
}) {
  const field = bind(member, onChange);
  return (
    <>
      <SelectInput {...field('relationship')} label="나와의 관계" options={relationshipNames} />
      <DateInput {...field('birthDate')} label="가족 생년월일" />
      <YesNoInput
        {...field('sameResidentRegister')}
        label="나와 같은 주민등록등본에 있나요?"
        onChange={(sameResidentRegister) =>
          onChange({ ...member, sameResidentRegister, registeredWith: null })
        }
      />
      <DateInput {...field('joinedHouseholdOn')} label="우리 세대에 전입한 날" />
      <YesNoInput {...field('actuallyResidingTogether')} label="실제로 함께 사나요?" />
      <YesNoInput {...field('isUnmarried')} label="미혼인가요?" />
      {member.relationship === 'LINEAL_DESCENDANT' && (
        <YesNoInput {...field('isAdopted')} label="입양한 자녀인가요?" />
      )}
      {member.relationship === 'LINEAL_DESCENDANT' && member.isAdopted && (
        <DateInput {...field('adoptedOn')} label="입양 신고일" />
      )}
      <YesNoInput {...field('ownsHome')} label="이 가족이 가진 주택이 있나요?" />
      <YesNoInput {...field('ownsHomePreviously')} label="이 가족이 예전에 처분한 주택이 있나요?" />
      {member.ownsHomePreviously && (
        <DateInput {...field('disposedHomeOn')} label="이 가족의 가장 최근 처분일" />
      )}
      {isAscendant(member) && (
        <YesNoInput
          {...field('spouseOwnsHome')}
          label="이 가족의 배우자가 가진 주택이 있나요?"
          hint="배우자가 없으면 '아니요'를 골라 주세요."
        />
      )}
    </>
  );
}

function HouseholdFields({ profile, retention, onChange }: SectionProps) {
  const field = bind(profile, onChange);
  const members = profile.household ?? [];
  const setMembers = (household: HouseholdMember[]) => onChange({ ...profile, household });
  return (
    <>
      <FamilyNotice
        retention={retention}
        items={householdItems + (isUnbornEnabled() ? ' 태아 수는 아래에서 따로 동의받습니다.' : '')}
      />
      <ChoiceInput
        {...field('applyingWith')}
        value={profile.applyingWith ?? 'ALONE'}
        label="누구 이름으로 청약할지 비교할까요?"
        hint="혼자 신청하더라도 혼인 상태는 아래에서 따로 답해 주세요."
        options={applyingWithNames}
      />
      <ChoiceInput {...field('maritalStatus')} label="현재 혼인 상태" options={maritalNames} />
      {profile.maritalStatus === 'PRE_MARRIED' && (
        <DateInput {...field('marriagePlannedOn')} label="혼인 예정일" future />
      )}
      <NumberInput
        {...field('householdSize')}
        label="세대원 수"
        hint="나를 포함해 소득을 함께 계산할 가족 수입니다."
        unit="명"
      />
      <NumberInput
        {...field('childCount')}
        label="자녀 수"
        hint="자녀가 없으면 0을 적어 주세요."
        unit="명"
      />
      <YesNoInput {...field('isSingleParentHousehold')} label="한부모가족인가요?" />
      <h2>함께 등본에 있는 가족</h2>
      <p>배우자는 빼고 적어 주세요. 배우자는 배우자 정보에서 따로 묻습니다.</p>
      {members.map((member, index) => (
        <fieldset key={member.memberKey ?? `new-${index}`} className="answer-item">
          <legend>가족 {index + 1}</legend>
          <MemberFields
            member={member}
            onChange={(next) => setMembers(members.map((old, at) => (at === index ? next : old)))}
          />
          <button type="button" onClick={() => setMembers(members.filter((_, at) => at !== index))}>
            가족 {index + 1} 삭제
          </button>
        </fieldset>
      ))}
      {members.length < 30 && (
        <button
          type="button"
          onClick={() => setMembers([...members, { relationship: 'LINEAL_DESCENDANT' }])}
        >
          가족 추가
        </button>
      )}
      <YesNoInput
        {...field('householdMembersComplete')}
        label="등본에 있는 가족을 모두 적었나요?"
        hint="함께 있는 가족이 없으면 목록을 비워 두고 '예'를 골라 주세요. 답해야 세대 조건을 확인할 수 있습니다."
      />
    </>
  );
}

function SpouseFields({ profile, retention, onChange }: SectionProps) {
  if (!asksPartner(profile)) {
    return (
      <>
        <p className="note">
          가구 정보에서 혼인 상태를 기혼이나 혼인 예정으로 고르면 배우자 질문이 나타납니다.
        </p>
        <p>
          <Link to="/profile/edit/household">가구 정보 수정으로 이동</Link>
        </p>
      </>
    );
  }
  const spouse = profile.spouse;
  const setSpouse = (next: Spouse) => onChange({ ...profile, spouse: next });
  const field = bind(spouse, setSpouse, 'spouse.');
  const shared = { value: spouse, onChange: setSpouse, prefix: 'spouse.' };
  return (
    <>
      <FamilyNotice retention={retention} items={spouseItems} />
      {profile.maritalStatus === 'MARRIED' && (
        <DateInput {...field('marriedOn')} label="혼인신고일" />
      )}
      <YesNoInput
        {...field('sameResidentRegisterAsApplicant')}
        label="나와 같은 주민등록등본에 있나요?"
      />
      <h2>주택과 당첨 이력</h2>
      <HomeHistoryFields {...shared} />
      <WinningFields {...shared} />
      {analyzesPartner(profile) && <CancellationFields {...shared} />}
      <h2>소득과 청약통장</h2>
      <NumberInput {...field('monthlyIncomeWon')} label="월평균 소득" unit="만 원" />
      <AccountFields
        prefix="spouse."
        value={spouse?.subscriptionAccount}
        onChange={(subscriptionAccount) => setSpouse({ ...spouse, subscriptionAccount })}
      />
      {analyzesPartner(profile) && (
        <>
          <h2>배우자 이름으로 신청할 때</h2>
          <DateInput {...field('birthDate')} label="생년월일" />
          <YesNoInput {...field('isHouseholder')} label="세대주인가요?" />
          <ResidenceFields
            prefix="spouse."
            value={spouse?.residence}
            onChange={(residence) => setSpouse({ ...spouse, residence })}
          />
          <YesNoInput {...field('paidIncomeTaxForFiveYears')} label={taxLabel} hint={taxHint} />
        </>
      )}
    </>
  );
}

const taxLabel = '5년 이상 소득세를 냈나요?';
const taxHint =
  '지금 일하고 있거나 최근 1년 안에 소득세를 냈고, 모두 5년 이상 낸 경우입니다. 공제·감면으로 낼 세금이 없던 해도 포함합니다. 생애최초 특별공급에 필요합니다.';

type Owner = Pick<OwnedHome, 'ownerRole' | 'ownerMemberKey'>;
const ownerCode = ({ ownerRole, ownerMemberKey }: Owner) =>
  ownerMemberKey ? `${ownerRole}:${ownerMemberKey}` : ownerRole;

function ownerOptions(profile: Profile): Record<string, string> {
  const partner = hasPartnerStatus(profile.maritalStatus);
  const members = (profile.household ?? []).flatMap(({ memberKey, relationship }, index) => {
    if (!memberKey) return [];
    const name = `가족 ${index + 1}(${relationshipNames[relationship]})`;
    return [
      [`HOUSEHOLD_MEMBER:${memberKey}`, name],
      [`JOINT_WITH_HOUSEHOLD:${memberKey}`, `${name}과 공동`],
    ];
  });
  return {
    APPLICANT: '나',
    ...(partner && { SPOUSE: '배우자', JOINT_APPLICANT_SPOUSE: '나와 배우자 공동' }),
    ...(Object.fromEntries(members) as Record<string, string>),
  };
}

function CoOwnerTerms({
  home,
  onChange,
}: {
  home: OwnedHome;
  onChange: (next: OwnedHome) => void;
}) {
  return (
    <YesNoInput
      {...bind(home, onChange)('hasDifferingCoOwnerTerms')}
      label="공동 소유자끼리 지분이나 취득 이유가 다른가요?"
      hint="세 명 이상이 함께 가졌어도 '예'를 골라 주세요."
    />
  );
}

function HomeFields({
  home,
  owners,
  onChange,
}: {
  home: OwnedHome;
  owners: Record<string, string>;
  onChange: (next: OwnedHome) => void;
}) {
  const field = bind(home, onChange);
  return (
    <>
      <SelectInput
        name="ownerRole"
        label="소유자"
        options={owners}
        value={ownerCode(home)}
        onChange={(code) => {
          const [ownerRole, ownerMemberKey = null] = (code ?? '').split(':');
          // 지분과 공동 소유 조건은 앞 소유자에 대한 답입니다.
          onChange({
            ...home,
            ownerRole,
            ownerMemberKey,
            ownershipSharePercent: null,
            hasDifferingCoOwnerTerms: null,
          } as OwnedHome);
        }}
      />
      {home.ownerRole.startsWith('JOINT') && <CoOwnerTerms home={home} onChange={onChange} />}
      <SelectInput {...field('assetKind')} label="형태" options={assetNames} />
      <SelectInput {...field('housingKind')} label="주택 유형" options={housingKindNames} />
      <NumberInput {...field('exclusiveAreaM2')} label="전용면적" unit="㎡" />
      <DateInput {...field('acquiredOn')} label="취득일" />
    </>
  );
}

/** 배우자나 가족 정보가 바뀌어 소유 관계가 불확실해진 주택입니다. 고른 처리만 서버에 보냅니다. */
function PendingHomeFields({
  home,
  owners,
  onChange,
}: {
  home: OwnedHome;
  owners: Record<string, string>;
  onChange: (next: OwnedHome) => void;
}) {
  const field = bind(home, onChange);
  const answer = home.reconfirmationResolution;
  const joint = Object.fromEntries(
    Object.entries(owners).filter(([code]) => code.startsWith('JOINT')),
  );
  const owner = ownerCode(home);
  return (
    <>
      <p>
        배우자나 가족 정보가 바뀌어 소유 관계를 다시 확인해야 합니다. 확인하기 전에는 이 주택을
        보관하고 무주택 조건을 판단하지 않습니다.
      </p>
      <SelectInput
        {...field('reconfirmationResolution')}
        label="지금 소유 관계"
        options={reconfirmationNames}
      />
      {answer === 'KEEP_AS_JOINT' && (
        <>
          <p>
            전 배우자처럼 아래에 없는 사람과 함께 가진 주택은 아직 처리할 수 없습니다. ‘아직
            확인하지 못했어요’로 두면 지우지 않고 보관합니다.
          </p>
          <SelectInput
            name="ownerRole"
            label="함께 가진 사람"
            options={joint}
            value={Object.hasOwn(joint, owner) ? owner : null}
            onChange={(code) => {
              const [ownerRole, ownerMemberKey = null] = (code ?? '').split(':');
              onChange({ ...home, ownerRole, ownerMemberKey } as OwnedHome);
            }}
          />
          <NumberInput
            {...field('ownershipSharePercent')}
            label="내 지분"
            unit="%"
            min={0.01}
            max={100}
          />
          <CoOwnerTerms home={home} onChange={onChange} />
        </>
      )}
      {answer === 'DISPOSED' && (
        <DateInput
          {...field('reconfirmedDisposedOn')}
          label="이 주택의 처분일"
          hint="등기 이전이 끝난 날을 적어 주세요. 저장하면 목록에서 빼고 주택 수와 처분 이력을 고칩니다."
        />
      )}
    </>
  );
}

function HousingFields({ profile, retention, onChange }: SectionProps) {
  const field = bind(profile, onChange);
  const homes = profile.ownedHomes ?? [];
  const setHomes = (ownedHomes: OwnedHome[]) => onChange({ ...profile, ownedHomes });
  const owners = ownerOptions(profile);
  const count = profile.householdOwnedHomeCount;
  return (
    <>
      <HomeHistoryFields value={profile} onChange={onChange} />
      <h2>세대가 가진 주택</h2>
      <FamilyNotice retention={retention} items={housingItems} />
      <NumberInput
        {...field('householdOwnedHomeCount')}
        label="세대가 가진 주택 수"
        hint="나와 배우자, 등본의 가족이 가진 주택을 모두 더합니다. 함께 가진 주택은 한 채로 세고, 없으면 0을 적어 주세요."
        unit="채"
        max={99}
      />
      {homes.map((home, index) =>
        home.ownershipNeedsReconfirmation ? (
          <fieldset key={home.homeKey ?? index} className="answer-item">
            <legend>주택 {index + 1} · 재확인 필요</legend>
            <PendingHomeFields
              home={home}
              owners={owners}
              onChange={(next) => setHomes(homes.map((old, at) => (at === index ? next : old)))}
            />
          </fieldset>
        ) : (
          <fieldset key={home.homeKey ?? `new-${index}`} className="answer-item">
            <legend>주택 {index + 1}</legend>
            <HomeFields
              home={home}
              owners={owners}
              onChange={(next) => setHomes(homes.map((old, at) => (at === index ? next : old)))}
            />
            <button type="button" onClick={() => setHomes(homes.filter((_, at) => at !== index))}>
              주택 {index + 1} 삭제
            </button>
          </fieldset>
        ),
      )}
      {count != null && count !== homes.length && (
        <p className="note">
          적은 주택 수는 {count}채인데 목록은 {homes.length}채입니다. 둘이 같아야 무주택 조건을
          확인할 수 있습니다.
        </p>
      )}
      {homes.length < 10 && (
        <button type="button" onClick={() => setHomes([...homes, { ownerRole: 'APPLICANT' }])}>
          주택 추가
        </button>
      )}
      <h2>당첨 이력</h2>
      <WinningFields value={profile} onChange={onChange} />
      <CancellationFields value={profile} onChange={onChange} />
    </>
  );
}

function IncomeFields({ profile, onChange }: SectionProps) {
  const field = bind(profile, onChange);
  return (
    <>
      <p>세금을 떼기 전 금액을 적어 주세요. 없으면 0을 적고, 모르면 비워 두세요.</p>
      <NumberInput {...field('monthlyHouseholdIncomeWon')} label="가구 월평균 소득" unit="만 원" />
      <NumberInput {...field('monthlyApplicantIncomeWon')} label="내 월평균 소득" unit="만 원" />
      {asksPartner(profile) && <YesNoInput {...field('dualIncome')} label="맞벌이인가요?" />}
      <NumberInput {...field('householdAssetsWon')} label="총자산" unit="만 원" />
      <NumberInput {...field('realEstateAssetsWon')} label="부동산 자산" unit="만 원" />
      <NumberInput {...field('carValueWon')} label="자동차 가액" unit="만 원" />
      <YesNoInput {...field('paidIncomeTaxForFiveYears')} label={taxLabel} hint={taxHint} />
    </>
  );
}

const futureBirthHint = '저장된 날짜가 오늘보다 뒤입니다. 고치거나 비워야 저장할 수 있습니다.';

/** 현재 화면에 다른 항목의 미래 생년월일 복구 입력란이 나타나는지 판단합니다. */
export function hasFutureBirthDateFields(
  section: ProfileSection,
  stored: Profile,
  profile: Profile,
): boolean {
  const asksSpouseBirth = section === 'spouse' && analyzesPartner(profile);
  return (
    (section !== 'basic' && isFutureDate(stored.birthDate)) ||
    (!asksSpouseBirth &&
      !isSingleStatus(profile.maritalStatus) &&
      isFutureDate(stored.spouse?.birthDate)) ||
    (section !== 'household' &&
      Boolean(
        profile.household?.some((_, index) => isFutureDate(stored.household?.[index]?.birthDate)),
      ))
  );
}

/**
 * 답변 전체를 한 번에 보내므로 미래 생년월일이 여러 화면에 저장돼 있으면 하나씩 고쳐서는 저장할 수 없습니다.
 * 이 화면이 묻지 않는 사람의 잘못된 생년월일도 여기서 함께 고칩니다.
 */
export function FutureBirthDateFields({
  section,
  stored: initial,
  profile,
  onChange,
}: Omit<SectionProps, 'retention'> & { section: ProfileSection; stored?: Profile }) {
  // 고치는 도중에 입력란이 사라지지 않도록 화면을 열 때의 값으로 정합니다.
  const [fallback] = useState(profile);
  const stored = initial ?? fallback;
  const { household, spouse } = profile;
  const asksSpouseBirth = section === 'spouse' && analyzesPartner(profile);
  return (
    <>
      {section !== 'basic' && isFutureDate(stored.birthDate) && (
        <DateInput
          {...bind(profile, onChange)('birthDate')}
          label="내 생년월일"
          hint={futureBirthHint}
        />
      )}
      {!asksSpouseBirth &&
        !isSingleStatus(profile.maritalStatus) &&
        isFutureDate(stored.spouse?.birthDate) && (
          <DateInput
            {...bind(
              spouse,
              (next) => onChange({ ...profile, spouse: next }),
              'spouse.',
            )('birthDate')}
            label="배우자 생년월일"
            hint={futureBirthHint}
          />
        )}
      {section !== 'household' &&
        household?.map(
          (member, index) =>
            isFutureDate(stored.household?.[index]?.birthDate) && (
              <DateInput
                key={member.memberKey ?? index}
                {...bind(member, (next) =>
                  onChange({
                    ...profile,
                    household: household.map((old, at) => (at === index ? next : old)),
                  }),
                )('birthDate')}
                label={`가족 ${index + 1} 생년월일`}
                hint={futureBirthHint}
              />
            ),
        )}
    </>
  );
}

export const sectionFields: Record<ProfileSection, (props: SectionProps) => ReactNode> = {
  basic: BasicFields,
  household: HouseholdFields,
  spouse: SpouseFields,
  housing: HousingFields,
  income: IncomeFields,
};
