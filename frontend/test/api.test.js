import assert from 'node:assert/strict';
import test from 'node:test';
import { createApi } from '../public/api.js';

test('초안 요청과 응답의 개인정보가 검증 이벤트에 포함되지 않는다', async (t) => {
  const events = [];
  t.mock.method(globalThis, 'fetch', async () => Response.json({ answers: { birthDate: '1999-04-20' } }, { status: 201 }));
  const request = createApi((key, trace) => events.push({ key, trace }));
  const response = await request('save', { body: { birthDate: '1999-04-20' } });
  assert.equal(response.answers.birthDate, '1999-04-20');
  assert.equal(events.at(-1).trace.status, 201);
  assert.doesNotMatch(JSON.stringify(events), /1999-04-20/);
});

test('실제 API 오류를 예시 데이터로 대체하지 않는다', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => Response.json({ code: 'RESOURCE_NOT_FOUND' }, { status: 404 }));
  const traces = [];
  const request = createApi((key, trace) => traces.push(trace));
  await assert.rejects(request('detail', { id: '9999' }), { status: 404 });
  assert.equal(traces.at(-1).state, '실패');
  assert.equal(traces.at(-1).data.code, 'RESOURCE_NOT_FOUND');
});

test('미연동 API와 잘못된 상세 ID에는 네트워크 요청을 하지 않는다', async (t) => {
  const fetchMock = t.mock.method(globalThis, 'fetch');
  const request = createApi();
  await assert.rejects(request('calendar'));
  await assert.rejects(request('detail', { id: '../guest/draft' }));
  assert.equal(fetchMock.mock.callCount(), 0);
});

test('자격 분석은 공고·공급 번호와 선택 주택형으로 요청하고 검증 이벤트에 결과를 싣지 않는다', async (t) => {
  const calls = [];
  const events = [];
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    calls.push([options.method, path]);
    return Response.json({ priorityGroup: 'LOCAL' });
  });
  const request = createApi((key, trace) => events.push(trace));
  await request('eligibility', { id: '1024', supplyId: '2050', query: { housingModelId: '3101' } });
  await request('eligibility', { id: '1024', supplyId: '2050' });
  assert.deepEqual(calls, [
    ['POST', '/api/v1/announcements/1024/supplies/2050/eligibility?housingModelId=3101'],
    ['POST', '/api/v1/announcements/1024/supplies/2050/eligibility']
  ]);
  assert.doesNotMatch(JSON.stringify(events), /LOCAL/);
  await assert.rejects(request('eligibility', { id: '1024', supplyId: '../draft' }), /번호/);
  assert.equal(calls.length, 2);
});

test('저장한 답변 수정은 PUT으로 요청한다', async (t) => {
  let method;
  t.mock.method(globalThis, 'fetch', async (path, options) => {
    method = `${options.method} ${path}`;
    return Response.json({ answers: {} });
  });
  await createApi()('replace', { body: {} });
  assert.equal(method, 'PUT /api/v1/guest/draft');
});
