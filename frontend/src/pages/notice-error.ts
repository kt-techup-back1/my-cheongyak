import { commonErrorMessage, statusOf } from '../shared/api/errors';

export const noticeErrorMessage = (error: unknown) =>
  commonErrorMessage(error) ??
  (statusOf(error) === 404
    ? '해당 번호의 공고를 찾을 수 없습니다.'
    : '공고를 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요.');
