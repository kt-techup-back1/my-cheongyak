import { describe, expect, it } from 'vitest';
import {
  buildPinDisplay,
  extractNoticePinMetrics,
  formatNoticeSelectionMeta,
  formatPinArea,
  formatPinPrice,
  formatPinPriceSummary,
  toPinPyeong,
} from './pin-summary';

describe('toPinPyeong / formatPinArea', () => {
  it('전용면적 ㎡를 0.3025 기준으로 평수로 변환하고 경계값을 처리한다', () => {
    expect(toPinPyeong(59.92)).toBe(18);
    expect(toPinPyeong(84.9409)).toBe(26);
    expect(toPinPyeong(114.8)).toBe(35);
    expect(toPinPyeong(1)).toBe(0.3);
    expect(toPinPyeong(0.1)).toBe(0.1);
  });

  it('단일 면적과 다중 면적 범위를 구분하고, 비정상 값은 무시한다', () => {
    expect(formatPinArea([84.94])).toBe('26평');
    expect(formatPinArea([84.94, 84.99])).toBe('26평');
    expect(formatPinArea([59.92, 84.94, 114.8])).toBe('18~35평');
    expect(formatPinArea([0, -10, null, undefined, Number.NaN])).toBeNull();
    expect(formatPinArea([null, 59.92])).toBe('18평');
  });
});

describe('formatPinPrice / formatPinPriceSummary', () => {
  it('원·만원·억원 단위와 반올림 경계값을 정확히 표기한다', () => {
    expect(formatPinPrice(9_500)).toBe('9,500원');
    expect(formatPinPrice(10_000)).toBe('1만');
    expect(formatPinPrice(85_000_000)).toBe('8,500만');
    expect(formatPinPrice(99_990_000)).toBe('9,999만');
    expect(formatPinPrice(99_999_000)).toBe('1억');
    expect(formatPinPrice(100_000_000)).toBe('1억');
    expect(formatPinPrice(700_000_000)).toBe('7억');
    expect(formatPinPrice(750_000_000)).toBe('7.5억');
    expect(formatPinPrice(1_234_000_000)).toBe('12.3억');
    expect(formatPinPrice(0)).toBe('미확인');
    expect(formatPinPrice(-100)).toBe('미확인');
  });

  it('주택형별 최고가(topPriceWon)를 실제 최저 분양가로 오해하지 않게 최고가 기준으로 표기한다', () => {
    expect(formatPinPriceSummary([700_000_000])).toEqual({ short: '최고가 7억', range: '7억' });
    expect(formatPinPriceSummary([700_000_000], { partial: true })).toEqual({
      short: '최고가 7억(일부)',
      range: '7억',
    });
    expect(formatPinPriceSummary([520_000_000, 980_000_000])).toEqual({
      short: '최고가 5.2억~',
      range: '5.2억~9.8억',
    });
    expect(formatPinPriceSummary([520_000_000, 980_000_000, null], { partial: true })).toEqual({
      short: '최고가 5.2억~(일부)',
      range: '5.2억~9.8억',
    });
    expect(formatPinPriceSummary([701_000_000, 702_000_000])).toEqual({
      short: '최고가 7억~',
      range: '7억 이상',
    });
    expect(formatPinPriceSummary([null, 0, undefined])).toEqual({ short: null, range: null });
  });
});

