import { type APIResponse, expect, test } from '@playwright/test';

const CSP = new RegExp(
  "^default-src 'self'; style-src 'self' 'nonce-([0-9a-f]{32})'; connect-src 'self' http://localhost:9 " +
    "https://identitytoolkit\\.googleapis\\.com https://securetoken\\.googleapis\\.com; frame-ancestors 'none'; " +
    "base-uri 'self'; form-action 'self'; object-src 'none'$",
);

function expectSecurityHeaders(response: APIResponse): void {
  const headers = response.headers();
  expect(headers['content-security-policy']).toMatch(CSP);
  expect(headers['x-content-type-options']).toBe('nosniff');
  expect(headers['referrer-policy']).toBe('no-referrer');
  expect(headers['server']).toBe('nginx');
}

test('RGWWEB03 the app shell and app routes are no-cache with security headers', async ({ request }) => {
  for (const path of ['/', '/index.html', '/sign-in', '/drafts/123']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(200);
    expect(response.headers()['cache-control'], path).toBe('no-cache');
    expect(await response.text(), path).toContain('<app-root ');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 hashed build output is immutable and index.html has no inline script', async ({ request }) => {
  const html = await (await request.get('/')).text();
  expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/);
  expect(html).not.toMatch(/\son[a-z]+=/i);
  const assets = [...html.matchAll(/(?:src|href)="([A-Za-z0-9_-]+-[A-Z0-9]{8}\.(?:js|css))"/g)].map((m) => m[1]);
  expect(assets.length).toBeGreaterThanOrEqual(2);
  for (const asset of assets) {
    const response = await request.get(`/${asset}`);
    expect(response.status(), asset).toBe(200);
    expect(response.headers()['cache-control'], asset).toBe('public, max-age=31536000, immutable');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 lazy-loaded chunks are immutable too', async ({ request }) => {
  const html = await (await request.get('/')).text();
  const main = /src="(main-[A-Z0-9]{8}\.js)"/.exec(html)?.[1];
  expect(main).toBeDefined();
  const code = await (await request.get(`/${main}`)).text();
  const chunks = [...new Set([...code.matchAll(/chunk-[A-Za-z0-9_-]{8}\.js/g)].map((m) => m[0]))];
  expect(chunks.length).toBeGreaterThanOrEqual(4);
  for (const chunk of chunks) {
    const response = await request.get(`/${chunk}`);
    expect(response.status(), chunk).toBe(200);
    expect(response.headers()['cache-control'], chunk).toBe('public, max-age=31536000, immutable');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 config.json comes from the environment and is never cached', async ({ request }) => {
  const response = await request.get('/config.json');
  expect(response.headers()['cache-control']).toBe('no-store');
  expect(response.headers()['content-type']).toContain('application/json');
  expect(await response.json()).toEqual({
    apiOrigin: 'http://localhost:9',
    firebaseApiKey: 'fake-api-key',
    operatorTenantId: 'operators-e2e',
  });
  expectSecurityHeaders(response);
});

test('RGWWEB03 missing files are 404, not the app shell', async ({ request }) => {
  const cacheByPath: Record<string, string> = {
    '/missing-ABCDEFGH.js': 'no-store',
    '/chunk-abcdEF_h.js': 'no-store',
    '/missing.png': 'no-cache',
    '/.env': 'no-cache',
  };
  for (const [path, cacheControl] of Object.entries(cacheByPath)) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(404);
    expect(response.headers()['cache-control'], path).toBe(cacheControl);
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 nginx error pages carry the security headers', async ({ request }) => {
  const response = await request.get('/', { headers: { 'x-oversize': 'a'.repeat(16 * 1024) } });
  expect(response.status()).toBe(400);
  expectSecurityHeaders(response);
});

test('RGWWEB03 each app shell response carries a fresh style nonce that matches its CSP', async ({ request }) => {
  const nonces: string[] = [];
  for (const path of ['/', '/sign-in']) {
    const response = await request.get(path);
    const fromHeader = CSP.exec(response.headers()['content-security-policy'] ?? '')?.[1];
    const fromBody = /ngCspNonce="([0-9a-f]{32})"/i.exec(await response.text())?.[1];
    expect(fromHeader, path).toBeDefined();
    expect(fromBody, path).toBe(fromHeader);
    expect(await response.text(), path).not.toContain('COMPLY_CSP_NONCE');
    nonces.push(fromHeader as string);
  }
  expect(nonces[0]).not.toBe(nonces[1]);
});
