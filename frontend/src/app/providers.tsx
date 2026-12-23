import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { NoticeSearchProvider } from '../features/explore/search';
import { AuthProvider } from '../shared/auth/AuthProvider';

/**
 * 화면을 열 때마다 서버에 다시 묻고, 화면을 떠나면 응답을 버립니다. 비회원 답변·자격 분석이 메모리에
 * 남지 않고 오래된 공고를 보여주지 않습니다. 실패는 숨기지 않으므로 자동 재시도도 하지 않고,
 * 오프라인이어도 연결을 기다리며 멈추지 않고 바로 요청해 실패를 알립니다(networkMode).
 */
export const createQueryClient = () =>
  new QueryClient({
    defaultOptions: {
      queries: {
        networkMode: 'always',
        retry: false,
        gcTime: 0,
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
      },
    },
  });

export function AppProviders({ children }: { children: ReactNode }) {
  const [queryClient] = useState(createQueryClient);
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <NoticeSearchProvider>{children}</NoticeSearchProvider>
      </AuthProvider>
    </QueryClientProvider>
  );
}
