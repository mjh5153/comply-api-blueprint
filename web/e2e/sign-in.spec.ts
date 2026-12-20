import { expect, test } from '@playwright/test';
import { fakeIdToken, installFakes, signIn, watchCspViolations } from './fakes';

test('RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const consoleText: string[] = [];
  page.on('console', (message) => consoleText.push(message.text()));
  const fakes = await installFakes(page);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.locator('mat-toolbar .who')).toHaveText('operator-1');
  await expect(page.getByText('No drafts yet.')).toBeVisible();
  const bearer = expect.stringMatching(/^Bearer [\w-]+\.[\w-]+\.unsigned$/);
  expect(fakes.meAuthorizations).toEqual([bearer]);
  expect(fakes.apiAuthorizations).toEqual([bearer, bearer]);
  expect(violations).toEqual([]);

  const storage = await page.evaluate(async () => ({
    local: window.localStorage.length,
    session: window.sessionStorage.length,
    databases: (await indexedDB.databases()).map((database) => database.name),
  }));
  expect(storage.local).toBe(0);
  expect(storage.session).toBe(0);
  expect(storage.databases).not.toContain('firebaseLocalStorageDb');
  // Only Firebase's heartbeat database may exist; it holds no token.
  console.info(`IndexedDB names seen: ${JSON.stringify(storage.databases)}`);
  for (const name of storage.databases) {
    expect(['firebase-heartbeat-database'], `unexpected IndexedDB ${name}`).toContain(name);
  }
  expect(await page.context().cookies()).toEqual([]);
  const token = fakeIdToken(0).split('.')[0]; // the shared JWT header; every fake token starts with it
  expect(token).toMatch(/^eyJ/);
  expect(page.url()).not.toContain(token);
  expect(consoleText.filter((text) => text.includes(token))).toEqual([]);
});

test('RGWWEB02 the skip link moves focus to main without leaving the page', async ({ page }) => {
  await installFakes(page);
  await page.goto('/drafts');
  await expect(page).toHaveURL(/\/sign-in/);
  const before = page.url();
  await page.getByRole('link', { name: 'Skip to content' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  expect(page.url()).toBe(before);
});

test('RGWWEB02 a reload ends the session', async ({ page }) => {
  await installFakes(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();

  await page.reload();

  await expect(page).toHaveURL(/\/sign-in\?returnUrl=%2Fdrafts$/);
});

test('RGWWEB02 a 401 refreshes the token once and retries', async ({ page }) => {
  const fakes = await installFakes(page, [401, 200]);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  expect(fakes.refreshCount()).toBe(1);
  expect(fakes.meAuthorizations).toHaveLength(2);
  expect(fakes.meAuthorizations[0]).not.toBe(fakes.meAuthorizations[1]);
});

test('RGWWEB02 a second 401 keeps the operator on sign-in', async ({ page }) => {
  const fakes = await installFakes(page, [401]);

  await signIn(page);

  await expect(page.getByRole('alert')).toHaveText('Sign-in failed. Check your email and password.');
  await expect(page).toHaveURL(/\/sign-in/);
  expect(fakes.refreshCount()).toBe(1);
});

test('RGWWEB02 a non-operator account is refused', async ({ page }) => {
  await installFakes(page, [403]);

  await signIn(page);

  await expect(page.getByRole('alert')).toHaveText('This account cannot use the operator workspace.');
});
