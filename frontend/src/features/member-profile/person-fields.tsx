import type { Residence, SubscriptionAnswer, WinningRecord } from '../../shared/api/types';
import { bind, DateInput, NumberInput, SelectInput, YesNoInput } from './inputs';
import { depositAgainReason, needsDepositAgain } from '../../shared/domain/guest-answers';
import { accountNames, cities, cityName, provinces, winningNames } from './names';

/** 본인과 배우자가 함께 쓰는 질문입니다. prefix로 분석 결과에서 찾아올 질문 이름을 구분합니다. */
interface PersonFieldsProps<V> {
  value: V | null | undefined;
  onChange: (next: V) => void;
  prefix?: string;
}

export function ResidenceFields({
  value,
  onChange,
  prefix = '',
}: PersonFieldsProps<NonNullable<Residence>>) {
  const { current, continuousSince: periods = [] } = value ?? {};
  const sido = current?.sidoCode;
  const sigungu = current?.sigunguCode;
  const cityPeriod = periods.find(({ level }) => level === 'HOUSING_AREA');
  const field = bind(value, onChange, prefix);
  const since = (level: 'SIDO' | 'HOUSING_AREA', regionCode: string) => ({
    name: `${prefix}${level === 'SIDO' ? 'sidoSince' : 'housingAreaSince'}`,
    value: periods.find((period) => period.level === level)?.since,
    onChange: (date: string | null) => {
      const others = periods.filter((period) => period.level !== level);
      const next = date ? [...others, { level, regionCode, since: date }] : others;
      onChange({ ...value, continuousSince: next });
    },
  });
  return (
    <>
      <SelectInput
        name={`${prefix}sidoCode`}
        label="시·도"
        hint="지금은 서비스 지역인 서울·경기·인천만 고를 수 있습니다."
        options={provinces}
        value={sido}
        onChange={(sidoCode) =>
          onChange({
            ...value,
            current: { sidoCode, sigunguCode: null },
            continuousSince: [],
          })
        }
      />
      {sido && cities[sido] && (
        <SelectInput
          name={`${prefix}sigunguCode`}
          label="시·군·구"
          options={cities[sido]}
          value={sigungu}
          onChange={(sigunguCode) =>
            onChange({
              ...value,
              current: { sidoCode: sido, sigunguCode },
              continuousSince: periods.filter(({ level }) => level === 'SIDO'),
            })
          }
        />
      )}
      {(sido === '11' || sido === '41') && (
        <DateInput
          {...since('SIDO', sido)}
          label={`${sido === '11' ? '서울' : '경기도'}에 계속 살기 시작한 날`}
          hint="같은 시·도 안에서 이사했다면 처음 전입한 날을 적어 주세요. 거주 기간에 따라 우선 공급 순서가 달라집니다."
        />
      )}
      {sido === '41' && sigungu && (
        <DateInput
          {...since('HOUSING_AREA', cityPeriod?.regionCode ?? sigungu)}
          label={`${cityName(sigungu)}에 계속 살기 시작한 날`}
        />
      )}
      <SelectInput
        {...field('overseasStayExceeded')}
        label="해외 장기 체류"
        hint="한 번에 90일을 넘겼거나 1년에 모두 183일을 넘겼는지 골라 주세요."
        options={{ NO: '해당하지 않아요', YES: '해당해요' }}
      />
      {value?.overseasStayExceeded === 'YES' && (
        <>
          <YesNoInput
            {...field('overseasStayBusinessExempt')}
            label="해외 근무처럼 생업 때문에 머물렀나요?"
          />
          <YesNoInput {...field('currentlyInKorea')} label="지금은 국내에 있나요?" />
        </>
      )}
    </>
  );
}

export function AccountFields({
  value,
  onChange,
  prefix = '',
}: PersonFieldsProps<NonNullable<SubscriptionAnswer>>) {
  const field = bind(value, onChange, prefix);
  const type = value?.hasAccount === false ? 'NONE' : value?.type;
  return (
    <>
      <SelectInput
        name={`${prefix}accountType`}
        label="청약통장 종류"
        hint="은행 앱이나 청약홈에서 확인할 수 있습니다."
        options={accountNames}
        value={type}
        onChange={(next) => onChange({ ...value, type: next, hasAccount: next !== 'NONE' })}
      />
      {type && type !== 'NONE' && (
        <>
          <DateInput {...field('openedOn')} label="통장 가입일" />
          <DateInput
            {...field('qualifyingJoinedOn')}
            label="가입기간 계산 시작일"
            hint="통장을 바꾼 적이 없다면 가입일과 같습니다."
          />
          <NumberInput
            {...field('depositWon')}
            label="예치금"
            hint={
              needsDepositAgain(value)
                ? depositAgainReason
                : '통장에 지금까지 넣은 금액입니다. 민영주택 청약에 필요한 금액을 확인할 때 씁니다.'
            }
            unit="만 원"
          />
          {type !== 'SUBSCRIPTION_DEPOSIT' && (
            <>
              <NumberInput {...field('recognizedPaymentCount')} label="인정 납입 회차" unit="회" />
              <NumberInput {...field('recognizedPaymentWon')} label="인정 납입 금액" unit="만 원" />
            </>
          )}
          <YesNoInput {...field('wasUsedForWinning')} label="이 통장으로 당첨된 적이 있나요?" />
        </>
      )}
    </>
  );
}

