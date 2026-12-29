const eok = new Intl.NumberFormat('ko-KR', { minimumFractionDigits: 1, maximumFractionDigits: 8 });
const integer = new Intl.NumberFormat('ko-KR');

export const UNKNOWN = '미확인';
export const countText = (value: number) => integer.format(value);
export const priceText = (won: number | null | undefined) =>
  won != null && Number.isFinite(won) ? `${eok.format(won / 100_000_000)}억` : UNKNOWN;

export const isIsoDate = (value: unknown): value is string =>
  typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value);

/** 2026-12-09 → 12월 9일 */
export function dateText(date: string) {
  const [, month, day] = date.split('-').map(Number);
  return `${month}월 ${day}일`;
}

export const pad2 = (value: number) => String(value).padStart(2, '0');

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토'] as const;
export { WEEKDAYS };

/** 달력 한 달의 첫 요일과 날짜 수입니다. month는 1부터 셉니다. */
export function monthShape(year: number, month: number) {
  return {
    firstWeekday: new Date(Date.UTC(year, month - 1, 1)).getUTCDay(),
    dayCount: new Date(Date.UTC(year, month, 0)).getUTCDate(),
  };
}

/** 한국 날짜입니다. 서버도 한국 날짜로 미래 여부를 판단합니다. */
export const todayInSeoul = () =>
  new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul' }).format(new Date());
