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
