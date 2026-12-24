import { http, HttpResponse } from 'msw/http';
import type {
  Credentials,
  DraftImport,
  Interest,
  InterestUpdate,
  PasswordReset,
  Preferences,
  Profile,
  SignUpRequest,
  TokenRequest,
} from '../shared/api/types';
import { guestDraft } from './guest-draft';

export const failure = (status: number, code: string, message: string) =>
  HttpResponse.json({ code, message }, { status });
export const done = (status = 204) => new HttpResponse(null, { status });

/** 메일 링크에 담겨 오는 토큰과 같은 형식의 가짜 값입니다. 한 번 쓰면 무효가 됩니다. */
export const mockTokens = { reset: 'R'.repeat(43), verify: 'V'.repeat(43) };

/** 가상 회원입니다. 화면을 새로고침하면 처음 상태로 돌아갑니다. */
const initial = () => ({
  accounts: new Map([['member@example.com', 'mock-password']]),
  signedIn: false,
  tokens: new Set(Object.values(mockTokens)),
  profile: {} as Profile,
  interests: new Map<string, Interest>(),
  preferences: {
    preferredRegions: [],
    facilityCategories: [],
    preferredHousingTypes: [],
  } as Preferences,
});
let state = initial();
export const isSignedIn = () => state.signedIn;
export const resetMember = () => {
  state = initial();
};

const unauthorized = () => failure(401, 'AUTHENTICATION_REQUIRED', '로그인이 필요합니다.');
const badRequest = () => failure(400, 'INVALID_REQUEST', '요청을 확인해 주세요.');
const session = () => {
  state.signedIn = true;
  return HttpResponse.json({
    accessToken: 'mock-access',
    tokenType: 'Bearer',
    expiresInSeconds: 900,
  });
};

const conflict = () => failure(409, 'STATE_CONFLICT', '현재 상태와 충돌하는 요청입니다.');

/** 버전 확인과 키 발급만 흉내 냅니다. 답변 검증은 서버가 맡으므로 여기서 다시 만들지 않습니다. */
function storeProfile(next: Profile): Profile {
  const { clientSchemaVersion, spouseResetConfirmed, ...facts } = next;
  void clientSchemaVersion;
  void spouseResetConfirmed;
  state.profile = {
    applyingWith: 'ALONE',
    ...facts,
    revision: (state.profile.revision ?? -1) + 1,
    household: (facts.household ?? []).map((member) => ({
      ...member,
      memberKey: member.memberKey ?? crypto.randomUUID(),
    })),
    ownedHomes: (facts.ownedHomes ?? []).map((home) => ({
      ...home,
      homeKey: home.homeKey ?? crypto.randomUUID(),
      ownershipNeedsReconfirmation: false,
    })),
  };
  return state.profile;
}
const member = (respond: () => Response) => (state.signedIn ? respond() : unauthorized());

export const memberHandlers = [
  http.get('/api/v1/members/me/profile', () => member(() => HttpResponse.json(state.profile))),
  http.put('/api/v1/members/me/profile', async ({ request }) => {
    const next = (await request.json()) as Profile;
    return member(() =>
      (next.revision ?? undefined) === state.profile.revision
        ? HttpResponse.json(storeProfile(next))
        : conflict(),
    );
  }),
  http.post('/api/v1/members/me/profile/import-draft', async ({ request }) => {
    const { overwriteExisting, revision } = (await request.json()) as DraftImport;
    return member(() => {
      const answers = guestDraft.current?.answers;
      if (!answers) return failure(404, 'GUEST_DRAFT_NOT_FOUND', '저장한 임시 답변이 없습니다.');
      if (state.profile.revision !== undefined && !overwriteExisting) {
        return failure(409, 'PROFILE_EXISTS', '기존 프로필이 있습니다. 덮어쓸지 선택해 주세요.');
      }
      if ((revision ?? undefined) !== state.profile.revision) return conflict();
      guestDraft.current = null;
      return HttpResponse.json(storeProfile(answers));
    });
  }),
  http.get('/api/v1/members/me/preferences', () =>
    member(() => HttpResponse.json(state.preferences)),
  ),
  http.put('/api/v1/members/me/preferences', async ({ request }) => {
    const next = (await request.json()) as Preferences;
    return member(() => {
      state.preferences = next;
      return HttpResponse.json(next);
    });
  }),
  http.get('/api/v1/interests', ({ request }) => {
    const params = new URL(request.url).searchParams;
    const page = Number(params.get('page') ?? 0);
    const size = Number(params.get('size') ?? 20);
    const applications = params.get('view') === 'APPLICATIONS';
    return member(() => {
      const items = [...state.interests.values()].filter(({ status, bookmarked }) =>
        applications ? status !== 'INTERESTED' : bookmarked,
      );
      return HttpResponse.json({
        items: items.slice(page * size, (page + 1) * size),
        page,
        size,
        totalElements: items.length,
      });
    });
  }),
  http.put('/api/v1/interests/:id', async ({ request, params }) => {
    const { status, bookmarked } = (await request.json()) as InterestUpdate;
    return member(() => {
      const announcementId = String(params.id);
      const saved: Interest = {
        announcementId,
        status,
        bookmarked: bookmarked ?? state.interests.get(announcementId)?.bookmarked ?? true,
        updatedAt: new Date().toISOString(),
      };
      state.interests.set(announcementId, saved);
      return HttpResponse.json(saved);
    });
  }),
  http.delete('/api/v1/interests/:id', ({ params }) =>
    member(() => {
      const old = state.interests.get(String(params.id));
      if (old) state.interests.set(old.announcementId, { ...old, bookmarked: false });
      return done();
    }),
  ),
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
  http.post('/api/v1/auth/password-reset/request', () => done(202)),
  http.post('/api/v1/auth/password-reset/confirm', async ({ request }) => {
    const { token, newPassword } = (await request.json()) as PasswordReset;
    if (token !== mockTokens.reset || !state.tokens.delete(token)) return badRequest();
    state.accounts.set('member@example.com', newPassword);
    state.signedIn = false;
    return done();
  }),
  http.post('/api/v1/auth/email-verification/request', () =>
    state.signedIn ? done(202) : unauthorized(),
  ),
  http.post('/api/v1/auth/email-verification/confirm', async ({ request }) => {
    const { token } = (await request.json()) as TokenRequest;
    return token === mockTokens.verify && state.tokens.delete(token) ? done() : badRequest();
  }),
];
