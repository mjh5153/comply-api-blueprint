import { expect, test } from '@playwright/test';
import { installFakes, watchCspViolations } from './fakes';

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
