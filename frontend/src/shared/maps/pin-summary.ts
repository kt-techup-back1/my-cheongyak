import type { AnnouncementDetail, HousingModel } from '../api/types';
import { squareMetersToPyeong } from '../lib/area';
import { UNKNOWN } from '../lib/format';

const EOK = 100_000_000;
const MAN = 10_000;
const integer = new Intl.NumberFormat('ko-KR');
const oneDecimal = new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 1 });

export interface NoticePinMetrics {
  /** 공고 상세에 포함된 전체 주택형 수입니다. 일부 주택형 누락 여부를 판별합니다. */
  modelCount?: number;
  /** 확인된 양수 전용면적(㎡) 목록입니다. */
  areas: number[];
  /** 확인된 양수 주택형별 최고가(원) 목록입니다. */
  prices: number[];
}

export interface PinDisplay {
  /** 핀 상단에 표시할 평수·건수 보조 문구입니다. 표시할 값이 없으면 null입니다. */
  areaText: string | null;
  /** 핀 하단에 표시할 주택형별 최고가(또는 미확인) 주 문구입니다. */
  priceText: string;
  /** 가격 또는 면적 중 하나 이상 확인되었는지 여부입니다. */
  hasData: boolean;
  /** 같은 위치·겹침 묶음에 포함된 공고 건수입니다. */
  count: number;
  /** 스크린 리더용 접근성 이름입니다. */
  ariaLabel: string;
}

function isPositiveNumber(value: number | null | undefined): value is number {
  return typeof value === 'number' && Number.isFinite(value) && value > 0;
}

function isPartial(totalModels: number, confirmedCount: number): boolean {
  return totalModels > confirmedCount && confirmedCount > 0;
}

/** 전용면적(㎡)을 핀 표기용 평수로 변환합니다. 1평 미만은 소수 첫째 자리까지, 이상은 반올림 정수로 표기합니다. */
export function toPinPyeong(squareMeters: number): number {
  const pyeong = squareMetersToPyeong(squareMeters);
  if (pyeong < 1) return Math.max(0.1, Math.round(pyeong * 10) / 10);
  return Math.round(pyeong);
}

/** 원 단위 분양가를 지도 핀용 짧은 한글 단위로 변환합니다. */
export function formatPinPrice(won: number): string {
  if (!isPositiveNumber(won)) return UNKNOWN;
  if (won >= EOK) {
    const tenths = Math.round(won / (EOK / 10));
    return `${oneDecimal.format(tenths / 10)}억`;
  }
  if (won >= MAN) {
    const man = Math.round(won / MAN);
    if (man >= MAN) return '1억';
    return `${integer.format(man)}만`;
  }
  return `${integer.format(Math.round(won))}원`;
}

/** 전용면적(㎡) 목록을 핀용 평수 문자열로 요약합니다. 여러 면적이면 범위로 표기합니다. */
export function formatPinArea(areas: readonly (number | null | undefined)[]): string | null {
  const valid = areas.filter(isPositiveNumber);
  if (!valid.length) return null;
  const pyeongs = valid.map(toPinPyeong);
  const min = Math.min(...pyeongs);
  const max = Math.max(...pyeongs);
  return min === max
    ? `${oneDecimal.format(min)}평`
    : `${oneDecimal.format(min)}~${oneDecimal.format(max)}평`;
}

/**
 * 주택형별 최고가(`topPriceWon`) 목록을 핀용 짧은 표기와 상세 안내용 범위 표기로 요약합니다.
 * 실제 최저 분양가로 오해되지 않도록 `최고가` 기준을 유지합니다.
 */
export function formatPinPriceSummary(
  prices: readonly (number | null | undefined)[],
  options: { partial?: boolean } = {},
): {
  short: string | null;
  range: string | null;
} {
  const valid = prices.filter(isPositiveNumber);
  if (!valid.length) return { short: null, range: null };
  const min = Math.min(...valid);
  const max = Math.max(...valid);
  const minText = formatPinPrice(min);
  if (min === max) {
    return {
      short: options.partial ? `최고가 ${minText}(일부)` : `최고가 ${minText}`,
      range: minText,
    };
  }
  const maxText = formatPinPrice(max);
  return {
    short: options.partial ? `최고가 ${minText}~(일부)` : `최고가 ${minText}~`,
    range: minText === maxText ? `${minText} 이상` : `${minText}~${maxText}`,
  };
}

