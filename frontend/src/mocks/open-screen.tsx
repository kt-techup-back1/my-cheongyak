import { act, cleanup, render } from '@testing-library/react';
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
/** 화면 없이 로그인 상태만 바꿉니다. */
function withAuth(change: (current: Auth) => void) {
  const { unmount } = render(
    <AppProviders>
      <AuthProbe ref={auth} />
    </AppProviders>,
  );
  act(() => {
    if (auth.current) change(auth.current);
  });
  unmount();
}

/**
 * 다음 테스트에 로그인 상태가 이어지지 않게 합니다. 화면을 먼저 내리지 않으면 떠 있던 화면이 회원 정보를
 * 다시 조회하고, 그 재발급이 다음 테스트의 로그인에 걸려 로그인 상태를 되살립니다.
 */
export function signOutScreen() {
  cleanup();
  endMemberSession();
}

/** 떠 있는 화면은 그대로 두고 로그인만 끝냅니다. */
export const endMemberSession = () => withAuth((current) => current.signOut());

/** 회원으로 화면을 열 때 씁니다. 화면을 그리기 전에 로그인해 비회원 요청이 섞이지 않게 합니다. */
export const signInScreen = (accessToken = 'mock-access') =>
  withAuth((current) =>
    current.signIn({ accessToken, tokenType: 'Bearer', expiresInSeconds: 900 }),
  );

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
