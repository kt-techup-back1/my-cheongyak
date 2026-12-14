import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';

const port = Number(process.env.FRONTEND_PORT ?? 24173);
const origin = `http://localhost:${port}`;
const upstream = new URL(process.env.BACKEND_ORIGIN ?? 'http://127.0.0.1:8080');
if (!['http:', 'https:'].includes(upstream.protocol) || upstream.origin !== upstream.href.slice(0, -1)) {
  throw new Error('BACKEND_ORIGIN에는 HTTP(S) 출처만 지정하세요.');
}
const mapClientId = process.env.NAVER_MAPS_WEB_CLIENT_ID?.trim() ?? '';
if (mapClientId && !/^[A-Za-z0-9_-]{1,100}$/.test(mapClientId)) {
  throw new Error('NAVER_MAPS_WEB_CLIENT_ID 형식을 확인하세요.');
}
const baseCsp = "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
// The Maps SDK selects its tile and authentication hosts from the page protocol.
const localMapScripts = process.env.NODE_ENV === 'production' ? ''
  : ' http://oapi.map.naver.com http://nrbe.map.naver.net http://nrb.map.naver.net';
const localMapImages = process.env.NODE_ENV === 'production' ? ''
  : ' http://static.naver.net http://*.map.naver.net';
const mapScripts = 'https://oapi.map.naver.com https://ssl.pstatic.net https://nrbe.pstatic.net https://map.pstatic.net';
const mapCsp = `${baseCsp}; script-src 'self' ${mapScripts}${localMapScripts}; img-src 'self' data: blob: https://*.map.naver.com https://*.pstatic.net${localMapImages}; connect-src 'self' https://*.map.naver.com https://*.pstatic.net https://maps.apigw.ntruss.com; style-src 'self' 'unsafe-inline'`;
const inspection = process.argv.includes('--inspection') && process.env.NODE_ENV !== 'production';
const assets = new Map([
  ['/', ['layout.html', 'text/html']],
  ['/prototype-layout', ['layout.html', 'text/html']],
  ['/first-integration', ['index.html', 'text/html']],
  ['/layout.js', ['layout.js', 'text/javascript']],
  ['/naver-map.js', ['naver-map.js', 'text/javascript']],
  ['/notice-location.js', ['notice-location.js', 'text/javascript']],
  ['/layout.css', ['layout.css', 'text/css']],
  ['/layout-map.webp', ['layout-map.webp', 'image/webp']],
  ['/notice-neighborhood.webp', ['notice-neighborhood.webp', 'image/webp']],
  ['/app.js', ['app.js', 'text/javascript']],
  ['/api.js', ['api.js', 'text/javascript']],
  ['/data.js', ['data.js', 'text/javascript']],
  ['/style.css', ['style.css', 'text/css']],
  ['/mark.svg', ['mark.svg', 'image/svg+xml']]
]);
if (inspection) assets.set('/inspection.js', ['inspection.js', 'text/javascript']);

const draftPath = '/api/v1/guest/draft';
const announcementRoute = /^\/api\/v1\/announcements(?:\/\d+)?$/;
const eligibilityRoute = /^\/api\/v1\/announcements\/\d+\/supplies\/\d+\/eligibility$/;

async function proxy(req, res, url) {
  const draft = url.pathname === draftPath;
  const write = (draft && ['POST', 'PUT', 'DELETE'].includes(req.method))
    || (req.method === 'POST' && eligibilityRoute.test(url.pathname));
  const allowed = write || (req.method === 'GET' && (draft || announcementRoute.test(url.pathname)));
  if (!allowed) {
    res.writeHead(404).end();
    return;
  }
  if (write && req.headers.origin !== origin) {
    res.writeHead(403).end();
    return;
  }
  const headers = new Headers({ accept: 'application/json' });
  for (const name of ['cookie', 'origin', 'content-type']) {
    if (req.headers[name]) headers.set(name, req.headers[name]);
  }
  const target = new URL(upstream.origin);
  // 위의 허용 목록과 전체가 일치한 경로만 그대로 전달합니다.
  target.pathname = url.pathname;
  for (const [name, value] of url.searchParams) target.searchParams.append(name, value);
  const hasBody = write && req.method !== 'DELETE';
  const response = await fetch(target, {
    method: req.method,
    headers,
    body: hasBody ? req : undefined,
    duplex: hasBody ? 'half' : undefined,
    redirect: 'manual',
    signal: AbortSignal.timeout(15000)
  });
  res.setHeader('Cache-Control', 'no-store');
  const contentType = response.headers.get('content-type');
  if (contentType) res.setHeader('Content-Type', contentType);
  else if (response.status !== 204) res.setHeader('Content-Type', 'application/json');
  const cookies = response.headers.getSetCookie();
  if (cookies.length) res.setHeader('Set-Cookie', cookies);
  res.writeHead(response.status).end(Buffer.from(await response.arrayBuffer()));
}

createServer(async (req, res) => {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Content-Security-Policy', baseCsp);
  try {
    const url = new URL(req.url, origin);
    if (url.pathname.startsWith('/api/')) {
      await proxy(req, res, url);
      return;
    }
    const asset = assets.get(url.pathname);
    if (!asset || !['GET', 'HEAD'].includes(req.method)) {
      res.writeHead(404).end();
      return;
    }
    const [name, type] = asset;
    const html = type === 'text/html';
    let body = await readFile(new URL(`./public/${name}`, import.meta.url), html ? 'utf8' : undefined);
    if (html && inspection) body = body.replace('data-inspection="off"', 'data-inspection="on"');
    if (name === 'layout.html' && mapClientId) {
      body = body.replace('data-naver-map-client-id=""', `data-naver-map-client-id="${mapClientId}"`);
      res.setHeader('Content-Security-Policy', mapCsp);
      res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
    }
    const contentType = type.startsWith('text/') ? `${type}; charset=utf-8` : type;
    res.writeHead(200, { 'Content-Type': contentType }).end(req.method === 'GET' ? body : undefined);
  } catch {
    if (!res.headersSent) res.writeHead(502, { 'Content-Type': 'application/json' });
    res.end('{"code":"UPSTREAM_UNAVAILABLE"}');
  }
}).listen(port, '127.0.0.1', () => console.log(origin));