describe('extractNoticePinMetrics / buildPinDisplay', () => {
  it('단지와 미배정 주택형에서 전체 주택형 수와 가격·면적을 추출하고 부분 확인 여부를 표시한다', () => {
    const full = extractNoticePinMetrics({
      complexes: [
        {
          id: '1',
          name: '테스트단지',
          address: null,
          associationStatus: 'VERIFIED',
          housingModels: [
            {
              id: '10',
              name: '59A',
              exclusiveAreaM2: 59.92,
              topPriceWon: 520_000_000,
              specialHouseholdTotal: null,
              supplyQuantities: [],
            },
          ],
        },
      ],
      unassignedHousingModels: [
        {
          id: '11',
          name: '84A',
          exclusiveAreaM2: 84.94,
          topPriceWon: 750_000_000,
          specialHouseholdTotal: null,
          supplyQuantities: [],
        },
      ],
    });
    expect(full).toEqual({
      modelCount: 2,
      areas: [59.92, 84.94],
      prices: [520_000_000, 750_000_000],
    });
    expect(formatNoticeSelectionMeta(full)).toBe('전용 18~26평 · 주택형별 최고가 5.2억~7.5억');

    const partial = extractNoticePinMetrics({
      complexes: [
        {
          id: '1',
          name: '부분단지',
          address: null,
          associationStatus: 'VERIFIED',
          housingModels: [
            {
              id: '10',
              name: '59A',
              exclusiveAreaM2: 59.92,
              topPriceWon: 520_000_000,
              specialHouseholdTotal: null,
              supplyQuantities: [],
            },
            {
              id: '11',
              name: '84A',
              exclusiveAreaM2: 84.94,
              topPriceWon: null,
              specialHouseholdTotal: null,
              supplyQuantities: [],
            },
          ],
        },
      ],
      unassignedHousingModels: [],
    });
    expect(formatNoticeSelectionMeta(partial)).toBe(
      '전용 18~26평 · 주택형별 최고가 5.2억(일부 주택형 확인)',
    );
    expect(buildPinDisplay([{ title: '부분 공고', metrics: partial }])).toEqual({
      areaText: '18~26평',
      priceText: '최고가 5.2억(일부)',
      hasData: true,
      count: 1,
      ariaLabel:
        '부분 공고, 18~26평 최고가 5.2억(일부) (주택형별 최고가 5.2억, 일부 주택형 가격 확인)',
    });

    const multiPartial = {
      modelCount: 3,
      areas: [59.92, 84.94, 114.8],
      prices: [520_000_000, 980_000_000],
    };
    expect(buildPinDisplay([{ title: '다중 부분 공고', metrics: multiPartial }])).toEqual({
      areaText: '18~35평',
      priceText: '최고가 5.2억~(일부)',
      hasData: true,
      count: 1,
      ariaLabel:
        '다중 부분 공고, 18~35평 최고가 5.2억~(일부) (주택형별 최고가 5.2억~9.8억, 일부 주택형 가격 확인)',
    });
  });

  it('가격·면적 유무와 다건 묶음에 따라 핀 표시와 접근성 이름을 만든다', () => {
    expect(
      buildPinDisplay([
        { title: '단일 공고', metrics: { modelCount: 1, areas: [84.94], prices: [700_000_000] } },
      ]),
    ).toEqual({
      areaText: '26평',
      priceText: '최고가 7억',
      hasData: true,
      count: 1,
      ariaLabel: '단일 공고, 26평 최고가 7억 (주택형별 최고가 7억)',
    });

    expect(
      buildPinDisplay([
        { title: '면적만 있음', metrics: { modelCount: 1, areas: [59.9], prices: [] } },
      ]),
    ).toEqual({
      areaText: '18평',
      priceText: '미확인',
      hasData: true,
      count: 1,
      ariaLabel: '면적만 있음, 18평 미확인',
    });

    expect(
      buildPinDisplay([
        { title: '가격만 있음', metrics: { modelCount: 1, areas: [], prices: [650_000_000] } },
      ]),
    ).toEqual({
      areaText: null,
      priceText: '최고가 6.5억',
      hasData: true,
      count: 1,
      ariaLabel: '가격만 있음, 최고가 6.5억 (주택형별 최고가 6.5억)',
    });

    expect(
      buildPinDisplay([{ title: '값 없음', metrics: { modelCount: 0, areas: [], prices: [] } }]),
    ).toEqual({
      areaText: null,
      priceText: '미확인',
      hasData: false,
      count: 1,
      ariaLabel: '값 없음, 미확인',
    });

    expect(
      buildPinDisplay([
        { title: 'A 공고', metrics: { modelCount: 1, areas: [59.9], prices: [500_000_000] } },
        { title: 'B 공고', metrics: { modelCount: 1, areas: [84.9], prices: [800_000_000] } },
      ]),
    ).toEqual({
      areaText: '2건 · 18~26평',
      priceText: '최고가 5억~',
      hasData: true,
      count: 2,
      ariaLabel: 'A 공고 외 1건, 2건 · 18~26평 최고가 5억~ (주택형별 최고가 5억~8억)',
    });
  });
});
