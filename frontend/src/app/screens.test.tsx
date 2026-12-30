import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import type userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw/http';
import { setupServer } from 'msw/node';
import { afterAll, afterEach, beforeAll, beforeEach, expect, it } from 'vitest';
import { handlers } from '../mocks/handlers';
import { openScreen as open } from '../mocks/open-screen';
import { connectInspection } from '../shared/inspection/port';
import { todayInSeoul } from '../shared/lib/format';

/** 서버 대신 Mock 응답으로 화면 상태를 확인합니다. 실제 서버와의 연동은 tests/의 E2E가 확인합니다. */
const requests: string[] = [];
const server = setupServer(...handlers);
server.events.on('request:start', ({ request }) => {
  requests.push(`${request.method} ${new URL(request.url).pathname}`);
});
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }));
beforeEach(async () => {
  await fetch('/api/v1/guest/draft', { method: 'DELETE' });
  requests.length = 0;
});
afterEach(() => {
  server.resetHandlers();
  connectInspection(undefined);
  document.documentElement.removeAttribute('data-draft');
});
afterAll(() => server.close());

/** 답변 화면은 저장한 답변을 조회하는 동안 입력을 잠급니다. */
const ready = () =>
  waitFor(() => expect(screen.getByRole('button', { name: '계속' })).toBeEnabled());
const failWith = (path: string, status: number, code: string, headers?: Record<string, string>) =>
  server.use(http.all(path, () => HttpResponse.json({ code }, { status, headers })));

it('공고 상세의 오류를 알리고 다시 조회할 수 있다', async () => {
  failWith('/api/v1/announcements/1024', 502, 'UPSTREAM_UNAVAILABLE');
  const { user } = open('/notice/1024');
  await screen.findByRole('alert');
  server.resetHandlers();
  await user.click(screen.getByRole('button', { name: '다시 조회' }));
  await screen.findByRole('heading', { level: 1, name: '해링턴 플레이스 문래' });
});

it('화면을 쓰다가 연결이 끊겨도 멈춰 기다리지 않고 조회 실패를 알린다', async () => {
  const { router } = open('/');
  await screen.findByRole('heading', { level: 1 });
  server.use(http.get('/api/v1/announcements/1024', () => HttpResponse.error()));
  window.dispatchEvent(new Event('offline'));
  try {
    await router.navigate('/notice/1024');
    await screen.findByRole('alert');
    expect(screen.getByRole('button', { name: '다시 조회' })).toBeEnabled();
  } finally {
    window.dispatchEvent(new Event('online'));
  }
});

it('요청이 많으면 기다릴 시간을 안내한다', async () => {
  failWith('/api/v1/announcements/1024', 429, 'RATE_LIMITED', { 'Retry-After': '30' });
  open('/notice/1024');
  expect(await screen.findByRole('alert')).toHaveTextContent('30초 뒤');
});

it('목록 API가 미구현이면 예시 공고 대신 미구현이라고 안내한다', async () => {
  failWith('/api/v1/announcements', 501, 'NOT_IMPLEMENTED');
  open('/explore');
  await screen.findByText('공고 목록은 아직 구현되지 않은 기능입니다.');
  expect(screen.queryByText(/창동 리버뷰/)).toBeNull();
  expect(screen.queryByRole('button', { name: '목록 다시 조회' })).toBeNull();
});

it('목록 장애를 예시 공고로 가리지 않는다', async () => {
  failWith('/api/v1/announcements', 502, 'UPSTREAM_UNAVAILABLE');
  open('/explore');
  await screen.findByRole('button', { name: '목록 다시 조회' });
  expect(screen.queryByText(/창동 리버뷰/)).toBeNull();
});

it('목록을 불러오는 중에 지역을 바꿔도 새 지역으로 다시 조회한다', async () => {
  const regions: (string | null)[] = [];
  server.use(
    http.get('/api/v1/announcements', async ({ request }) => {
      const region = new URL(request.url).searchParams.get('region');
      regions.push(region);
      // 처음 조회는 끝나지 않은 채로 둡니다.
      if (!region) await new Promise(() => {});
      return HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 7 });
    }),
  );
  const { user } = open('/explore');
  await waitFor(() => expect(regions).toEqual([null]));
  await user.selectOptions(screen.getByLabelText('지역'), '경기');
  await screen.findByText(/조회된 공고 7건/);
  expect(regions).toEqual([null, 'GYEONGGI']);
});

