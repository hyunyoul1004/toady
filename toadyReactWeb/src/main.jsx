/**
 * @file main.jsx
 * @description Vite 애플리케이션 진입점 (React 18 createRoot)
 * index.html의 <div id="root">에 App을 그린다. 카카오 지도 SDK 스크립트도 여기서 미리 붙여 둔다.
 */
import React from 'react';
import ReactDOM from 'react-dom/client';
import App from './App';
// 설치 창 이벤트는 페이지를 연 직후 한 번만 오므로 화면보다 먼저 받아 둔다.
import './features/install/installStore';
import { loadKakaoMaps } from './config/loadKakaoMaps';

const rootElement = document.getElementById('root');

// 배포 직후 열려 있던 탭이 지워진 이전 화면 파일을 받으려 하면 한 번만 새로고침해 새 파일 목록을 받는다(무한 새로고침 방지).
window.addEventListener('vite:preloadError', event => {
  try {
    const last = Number(sessionStorage.getItem('toady.preloadReload') || 0);
    if (Date.now() - last < 60000) return;
    sessionStorage.setItem('toady.preloadReload', String(Date.now()));
    event.preventDefault();
    window.location.reload();
  } catch {
    /* 저장소를 못 쓰면 화면의 새로고침 버튼으로 안내한다 */
  }
});

if (rootElement) {
  loadKakaoMaps();

  ReactDOM.createRoot(rootElement).render(<App />);
}
