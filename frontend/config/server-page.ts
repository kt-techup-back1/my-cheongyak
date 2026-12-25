import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import type { Plugin } from 'vite';

const CSP =
  "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
// HTTP localhost에서 SDK가 만드는 카카오 리소스 URL도 HTTPS로 요청합니다.
const MAP_CSP =
  `${CSP}; upgrade-insecure-requests; script-src 'self' https://dapi.kakao.com https://*.kakaocdn.net` +
  "; img-src 'self' data: blob: https://*.kakaocdn.net" +
  "; connect-src 'self' https://dapi.kakao.com https://*.kakaocdn.net; style-src 'self' 'unsafe-inline'";

export interface ServerPageOptions {
  inspection: boolean;
  draft: boolean;
  email: boolean;
  signIn: boolean;
  unborn: boolean;
  family: boolean;
  mapKey: string;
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
  mapKey,
}: ServerPageOptions): Plugin {
  if (mapKey && !/^[A-Za-z0-9_-]{1,100}$/.test(mapKey)) {
    throw new Error('KAKAO_MAPS_JS_KEY 형식을 확인하세요.');
  }
  const render = (html: string) =>
    html
      .replace('data-inspection="off"', `data-inspection="${inspection ? 'on' : 'off'}"`)
      .replace('data-draft="on"', `data-draft="${draft ? 'on' : 'off'}"`)
      .replace('data-email="off"', `data-email="${email ? 'on' : 'off'}"`)
      .replace('data-sign-in="off"', `data-sign-in="${signIn ? 'on' : 'off'}"`)
      .replace('data-unborn="off"', `data-unborn="${unborn ? 'on' : 'off'}"`)
      .replace('data-family="off"', `data-family="${family ? 'on' : 'off'}"`)
      .replace('data-kakao-maps-js-key=""', `data-kakao-maps-js-key="${mapKey}"`);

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
          response.setHeader('Content-Security-Policy', mapKey ? MAP_CSP : CSP);
          response.setHeader(
            'Referrer-Policy',
            mapKey ? 'strict-origin-when-cross-origin' : 'no-referrer',
          );
          response.end(render(html));
        }, next);
      });
    },
  };
}
