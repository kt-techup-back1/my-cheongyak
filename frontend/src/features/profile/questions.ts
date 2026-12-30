import { isUnbornEnabled } from '../../shared/config/runtime';
import { asksSubscriptionDetails, hasSido, type ProfileValues } from './answers';

interface QuestionBase {
  title: string;
  tip: string;
  guide?: { lead: string; items: string[] };
}

type DateName = 'birthDate' | 'sidoSince' | 'qualifyingJoinedOn';
type ChoiceName = 'sidoCode' | 'overseasStayExceeded' | 'accountType';

export type Question = QuestionBase &
  (
    | { kind: 'date'; name: DateName; label: string }
    | { kind: 'choice'; name: ChoiceName; options: [value: string, label: string][] }
    | { kind: 'amount'; name: 'deposit' }
    | { kind: 'unborn'; name: 'unbornChildCount' }
  );

const questions: Question[] = [
  {
    kind: 'date',
    name: 'birthDate',
    label: '생년월일',
    title: '생년월일이 언제인가요?',
    tip: '만 나이(성년 여부)는 입주자모집공고일을 기준으로 계산돼요.',
  },
  {
    kind: 'choice',
    name: 'sidoCode',
    title: '지금 어느 지역에 살고 계신가요?',
    tip: '공고 지역과 같은 시·도에 살면 해당지역 우선공급 대상이 될 수 있어요.',
    options: [
      ['', '나중에 입력할게요'],
      ['11', '서울특별시'],
      ['41', '경기도'],
      ['28', '인천광역시'],
      ['null', '정확히 모르겠어요.'],
    ],
  },
  {
    kind: 'date',
    name: 'sidoSince',
    label: '현재 시도 계속 거주 시작일',
    title: '지금 사는 시·도에 언제부터 계속 살았나요?',
    tip: '같은 시·도 안에서 이사했다면 처음 전입한 날짜를 입력해 주세요. 잘 모르면 비워 두고 넘어가도 돼요.',
  },
  {
    kind: 'choice',
    name: 'overseasStayExceeded',
    title: '해외에서 장기간 머무른 적이 있나요?',
    tip: '해외 체류 이력은 청약의 지역 우선공급 자격에 영향을 줄 수 있어요.',
    guide: {
      lead: '다음 중 하나라도 해당하는지 확인해 주세요.',
      items: [
        '해외에서 연속으로 90일을 초과하여 머무른 경우',
        '1년 동안 해외에 머무른 기간이 총 183일을 초과한 경우',
      ],
    },
    options: [
      ['NO', '아니요, 해당 사항이 없어요.'],
      ['YES', '네, 해당 사항이 있어요.'],
      ['null', '정확히 모르겠어요.'],
      ['', '나중에 입력할게요'],
    ],
  },
  {
    kind: 'unborn',
    name: 'unbornChildCount',
    title: '뱃속의 아이가 있나요?',
    tip: '답하지 않아도 돼요. 다자녀·신생아 특별공급처럼 태아를 자녀로 세는 조건의 분석에 써요. 추가 정보에서 가구 정보도 답해야 확인할 수 있어요.',
  },
  {
    kind: 'choice',
    name: 'accountType',
    title: '어떤 청약통장을 가지고 계신가요?',
    tip: '가입한 통장 종류는 은행 앱이나 청약홈에서 바로 확인할 수 있어요.',
    options: [
      ['', '나중에 입력할게요'],
      ['HOUSING_SUBSCRIPTION_SAVINGS', '주택청약종합저축'],
      ['SUBSCRIPTION_DEPOSIT', '청약예금'],
      ['SUBSCRIPTION_INSTALLMENT', '청약부금'],
      ['NONE', '청약통장이 없어요'],
      ['null', '정확히 모르겠어요.'],
    ],
  },
  {
    kind: 'date',
    name: 'qualifyingJoinedOn',
    label: '청약통장 가입일 (가입기간 산정 시작일)',
    title: '청약통장에 언제 가입하셨나요?',
    tip: '통장 가입일(또는 공고 기준 가입기간 산정 시작일)을 입력해 주세요. 가입 기간에 따라 1순위 자격이 달라져요.',
  },
  {
    kind: 'amount',
    name: 'deposit',
    title: '청약통장에 지금까지 넣은 금액은 얼마인가요?',
    tip: '민영주택 청약에 필요한 예치금을 확인할 때 써요. 은행 앱에서 확인한 금액을 만원 단위로 입력해 주세요. (예: 300만원 → 300)',
  },
];

/** 앞선 답변에 따라 물어볼 질문만 남깁니다. */
export function visibleQuestions({
  sidoCode,
  accountType,
}: Pick<ProfileValues, 'sidoCode' | 'accountType'>): Question[] {
  return questions.filter(({ name }) => {
    if (name === 'sidoSince') return hasSido(sidoCode);
    if (name === 'unbornChildCount') return isUnbornEnabled();
    if (name === 'qualifyingJoinedOn' || name === 'deposit') {
      return asksSubscriptionDetails(accountType);
    }
    return true;
  });
}

const accountQuestions: Question['name'][] = ['accountType', 'qualifyingJoinedOn', 'deposit'];
export const isAccountQuestion = ({ name }: Question) => accountQuestions.includes(name);
