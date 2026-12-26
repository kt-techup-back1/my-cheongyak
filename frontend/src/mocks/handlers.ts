import { http, HttpResponse } from 'msw/http';
import type {
  AnnouncementDetail,
  AnnouncementPage,
  DiscoveryQuery,
  EligibilityResult,
  GuestAnswers,
  GuestDraft,
} from '../shared/api/types';
import eligibility from './data/eligibility-1024.json';
import notice from './data/notice-1024.json';
import { guestDraft } from './guest-draft';
import { failure, isSignedIn, memberHandlers } from './member-handlers';
import { recommend } from './recommendations';

/** 로컬 서버의 표본 공고(1024) 응답을 저장한 값입니다. 자격은 다시 계산하지 않고 항상 같은 결과를 줍니다. */
const detail = notice as AnnouncementDetail;
const result = eligibility as EligibilityResult;
const page: AnnouncementPage = {
  items: [detail],
  page: 0,
  size: 20,
  totalElements: 1,
};

const missingDraft = () =>
  failure(404, 'GUEST_DRAFT_NOT_FOUND', '저장한 임시 답변이 없거나 만료됐습니다.');

const store = (answers: GuestAnswers): GuestDraft => {
  const expiresAt = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString();
  guestDraft.current = { answers, expiresAt };
  return guestDraft.current;
};

export const handlers = [
  http.get('/api/v1/announcements', ({ request }) => {
    const region = new URL(request.url).searchParams.get('region');
    const empty = region !== null && region !== detail.region;
    return HttpResponse.json(empty ? { ...page, items: [], totalElements: 0 } : page);
  }),
  http.get('/api/v1/announcements/map/summary', () =>
    HttpResponse.json({
      asOf: '2026-12-28',
      closingWithinDays: 3,
      regions: [
        {
          region: 'SEOUL',
          openCount: 2,
          upcomingCount: 4,
          closingSoonCount: 1,
          unknownCount: 0,
        },
        {
          region: 'GYEONGGI',
          openCount: 0,
          upcomingCount: 0,
          closingSoonCount: 0,
          unknownCount: 0,
        },
      ],
    }),
  ),
  http.get('/api/v1/announcements/:id', ({ params }) =>
    params.id === detail.id
      ? HttpResponse.json(detail)
      : failure(404, 'RESOURCE_NOT_FOUND', '공고를 찾을 수 없습니다.'),
  ),
  // 로컬 표본처럼 단지 좌표가 없는 상태입니다.
  http.get('/api/v1/announcements/:id/complexes/:complexId/facilities', () =>
    HttpResponse.json({ status: 'NEEDS_REVIEW', items: [] }),
  ),
  http.post('/api/v1/announcements/:id/supplies/:supplyId/eligibility', () =>
    guestDraft.current || isSignedIn() ? HttpResponse.json(result) : missingDraft(),
  ),
  http.post('/api/v1/recommendations', async ({ request }) =>
    guestDraft.current || isSignedIn()
      ? HttpResponse.json(recommend((await request.json()) as DiscoveryQuery))
      : failure(401, 'AUTHENTICATION_REQUIRED', '로그인이 필요합니다.'),
  ),
  http.get('/api/v1/guest/draft', () =>
    guestDraft.current ? HttpResponse.json(guestDraft.current) : missingDraft(),
  ),
  http.post('/api/v1/guest/draft', async ({ request }) =>
    guestDraft.current
      ? failure(409, 'GUEST_DRAFT_EXISTS', '이미 저장한 임시 답변이 있습니다.')
      : HttpResponse.json(store((await request.json()) as GuestAnswers), { status: 201 }),
  ),
  http.put('/api/v1/guest/draft', async ({ request }) =>
    guestDraft.current
      ? HttpResponse.json(store((await request.json()) as GuestAnswers))
      : missingDraft(),
  ),
  http.delete('/api/v1/guest/draft', () => {
    guestDraft.current = null;
    return new HttpResponse(null, { status: 204 });
  }),
  ...memberHandlers,
  // 준비하지 않은 API는 서버의 미구현 응답처럼 드러냅니다.
  http.all('/api/*', () => failure(501, 'NOT_IMPLEMENTED', '아직 구현되지 않은 기능입니다.')),
];