/** 공고 상세 응답에서 핀 표기에 쓸 전체 주택형 수와 면적·가격 수치를 모읍니다. */
export function extractNoticePinMetrics(
  detail: Pick<AnnouncementDetail, 'complexes' | 'unassignedHousingModels'>,
): NoticePinMetrics {
  const models: HousingModel[] = [
    ...(detail.complexes ?? []).flatMap(({ housingModels }) => housingModels ?? []),
    ...(detail.unassignedHousingModels ?? []),
  ];
  return {
    modelCount: models.length,
    areas: models.map(({ exclusiveAreaM2 }) => exclusiveAreaM2).filter(isPositiveNumber),
    prices: models.map(({ topPriceWon }) => topPriceWon).filter(isPositiveNumber),
  };
}

/** 선택 패널 한 줄에 붙일 개별 공고의 면적·주택형별 최고가 요약 문구를 만듭니다. */
export function formatNoticeSelectionMeta(metrics: NoticePinMetrics): string {
  const totalModels = metrics.modelCount ?? Math.max(metrics.areas.length, metrics.prices.length);
  const partialAreas = isPartial(totalModels, metrics.areas.length);
  const partialPrices = isPartial(totalModels, metrics.prices.length);
  const area = formatPinArea(metrics.areas);
  const price = formatPinPriceSummary(metrics.prices, { partial: partialPrices });

  const areaPart = area ? (partialAreas ? `전용 ${area}(일부)` : `전용 ${area}`) : null;
  const pricePart = price.range
    ? partialPrices
      ? `주택형별 최고가 ${price.range}(일부 주택형 확인)`
      : `주택형별 최고가 ${price.range}`
    : null;
  const parts = [areaPart, pricePart].filter(Boolean);
  return parts.length ? parts.join(' · ') : `가격·면적 ${UNKNOWN}`;
}

/** 같은 위치·겹침 묶음에 모인 1건 이상의 공고로 지도 핀의 표시 문구와 접근성 이름을 만듭니다. */
export function buildPinDisplay(
  entries: ReadonlyArray<{ title: string; metrics: NoticePinMetrics }>,
): PinDisplay {
  const count = entries.length;
  const totalModels = entries.reduce(
    (sum, { metrics }) =>
      sum + (metrics.modelCount ?? Math.max(metrics.areas.length, metrics.prices.length)),
    0,
  );
  const allAreas = entries.flatMap(({ metrics }) => metrics.areas);
  const allPrices = entries.flatMap(({ metrics }) => metrics.prices);
  const hasEntryWithoutPrice = entries.some(({ metrics }) => metrics.prices.length === 0);
  const partialPrices =
    allPrices.length > 0 && (isPartial(totalModels, allPrices.length) || hasEntryWithoutPrice);

  const area = formatPinArea(allAreas);
  const price = formatPinPriceSummary(allPrices, { partial: partialPrices });
  const hasData = Boolean(area || price.short);

  const areaText = count > 1 ? (area ? `${count}건 · ${area}` : `${count}건`) : area;
  const priceText = price.short ?? UNKNOWN;

  const titleLabel = count === 1 ? entries[0]!.title : `${entries[0]!.title} 외 ${count - 1}건`;
  const visibleLabel = [areaText, priceText].filter(Boolean).join(' ');

  const notes: string[] = [];
  if (price.range) notes.push(`주택형별 최고가 ${price.range}`);
  if (partialPrices) notes.push('일부 주택형 가격 확인');
  const suffix = notes.length ? ` (${notes.join(', ')})` : '';

  return {
    areaText,
    priceText,
    hasData,
    count,
    ariaLabel: `${titleLabel}, ${visibleLabel}${suffix}`,
  };
}
