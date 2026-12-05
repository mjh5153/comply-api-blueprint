import { expect, test } from '@playwright/test';
import { installFakes, signIn, watchCspViolations } from './fakes';

test('RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const fakes = await installFakes(page);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();
  await expect(page.getByText('Signed in as operator-1.')).toBeVisible();
  expect(fakes.apiAuthorizations).toEqual([expect.stringMatching(/^Bearer [\w-]+\.[\w-]+\.unsigned$/)]);
  expect(violations).toEqual([]);

  const storage = await page.evaluate(async () => ({
    local: window.localStorage.length,
    session: window.sessionStorage.length,
    databases: (await indexedDB.databases()).map((database) => database.name),
  }));
  expect(storage.local).toBe(0);
  expect(storage.session).toBe(0);
  expect(storage.databases).not.toContain('firebaseLocalStorageDb');
});

test('RGWWEB02 a reload ends the session', async ({ page }) => {
  await installFakes(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();

  await page.reload();

  await expect(page).toHaveURL(/\/sign-in\?returnUrl=%2F$/);
});

test('RGWWEB02 a 401 refreshes the token once and retries', async ({ page }) => {
  const fakes = await installFakes(page, [401, 200]);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();
  expect(fakes.refreshCount()).toBe(1);
  expect(fakes.apiAuthorizations).toHaveLength(2);
  expect(fakes.apiAuthorizations[0]).not.toBe(fakes.apiAuthorizations[1]);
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
