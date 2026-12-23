import { expect, it, vi } from 'vitest';
import { createQueryClient } from './providers';

it('화면이 쓰지 않는 응답은 바로 버린다', async () => {
  const client = createQueryClient();
  await client.fetchQuery({ queryKey: ['guest-draft'], queryFn: () => '1999-04-20' });
  await vi.waitFor(() => expect(client.getQueryCache().getAll()).toEqual([]));
});
