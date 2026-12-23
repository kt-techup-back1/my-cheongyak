import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import '../shared/styles/style.css';
import '../shared/styles/layout.css';

const container = document.getElementById('root');
if (!container) throw new Error('#root 요소가 없습니다.');
createRoot(container).render(
  <StrictMode>
    <main id="main">
      <h1>마이청약</h1>
      <p>화면을 옮기고 있습니다.</p>
    </main>
  </StrictMode>,
);
