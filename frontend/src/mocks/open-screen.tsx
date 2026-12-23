import { act, render } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createRef, useImperativeHandle, type Ref } from 'react';
import { createMemoryRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { Layout } from '../app/Layout';
import { AppProviders } from '../app/providers';
import { pageRoutes } from '../app/routes';
import { useAuth } from '../shared/auth/AuthProvider';

type Auth = ReturnType<typeof useAuth>;
const auth = createRef<Auth>();
function AuthProbe({ ref }: { ref: Ref<Auth> }) {
  const current = useAuth();
  useImperativeHandle(ref, () => current, [current]);
  return null;
}
/** 다음 테스트에 로그인 상태가 이어지지 않게 합니다. */
export const signOutScreen = () => act(() => auth.current?.signOut());

/** 회원으로 화면을 열 때 씁니다. 화면을 그리기 전에 로그인해 비회원 요청이 섞이지 않게 합니다. */
export function signInScreen() {
  const { unmount } = render(
    <AppProviders>
      <AuthProbe ref={auth} />
    </AppProviders>,
  );
  act(() =>
    auth.current?.signIn({
      accessToken: 'mock-access',
      tokenType: 'Bearer',
      expiresInSeconds: 900,
    }),
  );
  unmount();
}

/** 화면 테스트에서 주소를 열어 실제 화면 구성 그대로 그립니다. */
export function openScreen(address: string) {
  const router = createMemoryRouter([{ element: <Layout />, children: pageRoutes }], {
    initialEntries: [address],
  });
  render(
    <AppProviders>
      <AuthProbe ref={auth} />
      <RouterProvider router={router} />
    </AppProviders>,
  );
  return { router, user: userEvent.setup() };
}
