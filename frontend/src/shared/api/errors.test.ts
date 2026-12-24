import { expect, it } from 'vitest';
import { ApiError, errorMessage } from './errors';

it.each(['ACCESS_DENIED', 'FORBIDDEN', 'OTHER', undefined])(
  '일반 403(%s)은 접근 거부로 안내한다',
  (code) => {
    expect(errorMessage(new ApiError(403, code))).toBe('이 요청을 처리할 권한이 없습니다.');
  },
);

it('접속 주소가 달라 거절된 403은 주소를 안내한다', () => {
  expect(errorMessage(new ApiError(403, 'REQUEST_ORIGIN_REJECTED'))).toBe(
    '서버가 현재 주소의 요청을 허용하지 않습니다.',
  );
});
