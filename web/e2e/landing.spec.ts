import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { API, installFakes, watchCspViolations } from './fakes';

const REPO = 'https://github.com/mjh5153/comply-api-blueprint/';

test('RGWWEB02 a visitor sees the landing page at / without signing in, with no CSP violations', async ({ page }) => {
  const violations = await watchCspViolations(page);
  await installFakes(page);
  await page.goto('/');

  await expect(page).toHaveURL(/\/$/);
  await expect(page).toHaveTitle('Comply · Rule governance for compliance teams');
  await expect(page.getByRole('heading', { level: 1, name: 'Comply' })).toBeVisible();
  await expect(page.getByRole('img', { name: /^Architecture:/ })).toBeVisible();
  const outbound = await page.locator('a[href^="http"]').evaluateAll((links) =>
    links.map((link) => (link as HTMLAnchorElement).href),
  );
  expect(outbound).toHaveLength(4);
  for (const href of outbound) {
    expect(href.startsWith(REPO), href).toBe(true);
  }

  await page.getByRole('link', { name: 'Sign in to the workbench' }).click();
  await expect(page).toHaveURL(/\/sign-in$/);
  expect(violations).toEqual([]);
});

test('RGWWEB02 signing in from the landing page opens the drafts list', async ({ page }) => {
  await installFakes(page);
  await page.goto('/');
  await page.getByRole('link', { name: 'Sign in to the workbench' }).click();
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();

  await expect(page).toHaveURL(/\/drafts$/);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
});

test('RGWWEB03 the architecture diagram is served from the site itself with the security headers', async ({
  request,
}) => {
  const response = await request.get('/landing/architecture.svg');
  expect(response.status()).toBe(200);
  expect(response.headers()['content-type']).toContain('image/svg+xml');
  expect(response.headers()['content-security-policy']).toContain("default-src 'self'");
  const svg = await response.text();
  expect(svg).not.toMatch(/\sstyle=|<style/);
});

test('RGWWEB03 the page carries link-preview tags and every landing image is served', async ({ request }) => {
  const html = await (await request.get('/')).text();
  const tags: Record<string, string> = {
    'og:type': 'website',
    'og:title': 'Comply · Rule governance for compliance teams',
    'og:url': 'https://comply.investcross.com/',
    'og:image': 'https://comply.investcross.com/og.png',
    'twitter:card': 'summary_large_image',
  };
  for (const [name, content] of Object.entries(tags)) {
    const attribute = name.startsWith('og:') ? 'property' : 'name';
    expect(html, name).toContain(`<meta ${attribute}="${name}" content="${content}">`);
  }
  expect(html).toMatch(/<meta property="og:description" content="[^"]{40,}">/);
  for (const path of ['/og.png', '/landing/drafts.png', '/landing/proposals.png', '/landing/review.png']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(200);
    expect(response.headers()['content-type'], path).toBe('image/png');
  }
});

test('RGWUX05 the landing page has no axe violations', async ({ page }) => {
  await installFakes(page);
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: 'Comply' })).toBeVisible();
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(results.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)).toEqual([]);
});

test('RGWWEB02 the landing page calls neither the API nor the identity provider', async ({ page }) => {
  const requested: string[] = [];
  page.on('request', (request) => requested.push(request.url()));
  await installFakes(page);
  await page.goto('/');
  await expect(page.getByRole('heading', { level: 1, name: 'Comply' })).toBeVisible();
  await page.waitForLoadState('networkidle');

  expect(requested.length).toBeGreaterThan(0);
  for (const url of requested) {
    expect(url.startsWith(API), url).toBe(false);
    expect(url.includes('identitytoolkit.googleapis.com'), url).toBe(false);
    expect(url.includes('securetoken.googleapis.com'), url).toBe(false);
  }
});
