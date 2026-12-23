import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { resetMember } from '../mocks/member-handlers';
import { openScreen, signInScreen, signOutScreen } from '../mocks/open-screen';
import type { WalkingResult } from '../shared/api/types';

const base = '/api/v1/announcements/1024/complexes/1101/facilities';
const server = setupServer(...handlers);
const requests: string[] = [];
server.events.on('request:start', ({ request }) => {
  requests.push(new URL(request.url).pathname);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
afterEach(() => {
  resetMember();
  signOutScreen();
  server.resetHandlers();
  localStorage.clear();
  requests.length = 0;
});
afterAll(() => server.close());

const place = (id: string, name: string, category: string, straightMeters: number | null) => ({
  id,
  name,
  category,
  straightMeters,
  point: { longitude: 126.9, latitude: 37.5 },
});
const respond = (body: object) => server.use(http.get(base, () => HttpResponse.json(body)));
const available = (...items: ReturnType<typeof place>[]) => respond({ status: 'AVAILABLE', items });
const walking = (result: Partial<WalkingResult>) =>
  server.use(
    http.get(`${base}/:id/walking-route`, () =>
      HttpResponse.json({
        status: 'NEEDS_REVIEW',
        distanceMeters: null,
        durationSeconds: null,
        withinTenMinutes: null,
        ...result,
      }),
    ),
  );

it('1,000m까지만 보여주고, 없는 종류와 확인하지 못한 단지를 구분한다', async () => {
  available(place('1', '가까운 공원', 'PARK', 1000), place('2', '먼 공원', 'PARK', 1001));
  const { user } = openScreen('/notice/1024');
  const park = await screen.findByText('공원');
  await user.click(park);
  expect(screen.getByText('가까운 공원')).toBeInTheDocument();
  expect(screen.queryByText('먼 공원')).toBeNull();
  expect(screen.getByText(/지하철역/).closest('li')).toHaveTextContent('1km 안에 없음');
});

it('단지 좌표를 확인하지 못했으면 시설이 없다고 하지 않는다', async () => {
  respond({ status: 'NEEDS_REVIEW', items: [] });
  openScreen('/notice/1024');
  await screen.findByText(/단지 위치를 확인하지 못해/);
  expect(screen.queryByText(/1km 안에 없음/)).toBeNull();
});

it('시설 자료가 하나도 없으면 자료가 없을 수 있다고 알린다', async () => {
  available();
  openScreen('/notice/1024');
  await screen.findByText(/시설 자료를 아직 모으지 못했을 수 있습니다/);
  expect(screen.queryByText(/1km 안에 없음/)).toBeNull();
});

it('도보 시간은 누른 시설만 조회한다', async () => {
  available(place('1', '문래역', 'SUBWAY', 320), place('2', '영등포구청역', 'SUBWAY', 900));
  walking({
    status: 'AVAILABLE',
    evaluationState: 'NOT_MET',
    distanceMeters: 810,
    durationSeconds: 601,
    withinTenMinutes: false,
  });
  const { user } = openScreen('/notice/1024');
  await user.click(await screen.findByText('지하철역'));
  expect(requests.filter((path) => path.endsWith('/walking-route'))).toEqual([]);
  await user.click(screen.getByRole('button', { name: '문래역 도보 시간 확인' }));
  expect(await screen.findByText(/도보 약 11분 · 810m/)).toHaveTextContent('10분을 넘습니다');
  expect(requests.filter((path) => path.endsWith('/walking-route'))).toEqual([
    `${base}/1/walking-route`,
  ]);
});

it.each([
  ['LOCATION_UNCONFIRMED', /위치를 확인하지 못해/],
  ['ROUTE_FAILED', /도보 경로를 확인하지 못했습니다/],
  ['QUOTA_PARTIAL', /오늘 확인할 수 있는 횟수를 모두 썼습니다/],
  ['NOT_EVALUATED', /아직 확인하지 않았습니다/],
] as const)('%s를 10분 초과로 보여주지 않는다', async (evaluationState, message) => {
  available(place('1', '문래역', 'SUBWAY', 320));
  walking({ evaluationState });
  const { user } = openScreen('/notice/1024');
  await user.click(await screen.findByText('지하철역'));
  await user.click(screen.getByRole('button', { name: /도보 시간 확인/ }));
  const row = (await screen.findByText(message)).closest('li');
  expect(row).toHaveTextContent('직선거리 320m');
  expect(row).not.toHaveTextContent('10분을 넘습니다');
});

it('회원이 고른 생활시설을 먼저 펼쳐 보여준다', async () => {
  const api = (path: string, method: string, body: object) =>
    fetch(`/api/v1${path}`, { method, body: JSON.stringify(body) });
  await api('/auth/login', 'POST', { email: 'member@example.com', password: 'mock-password' });
  await api('/members/me/preferences', 'PUT', {
    preferredRegions: [],
    facilityCategories: ['PARK'],
    preferredHousingTypes: [],
  });
  available(place('1', '문래역', 'SUBWAY', 320), place('2', '문래공원', 'PARK', 400));
  signInScreen();
  openScreen('/notice/1024');
  await waitFor(() => {
    const [first] = within(screen.getByRole('list', { name: '주변 시설 종류' })).getAllByRole(
      'listitem',
    );
    expect(first).toHaveTextContent('공원');
    expect(first?.querySelector('details')).toHaveAttribute('open');
  });
});

it('조회에 실패하면 다시 조회할 수 있다', async () => {
  server.use(http.get(base, () => new HttpResponse(null, { status: 500 })));
  const { user } = openScreen('/notice/1024');
  await screen.findByText('주변 시설을 불러오지 못했습니다.');
  available(place('1', '문래역', 'SUBWAY', 320));
  await user.click(screen.getByRole('button', { name: '시설 다시 조회' }));
  await screen.findByText('지하철역');
});
