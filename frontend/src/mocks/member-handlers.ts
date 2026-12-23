import { http, HttpResponse } from 'msw/http';
import type { Credentials, SignUpRequest } from '../shared/api/types';

export const failure = (status: number, code: string, message: string) =>
  HttpResponse.json({ code, message }, { status });
export const done = (status = 204) => new HttpResponse(null, { status });

/** 가상 회원입니다. 화면을 새로고침하면 처음 상태로 돌아갑니다. */
const initial = () => ({
  accounts: new Map([['member@example.com', 'mock-password']]),
  signedIn: false,
});
let state = initial();
export const resetMember = () => {
  state = initial();
};

const unauthorized = () => failure(401, 'AUTHENTICATION_REQUIRED', '로그인이 필요합니다.');
const session = () => {
  state.signedIn = true;
  return HttpResponse.json({
    accessToken: 'mock-access',
    tokenType: 'Bearer',
    expiresInSeconds: 900,
  });
};

export const memberHandlers = [
  http.post('/api/v1/auth/signup', async ({ request }) => {
    const { email, password } = (await request.json()) as SignUpRequest;
    if (state.accounts.has(email)) {
      return failure(409, 'EMAIL_EXISTS', '이미 가입된 이메일입니다.');
    }
    state.accounts.set(email, password);
    return done(201);
  }),
  http.post('/api/v1/auth/login', async ({ request }) => {
    const { email, password } = (await request.json()) as Credentials;
    return state.accounts.get(email) === password ? session() : unauthorized();
  }),
  http.post('/api/v1/auth/reissue', () => (state.signedIn ? session() : unauthorized())),
  http.post('/api/v1/auth/logout', () => {
    state.signedIn = false;
    return done();
  }),
];
