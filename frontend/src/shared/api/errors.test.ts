import { expect, it } from 'vitest';
import { ApiError, errorMessage } from './errors';

const closed = '이 환경에서는 사용할 수 없는 기능입니다.';

it('닫힌 기능의 403은 접속 주소 문제로 안내하지 않는다', () => {
  // ACCESS_DENIED는 MVP 필터, FORBIDDEN은 Security의 기본 거부가 돌려줍니다.
  expect(errorMessage(new ApiError(403, 'ACCESS_DENIED'))).toBe(closed);
  expect(errorMessage(new ApiError(403, 'FORBIDDEN'))).toBe(closed);
});

it('접속 주소가 달라 거절된 403은 주소를 안내한다', () => {
  expect(errorMessage(new ApiError(403, 'REQUEST_ORIGIN_REJECTED'))).toBe(
    '서버가 현재 주소의 요청을 허용하지 않습니다.',
  );
});
