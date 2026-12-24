import type { InterestStatus } from '../../shared/api/types';

/** 사용자가 직접 남기는 기록입니다. INTERESTED는 신청 기록이 없다는 뜻입니다. */
export const statusNames: Record<InterestStatus, string> = {
  INTERESTED: '기록 없음',
  PLANNED: '신청 예정',
  APPLIED: '신청함',
  WON: '당첨',
  NOT_WON: '당첨되지 않음',
};