/** 공개 목록 요청의 시·도와 쪽 번호를 기록합니다. 전체는 1,163건, 시·도별로는 204건입니다. */
function recordListRequests(fail?: (call: string) => Response | undefined) {
  const calls: string[] = [];
  server.use(
    http.get('/api/v1/announcements', ({ request }) => {
      const params = new URL(request.url).searchParams;
      const region = params.get('region');
      const page = Number(params.get('page'));
      const call = `${region ?? 'ALL'}:${page}`;
      calls.push(call);
      return (
        fail?.(call) ??
        HttpResponse.json({
          items: [
            {
              id: '1',
              title: '창동 리버뷰',
              region: region ?? 'SEOUL',
              supplyTypes: ['GENERAL'],
              noticeDate: null,
            },
          ],
          page,
          size: 20,
          totalElements: region ? 204 : 1163,
        })
      );
    }),
  );
  return calls;
}

it('검색어로 시·도 이름만 적으면 그 지역의 첫 쪽부터 찾고, 지우면 전체로 돌아온다', async () => {
  const calls = recordListRequests();
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 1,163건/);
  await user.click(screen.getByRole('button', { name: '다음' }));
  await waitFor(() => expect(calls).toEqual(['ALL:0', 'ALL:1']));
  const keyword = screen.getByRole('searchbox');
  await user.type(keyword, '서울');
  await screen.findByText(/조회된 공고 204건/);
  expect(screen.getByText(/'서울' 지역에서 찾았습니다/)).toBeInTheDocument();
  await user.type(keyword, '시');
  expect(screen.getByText('창동 리버뷰')).toBeInTheDocument();
  expect(calls).toEqual(['ALL:0', 'ALL:1', 'SEOUL:0']);
  await user.clear(keyword);
  await screen.findByText(/조회된 공고 1,163건/);
  expect(calls.at(-1)).toBe('ALL:0');
});

it('목록 조회가 실패한 뒤에도 지역을 검색하면 그 지역의 첫 쪽을 조회한다', async () => {
  const calls = recordListRequests((call) =>
    call === 'ALL:1' ? HttpResponse.json({ code: 'X' }, { status: 502 }) : undefined,
  );
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 1,163건/);
  await user.click(screen.getByRole('button', { name: '다음' }));
  await screen.findByRole('button', { name: '목록 다시 조회' });
  await user.type(screen.getByRole('searchbox'), '서울');
  await screen.findByText(/조회된 공고 204건/);
  expect(calls).toEqual(['ALL:0', 'ALL:1', 'SEOUL:0']);
});

it('요청 제한 중에는 지역을 바꿔도 자동으로 조회하지 않고, 다시 조회하면 첫 쪽부터 찾는다', async () => {
  const calls = recordListRequests((call) =>
    call === 'ALL:1' ? HttpResponse.json({ code: 'RATE_LIMITED' }, { status: 429 }) : undefined,
  );
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 1,163건/);
  await user.click(screen.getByRole('button', { name: '다음' }));
  const retry = await screen.findByRole('button', { name: '목록 다시 조회' });
  await user.type(screen.getByRole('searchbox'), '서울');
  expect(calls).toEqual(['ALL:0', 'ALL:1']);
  await user.click(retry);
  await screen.findByText(/조회된 공고 204건/);
  expect(calls).toEqual(['ALL:0', 'ALL:1', 'SEOUL:0']);
});

it('공고명이 이 페이지에 없으면 실제로 할 수 있는 방법만 알린다', async () => {
  recordListRequests();
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 1,163건/);
  await user.type(screen.getByRole('searchbox'), '없는공고이름');
  const empty = await screen.findByText(/이 페이지에는 검색 조건에 맞는 공고가 없습니다/);
  expect(empty).toHaveTextContent('다른 페이지');
  expect(within(empty).getByRole('link', { name: '내 조건을 입력' })).toHaveAttribute(
    'href',
    '/profile',
  );
});

it('답변을 열지 않는 환경의 빈 결과에는 내 조건 입력을 권하지 않는다', async () => {
  document.documentElement.dataset.draft = 'off';
  recordListRequests();
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 1,163건/);
  await user.type(screen.getByRole('searchbox'), '없는공고이름');
  const empty = await screen.findByText(/이 페이지에는 검색 조건에 맞는 공고가 없습니다/);
  expect(empty).toHaveTextContent('다른 페이지');
  expect(within(empty).queryByRole('link')).toBeNull();
});

