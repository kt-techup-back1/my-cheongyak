import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import type { Plugin } from 'vite';

const CSP =
  "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
// 지도 SDK는 페이지 프로토콜에 맞춰 호스트를 고르므로, 로컬 HTTP에서는 HTTP 호스트도 허용합니다.
const MAP_CSP =
  `${CSP}; script-src 'self' https://oapi.map.naver.com https://ssl.pstatic.net https://nrbe.pstatic.net https://map.pstatic.net` +
  ' http://oapi.map.naver.com http://nrbe.map.naver.net http://nrb.map.naver.net' +
  "; img-src 'self' data: blob: https://*.map.naver.com https://*.pstatic.net http://static.naver.net http://*.map.naver.net" +
  "; connect-src 'self' https://*.map.naver.com https://*.pstatic.net https://maps.apigw.ntruss.com; style-src 'self' 'unsafe-inline'";

export interface ServerPageOptions {
  inspection: boolean;
  draft: boolean;
  email: boolean;
  signIn: boolean;
  unborn: boolean;
  family: boolean;
  mapClientId: string;
}

/**
 * 개발·미리보기 서버에서 Spring Boot의 FrontendController가 하는 일(실행 환경 속성 치환, 화면 주소의
 * index.html 전달, 보안 헤더)을 재현합니다. 빌드 결과물에는 영향을 주지 않습니다.
 */
export function serverPage({
  inspection,
  draft,
  email,
  signIn,
  unborn,
  family,
  mapClientId,
}: ServerPageOptions): Plugin {
  if (mapClientId && !/^[A-Za-z0-9_-]{1,100}$/.test(mapClientId)) {
    throw new Error('NAVER_MAPS_WEB_CLIENT_ID 형식을 확인하세요.');
  }
  const render = (html: string) =>
    html
      .replace('data-inspection="off"', `data-inspection="${inspection ? 'on' : 'off'}"`)
      .replace('data-draft="on"', `data-draft="${draft ? 'on' : 'off'}"`)
      .replace('data-email="off"', `data-email="${email ? 'on' : 'off'}"`)
      .replace('data-sign-in="off"', `data-sign-in="${signIn ? 'on' : 'off'}"`)
      .replace('data-unborn="off"', `data-unborn="${unborn ? 'on' : 'off'}"`)
      .replace('data-family="off"', `data-family="${family ? 'on' : 'off'}"`)
      .replace('data-naver-map-client-id=""', `data-naver-map-client-id="${mapClientId}"`);

  return {
    name: 'my-cheongyak-server-page',
    transformIndexHtml(html, context) {
      return context.server ? render(html) : html;
    },
    configurePreviewServer(server) {
      const page = resolve(server.config.root, server.config.build.outDir, 'index.html');
      server.middlewares.use((request, response, next) => {
        const path = new URL(request.url ?? '/', 'http://localhost').pathname;
        const screen =
          request.method === 'GET' && !path.startsWith('/api/') && !/\.\w+$/.test(path);
        if (!screen) {
          next();
          return;
        }
        readFile(page, 'utf8').then((html) => {
          response.setHeader('Content-Type', 'text/html; charset=utf-8');
          response.setHeader('Cache-Control', 'no-store');
          response.setHeader('X-Content-Type-Options', 'nosniff');
          response.setHeader('Content-Security-Policy', mapClientId ? MAP_CSP : CSP);
          response.setHeader(
            'Referrer-Policy',
            mapClientId ? 'strict-origin-when-cross-origin' : 'no-referrer',
          );
          response.end(render(html));
        }, next);
      });
    },
  };
}
