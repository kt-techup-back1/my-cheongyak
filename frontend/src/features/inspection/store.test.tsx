import { act, renderHook } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { observeRequests, request } from '../../shared/api/client';
import { connectInspection, inspection } from '../../shared/inspection/port';
import { startInspection, useInspectionState } from './store';

afterEach(() => {
  act(() => inspection.context([]));
  connectInspection(undefined);
  observeRequests(undefined);
  vi.unstubAllGlobals();
});

it('화면이 등록되기 전에 보낸 요청을 고른다', async () => {
  vi.stubGlobal('fetch', () => Promise.resolve(Response.json({ items: [] })));
  startInspection();
  const { result } = renderHook(() => useInspectionState());
  await act(async () => {
    const sent = request('list');
    inspection.context(['detail', 'list', 'map']);
    await sent;
  });
  expect(result.current.selected).toBe('list');

  // 화면을 떠난 뒤에는 지난 요청을 고르지 않습니다.
  act(() => {
    inspection.context([]);
    inspection.context(['detail', 'list']);
  });
  expect(result.current.selected).toBe('detail');
});

it('화면에 딸려 나가는 조회는 보던 항목을 바꾸지 않고 기록만 남긴다', async () => {
  vi.stubGlobal('fetch', () => Promise.resolve(Response.json({ items: [] })));
  startInspection();
  const { result } = renderHook(() => useInspectionState());
  await act(async () => {
    inspection.context(['detail', 'facilities']);
    await request('detail', { params: { announcementId: '1' } });
    await request('facilities', { params: { announcementId: '1', complexId: '2' } });
  });
  expect(result.current.selected).toBe('detail');
  expect(result.current.traces.facilities?.status).toBe(200);
});
