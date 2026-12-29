import type { paths } from './generated/openapi';

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE';

interface Policy {
  /**
   * none: 로그인과 무관 · optional: 로그인했으면 회원으로 요청 · required: 회원 전용.
   * 토큰을 붙이고 재발급하는 일은 client.ts만 합니다.
   */
  auth: 'none' | 'optional' | 'required';
  /** 요청·응답 본문을 API 검증 패널에 넘기지 않습니다. */
  private: boolean;
}

/** 계약에 있는 주소와 메서드의 조합만 허용합니다. openapi.yaml이 바뀌면 타입 검사가 실패합니다. */
type Endpoint = {
  [P in keyof paths]: {
    [M in Method]: Lowercase<M> extends keyof paths[P]
      ? [Exclude<paths[P][Lowercase<M>], undefined>] extends [never]
        ? never
        : Policy & { method: M; path: P }
      : never;
  }[Method];
}[keyof paths];

export const endpoints = {
  list: { method: 'GET', path: '/announcements', auth: 'none', private: false },
  mapSummary: {
    method: 'GET',
    path: '/announcements/map/summary',
    auth: 'none',
    private: false,
  },
  detail: { method: 'GET', path: '/announcements/{announcementId}', auth: 'none', private: false },
  draft: { method: 'GET', path: '/guest/draft', auth: 'none', private: true },
  save: { method: 'POST', path: '/guest/draft', auth: 'none', private: true },
  replace: { method: 'PUT', path: '/guest/draft', auth: 'none', private: true },
  remove: { method: 'DELETE', path: '/guest/draft', auth: 'none', private: true },
  eligibility: {
    method: 'POST',
    path: '/announcements/{announcementId}/supplies/{supplyId}/eligibility',
    auth: 'optional',
    private: true,
  },
  recommendations: { method: 'POST', path: '/recommendations', auth: 'optional', private: true },
  signUp: { method: 'POST', path: '/auth/signup', auth: 'none', private: true },
  login: { method: 'POST', path: '/auth/login', auth: 'none', private: true },
  logout: { method: 'POST', path: '/auth/logout', auth: 'none', private: true },
  requestPasswordReset: {
    method: 'POST',
    path: '/auth/password-reset/request',
    auth: 'none',
    private: true,
  },
  confirmPasswordReset: {
    method: 'POST',
    path: '/auth/password-reset/confirm',
    auth: 'none',
    private: true,
  },
  requestEmailVerification: {
    method: 'POST',
    path: '/auth/email-verification/request',
    auth: 'required',
    private: true,
  },
  confirmEmailVerification: {
    method: 'POST',
    path: '/auth/email-verification/confirm',
    auth: 'none',
    private: true,
  },
  profile: { method: 'GET', path: '/members/me/profile', auth: 'required', private: true },
  replaceProfile: { method: 'PUT', path: '/members/me/profile', auth: 'required', private: true },
  importDraft: {
    method: 'POST',
    path: '/members/me/profile/import-draft',
    auth: 'required',
    private: true,
  },
  preferences: { method: 'GET', path: '/members/me/preferences', auth: 'required', private: true },
  replacePreferences: {
    method: 'PUT',
    path: '/members/me/preferences',
    auth: 'required',
    private: true,
  },
  interests: { method: 'GET', path: '/interests', auth: 'required', private: true },
  saveInterest: {
    method: 'PUT',
    path: '/interests/{announcementId}',
    auth: 'required',
    private: true,
  },
  removeInterest: {
    method: 'DELETE',
    path: '/interests/{announcementId}',
    auth: 'required',
    private: true,
  },
  facilities: {
    method: 'GET',
    path: '/announcements/{announcementId}/complexes/{complexId}/facilities',
    auth: 'none',
    private: false,
  },
  walkingRoute: {
    method: 'GET',
    path: '/announcements/{announcementId}/complexes/{complexId}/facilities/{facilityId}/walking-route',
    auth: 'none',
    private: false,
  },
} as const satisfies Record<string, Endpoint>;

export type EndpointKey = keyof typeof endpoints;

type OperationOf<K extends EndpointKey> = (typeof endpoints)[K] extends {
  method: infer M extends Method;
  path: infer P extends keyof paths;
}
  ? paths[P][Lowercase<M> & keyof paths[P]]
  : never;

type JsonOf<T> = T extends { content: { 'application/json': infer Body } } ? Body : undefined;

type SuccessOf<R> = R extends { 200: infer Ok }
  ? JsonOf<Ok>
  : R extends { 201: infer Created }
    ? JsonOf<Created>
    : undefined;

export type ResponseOf<K extends EndpointKey> =
  OperationOf<K> extends { responses: infer R } ? SuccessOf<R> : never;

export type BodyOf<K extends EndpointKey> =
  OperationOf<K> extends { requestBody: { content: { 'application/json': infer Body } } }
    ? Body
    : undefined;

export type QueryOf<K extends EndpointKey> =
  OperationOf<K> extends { parameters: { query?: infer Q } } ? Exclude<Q, undefined> : never;
