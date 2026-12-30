import { commonErrorMessage, statusOf } from '../shared/api/errors';

/** 공고 조회는 번호만 보내므로, 400은 0처럼 쓰지 않는 번호라는 뜻입니다. */
export const noticeErrorMessage = (error: unknown) =>
  commonErrorMessage(error) ??
  ([400, 404].includes(statusOf(error) ?? 0)
    ? '해당 번호의 공고를 찾을 수 없습니다.'
    : '공고를 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.');
