import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter } from 'react-router';
import { RouterProvider } from 'react-router/dom';
import { isInspectionEnabled } from '../shared/config/runtime';
import '../shared/styles/style.css';
import '../shared/styles/layout.css';
import { Layout } from './Layout';
import { fromLegacyAddress } from './legacy-address';
import { AppProviders } from './providers';
import { ErrorPage } from '../pages/ErrorPage';
import { pageRoutes } from './routes';

/** Mock은 `npm run dev:mock`에서만 켭니다. 운영 빌드에서는 이 분기와 src/mocks가 함께 사라집니다. */
async function startMock() {
  if (!import.meta.env.DEV || import.meta.env.MODE !== 'mock') return undefined;
  const { startMockWorker, MockNotice } = await import('../mocks');
  await startMockWorker();
  return <MockNotice />;
}

/** 검증 패널은 서버가 허용한 환경에서만 내려받습니다. 첫 요청부터 기록하도록 화면보다 먼저 켭니다. */
async function startInspectionPanel() {
  if (!isInspectionEnabled()) return {};
  const { startInspection, InspectionPanel, InspectionToggle } =
    await import('../features/inspection');
  startInspection();
  return { tools: <InspectionToggle />, aside: <InspectionPanel /> };
}

const container = document.getElementById('root');
if (!container) throw new Error('#root 요소가 없습니다.');
const [notice, inspection] = await Promise.all([startMock(), startInspectionPanel()]);

// 예전 주소로 처음 열었을 때를 화면 이동으로 세지 않도록 라우터보다 먼저 바꿉니다.
const moved = fromLegacyAddress(window.location);
if (moved !== null) window.history.replaceState(null, '', moved);

const router = createBrowserRouter([
  {
    element: <Layout notice={notice} {...inspection} />,
    errorElement: (
      <main id="main">
        <ErrorPage />
      </main>
    ),
    children: pageRoutes,
  },
]);
createRoot(container).render(
  <StrictMode>
    <AppProviders>
      <RouterProvider router={router} />
    </AppProviders>
  </StrictMode>,
);