it.each([
  [0, '조회된 공고가 없습니다.'],
  [1, '검색 조건에 맞는 공고가 없습니다.'],
])('다른 페이지가 없으면(전체 %i건) 페이지 이동을 권하지 않는다', async (total, text) => {
  server.use(
    http.get('/api/v1/announcements', () =>
      HttpResponse.json({
        items: total
          ? [{ id: '1', title: '가', region: 'SEOUL', supplyTypes: [], noticeDate: null }]
          : [],
        page: 0,
        size: 20,
        totalElements: total,
      }),
    ),
  );
  const { user } = open('/explore');
  await screen.findByText(/조회된 공고 \d건/);
  await user.type(screen.getByRole('searchbox'), '없는공고이름');
  expect(await screen.findByText(text)).toBeInTheDocument();
});

const tomorrow = () => {
  const date = new Date(`${todayInSeoul()}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + 1);
  return date.toISOString().slice(0, 10).split('-') as [string, string, string];
};
async function typeDate(
  user: ReturnType<typeof userEvent.setup>,
  label: string,
  parts: readonly string[],
) {
  for (const [index, unit] of ['년', '월', '일'].entries()) {
    const input = screen.getByLabelText(`${label} ${unit}`);
    await user.clear(input);
    await user.type(input, parts[index]!);
  }
}
const pastOnly = '오늘이나 그 이전 날짜를 입력해 주세요.';

it('지난 날짜를 묻는 세 질문에 내일을 넣으면 다음으로 넘어가지 않고, 오늘은 받는다', async () => {
  const { user } = open('/profile');
  await ready();
  const next = () => user.click(screen.getByRole('button', { name: '계속' }));
  const rejectsTomorrow = async (label: string) => {
    await typeDate(user, label, tomorrow());
    const year = screen.getByLabelText<HTMLInputElement>(`${label} 년`);
    expect(year.validationMessage).toBe(pastOnly);
    await next();
    expect(screen.getByLabelText(`${label} 년`)).toBeInTheDocument();
    await typeDate(user, label, todayInSeoul().split('-'));
    expect(year.validationMessage).toBe('');
    await next();
    expect(screen.queryByLabelText(`${label} 년`)).toBeNull();
  };
  await rejectsTomorrow('생년월일');
  await user.click(screen.getByRole('radio', { name: '경기도' }));
  await next();
  await rejectsTomorrow('현재 시도 계속 거주 시작일');
  while (!screen.queryByLabelText(/통장 가입일.* 년$/)) await next();
  await rejectsTomorrow('청약통장 가입일 (가입기간 산정 시작일)');
});

it('마지막 질문에서 미래 날짜 답변을 복원하면 저장하지 않고 그 질문으로 돌아간다', async () => {
  const { user } = open('/profile');
  await fillAnswers(user);
  await fetch('/api/v1/guest/draft', {
    method: 'POST',
    body: JSON.stringify({ birthDate: '2099-05-20' }),
  });
  await user.click(screen.getByRole('button', { name: '저장 답변 복원' }));
  await screen.findByText(/복원했습니다/);
  requests.length = 0;
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  expect(await screen.findByLabelText('생년월일 년')).toHaveValue('2099');
  expect(screen.getByText(`생년월일: ${pastOnly}`)).toBeInTheDocument();
  expect([sent('PUT'), sent('POST')]).toEqual([0, 0]);
  await typeDate(user, '생년월일', ['1999', '05', '20']);
  await user.click(screen.getByRole('button', { name: '계속' }));
  expect(screen.queryByText(`생년월일: ${pastOnly}`)).toBeNull();
});

it.each([
  [400, 'BAD_REQUEST'],
  [404, 'ANNOUNCEMENT_NOT_FOUND'],
])('없는 공고 번호(%s)는 다시 시도하라고 하지 않는다', async (status, code) => {
  failWith('/api/v1/announcements/0', status, code);
  open('/notice/0');
  expect(await screen.findByRole('alert')).toHaveTextContent(
    '해당 번호의 공고를 찾을 수 없습니다.',
  );
});

it('화면을 옮기면 본문으로 초점을 옮기고 현재 메뉴를 표시한다', async () => {
  const { user, router } = open('/');
  expect(document.body).toHaveFocus();
  const menu = screen.getByRole('navigation', { name: '주 메뉴' });
  await user.click(within(menu).getByRole('link', { name: '청약 캘린더' }));
  await screen.findByRole('heading', { level: 1, name: '청약 일정' });
  expect(router.state.location.pathname).toBe('/calendar');
  expect(screen.getByRole('main')).toHaveFocus();
  expect(within(menu).getByRole('link', { name: '청약 캘린더' })).toHaveAttribute(
    'aria-current',
    'page',
  );
});

it('예전 해시 주소와 없는 주소를 처리한다', async () => {
  const { router } = open('/#notice/1024');
  await waitFor(() => expect(router.state.location.pathname).toBe('/notice/1024'));
  await router.navigate('/nope');
  await screen.findByRole('heading', { level: 1, name: '페이지를 찾을 수 없습니다' });
});

it('답변을 입력해 저장하고, 고치면 수정으로 보낸다', async () => {
  const { user, router } = open('/profile');
  await ready();
  await user.type(screen.getByLabelText('생년월일 년'), '1999');
  await user.type(screen.getByLabelText('생년월일 월'), '04');
  await user.type(screen.getByLabelText('생년월일 일'), '20');
  const next = () => user.click(screen.getByRole('button', { name: '계속' }));
  await next();
  await user.click(screen.getByRole('radio', { name: '경기도' }));
  await user.click(screen.getByRole('button', { name: /뒤로/ }));
  expect(screen.getByLabelText('생년월일 년')).toHaveValue('1999');
  for (let step = 0; step < 6; step += 1) await next();
  await user.type(screen.getByLabelText(/예치금/), '300');
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect(requests).toContain('POST /api/v1/guest/draft');

  await router.navigate('/profile/restore');
  await screen.findByText(/복원했습니다/);
  expect(screen.getByLabelText('생년월일 일')).toHaveValue('20');
  for (let step = 0; step < 6; step += 1) await next();
  expect(screen.getByLabelText(/예치금/)).toHaveValue(300);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(requests).toContain('PUT /api/v1/guest/draft'));
});

/** 생년월일만 채우고 마지막 질문으로 갑니다. */
async function fillAnswers(user: ReturnType<typeof userEvent.setup>) {
  await ready();
  await user.type(screen.getByLabelText('생년월일 년'), '1999');
  await user.type(screen.getByLabelText('생년월일 월'), '04');
  await user.type(screen.getByLabelText('생년월일 일'), '20');
  while (!screen.queryByRole('button', { name: '임시 저장' })) {
    await user.click(screen.getByRole('button', { name: '계속' }));
  }
}
const sent = (method: string) =>
  requests.filter((request) => request === `${method} /api/v1/guest/draft`).length;

it('저장을 연달아 눌러도 한 번만 보낸다', async () => {
  const { user, router } = open('/profile');
  await fillAnswers(user);
  const form = screen.getByRole('button', { name: '임시 저장' }).closest('form')!;
  fireEvent.submit(form);
  fireEvent.submit(form);
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect(sent('POST')).toBe(1);
});

it('고치는 사이 저장한 답변이 사라졌으면 다음에는 새로 저장한다', async () => {
  await fetch('/api/v1/guest/draft', { method: 'POST', body: '{}' });
  const { user, router } = open('/profile/restore');
  await screen.findByText(/복원했습니다/);
  await fillAnswers(user);
  await fetch('/api/v1/guest/draft', { method: 'DELETE' });
  requests.length = 0;
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText(/답변이 삭제됐습니다/);
  expect([sent('PUT'), sent('POST')]).toEqual([1, 0]);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/explore'));
  expect([sent('PUT'), sent('POST')]).toEqual([1, 1]);
});

it('검증 패널을 연 동안에는 답변을 저장하거나 삭제하지 않는다', async () => {
  const ignore = () => {};
  connectInspection({ select: ignore, result: ignore, context: ignore, isOpen: () => true });
  const { user } = open('/profile');
  await fillAnswers(user);
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText(/저장 기능은 서비스 모드에 있습니다/);
  await user.click(screen.getByRole('button', { name: '저장 답변 삭제' }));
  await screen.findByText(/삭제 기능은 서비스 모드에 있습니다/);
  expect([sent('POST'), sent('DELETE')]).toEqual([0, 0]);
});

it('빈 답변은 서버로 보내지 않는다', async () => {
  const { user } = open('/profile');
  await ready();
  for (let step = 0; step < 5; step += 1) {
    await user.click(screen.getByRole('button', { name: '계속' }));
  }
  await user.click(screen.getByRole('button', { name: '임시 저장' }));
  await screen.findByText('항목을 하나 이상 입력해 주세요.');
  expect(requests).not.toContain('POST /api/v1/guest/draft');
});

it('답변 없이 분석하면 입력을 안내하고, 선택을 바꾸면 이전 결과를 지운다', async () => {
  const { user } = open('/analysis/1024/2050/3101');
  await screen.findByText('저장한 답변이 없거나 만료됐습니다.');
  await fetch('/api/v1/guest/draft', { method: 'POST', body: '{}' });
  await user.click(screen.getByRole('button', { name: '자격 분석하기' }));
  await screen.findByText('추가 확인 필요');
  await user.selectOptions(screen.getByLabelText('주택형'), '');
  expect(screen.queryByText('추가 확인 필요')).toBeNull();
});

it('답변을 열지 않는 환경에서는 개인 API를 부르지 않는다', async () => {
  document.documentElement.dataset.draft = 'off';
  const { router } = open('/analysis/1024/2050/3101');
  await screen.findByText('이 환경에서는 자격 분석을 사용할 수 없습니다.');
  await router.navigate('/profile');
  await screen.findByText(/저장하거나 복원할 수 없습니다/);
  await router.navigate('/explore');
  await screen.findByText(/조회된 공고/);
  expect(requests.filter((request) => /guest|eligibility/.test(request))).toEqual([]);
});

it('자격 분석 공고 번호 조회는 앞뒤 공백을 허용하고 다듬어 이동한다', async () => {
  const { user, router } = open('/analysis');
  const input = await screen.findByLabelText('공고 번호');
  await user.type(input, ' 1024 ');
  await user.click(screen.getByRole('button', { name: '공고 불러오기' }));
  await waitFor(() => expect(router.state.location.pathname).toBe('/analysis/1024'));
});

it('공급 유형이 없는 공고는 분석 링크 대신 안내를 보여주고 빈 문단을 남기지 않는다', async () => {
  server.use(
    http.get('/api/v1/announcements/1164', () =>
      HttpResponse.json({
        id: '1164',
        title: '안산신길2 A-1블록 신혼희망타운',
        region: 'GYEONGGI',
        noticeDate: '2026-12-30',
        officialUrl: 'https://www.applyhome.co.kr/',
        sourceStatus: 'ACTIVE',
        supplyTypes: [],
        supplies: [],
        schedules: [],
        complexes: [
          {
            id: '1164',
            name: '안산신길2 A-1블록',
            housingModels: [
              {
                id: '5001',
                name: '055.0000A',
                exclusiveAreaM2: 55,
                topPriceWon: 459140000,
                supplyQuantities: [],
              },
            ],
          },
        ],
        unassignedHousingModels: [],
        missingFields: [],
      }),
    ),
  );
  const { router } = open('/notice/1164');
  await screen.findByRole('heading', { level: 1, name: '안산신길2 A-1블록 신혼희망타운' });
  expect(screen.queryByRole('link', { name: '내 자격 분석하기' })).toBeNull();
  expect(screen.queryByRole('link', { name: '자격 분석 화면 열기' })).toBeNull();
  expect(screen.getByText(/확인된 공급 유형이 없어 자격 분석을 할 수 없습니다/)).toBeVisible();
  expect(
    [...document.querySelectorAll('main p')].filter(
      (element) => !element.textContent?.trim() && element.children.length === 0,
    ),
  ).toEqual([]);

  await router.navigate('/analysis/1164');
  await screen.findByText('확인된 공급 유형이 없어 분석할 수 없습니다.');
  expect(screen.getByText('안산신길2 A-1블록 신혼희망타운')).toBeVisible();
});

it('공급 유형과 공식 링크가 모두 없는 공고는 빈 링크 문단을 남기지 않고 링크 전제 문구를 뺀다', async () => {
  server.use(
    http.get('/api/v1/announcements/1165', () =>
      HttpResponse.json({
        id: '1165',
        title: '링크 없는 무공급 공고',
        region: 'GYEONGGI',
        noticeDate: '2026-12-30',
        officialUrl: null,
        cancellationNoticeUrl: null,
        sourceStatus: 'ACTIVE',
        supplyTypes: [],
        supplies: [],
        schedules: [],
        complexes: [],
        unassignedHousingModels: [],
        missingFields: [],
      }),
    ),
  );
  open('/notice/1165');
  await screen.findByRole('heading', { level: 1, name: '링크 없는 무공급 공고' });
  expect(document.querySelector('p.links')).toBeNull();
  expect(
    [...document.querySelectorAll('main p')].filter(
      (element) => !element.textContent?.trim() && element.children.length === 0,
    ),
  ).toEqual([]);
  expect(screen.getByText('확인된 공급 유형이 없어 자격 분석을 할 수 없습니다.')).toBeVisible();
  expect(screen.queryByText(/공식 공고문/)).toBeNull();
});