interface Winnings {
  hasWinningHistory?: boolean | null;
  winningHistory?: WinningRecord[] | null;
}
export function WinningFields<T extends Winnings>({
  value,
  onChange,
  prefix = '',
}: PersonFieldsProps<T>) {
  const records = value?.winningHistory ?? [];
  const setRecords = (winningHistory: WinningRecord[]) =>
    onChange({ ...value, winningHistory } as T);
  return (
    <>
      <YesNoInput
        name={`${prefix}hasWinningHistory`}
        label="청약에 당첨된 적이 있나요?"
        value={value?.hasWinningHistory}
        onChange={(hasWinningHistory) =>
          onChange({
            ...value,
            hasWinningHistory,
            winningHistory: hasWinningHistory && !records.length ? [{}] : records,
          } as T)
        }
      />
      {value?.hasWinningHistory &&
        records.map((record, index) => {
          const field = bind(record, (next: WinningRecord) =>
            setRecords(records.map((old, at) => (at === index ? next : old))),
          );
          return (
            <fieldset key={index} className="answer-item">
              <legend>당첨 내역 {index + 1}</legend>
              <DateInput {...field('wonOn')} label="당첨자 발표일" />
              <SelectInput
                {...field('supplyCategory')}
                label="당첨된 공급 유형"
                options={winningNames}
              />
              <DateInput
                {...field('rewinningRestrictionUntil')}
                label="재당첨 제한 종료일"
                hint="청약홈의 '청약제한사항 확인'에서 볼 수 있습니다."
                future
              />
              {records.length > 1 && (
                <button
                  type="button"
                  onClick={() => setRecords(records.filter((_, at) => at !== index))}
                >
                  당첨 내역 {index + 1} 삭제
                </button>
              )}
            </fieldset>
          );
        })}
      {value?.hasWinningHistory && records.length < 30 && (
        <button type="button" onClick={() => setRecords([...records, {}])}>
          당첨 내역 추가
        </button>
      )}
    </>
  );
}

interface Cancellation {
  hasDisqualifiedWinCancellation?: boolean | null;
  disqualifiedWonOn?: string | null;
}
export function CancellationFields<T extends Cancellation>({
  value,
  onChange,
  prefix = '',
}: PersonFieldsProps<T>) {
  const field = bind<Cancellation>(value, (next) => onChange(next as T), prefix);
  return (
    <>
      <YesNoInput
        {...field('hasDisqualifiedWinCancellation')}
        label="부적격으로 당첨이 취소된 적이 있나요?"
        hint="스스로 계약을 포기한 경우는 빼고 답해 주세요."
      />
      {value?.hasDisqualifiedWinCancellation && (
        <DateInput
          {...field('disqualifiedWonOn')}
          label="취소된 당첨의 발표일"
          hint="취소 통보를 받은 날이 아니라 처음 당첨자로 발표된 날입니다."
        />
      )}
    </>
  );
}

interface HomeHistory {
  ownsHome?: boolean | null;
  ownedHomePreviously?: boolean | null;
  disposedHomeOn?: string | null;
}
export function HomeHistoryFields<T extends HomeHistory>({
  value,
  onChange,
  prefix = '',
}: PersonFieldsProps<T>) {
  const field = bind<HomeHistory>(value, (next) => onChange(next as T), prefix);
  return (
    <>
      <YesNoInput
        {...field('ownsHome')}
        label="지금 가진 주택이 있나요?"
        hint="분양권과 입주권, 공동 소유도 포함합니다."
      />
      <YesNoInput {...field('ownedHomePreviously')} label="예전에 가졌다가 처분한 주택이 있나요?" />
      {value?.ownedHomePreviously && (
        <DateInput
          {...field('disposedHomeOn')}
          label="가장 최근 처분일"
          hint="등기 이전이 끝난 날을 적어 주세요."
        />
      )}
    </>
  );
}
