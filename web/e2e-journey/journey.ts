import AxeBuilder from '@axe-core/playwright';
import { type Browser, expect, type Locator, type Page } from '@playwright/test';
import { installIdentityFakes, signIn } from '../e2e/fakes';

/** The API ReviewJourneyServer runs (platform/comply-api test sources); the web image is told this origin. */
export const API_ORIGIN = 'http://localhost:8092';
/** Node calls 127.0.0.1 directly: the servers bind only there, and Node may resolve localhost to ::1 first. */
const API = 'http://127.0.0.1:8092';
const SEEDS = 'http://127.0.0.1:8093';
/** The operator tenant ApiTestDatabase seeds; the API's test profile accepts test:<tenant>:<subject>:<roles>. */
const OPERATOR_TENANT = '0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a';

export interface Operator {
  readonly subject: string;
  readonly roles: readonly string[];
}

export const REVIEWER: Operator = { subject: 'reviewer-1', roles: ['CATALOG_REVIEWER', 'CATALOG_PUBLISHER'] };
export const SECOND_REVIEWER: Operator = { subject: 'reviewer-2', roles: ['CATALOG_REVIEWER'] };
export const PUBLISHER: Operator = { subject: 'publisher-1', roles: ['CATALOG_PUBLISHER'] };

function bearer(operator: Operator): string {
  return `Bearer test:${OPERATOR_TENANT}:${operator.subject}:${operator.roles.join(',')}`;
}

export interface Seeded {
  readonly draftId: string;
  readonly proposalId: string;
}

/** A fresh NIST draft with one AI proposal awaiting review, staged by the API's own run with a scripted model. */
export async function seedDraft(): Promise<Seeded> {
  const response = await fetch(`${SEEDS}/drafts`, { method: 'POST' });
  expect(response.status).toBe(200);
  return (await response.json()) as Seeded;
}

/** What another operator does meanwhile, sent straight to the API. Returns the status and the problem code, if any. */
export async function command(
  operator: Operator,
  path: string,
  body?: object,
): Promise<{ status: number; code: string | undefined }> {
  const response = await fetch(`${API}/v1/admin/catalog-drafts/${path}`, {
    method: 'POST',
    headers: { Authorization: bearer(operator), 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const json = (await response.json()) as { code?: string };
  return { status: response.status, code: json.code };
}

/** The origin the web image is served from; the API's COMPLY_WEB_ORIGINS allows it. */
export const WEB_ORIGIN = 'http://localhost:8082';

/** The CORS preflight a browser would send for a publish command, sent straight to the API from this origin. */
export async function preflight(draftId: string, origin: string): Promise<Response> {
  return fetch(`${API}/v1/admin/catalog-drafts/${draftId}/publish`, {
    method: 'OPTIONS',
    headers: {
      Origin: origin,
      'Access-Control-Request-Method': 'POST',
      'Access-Control-Request-Headers': 'authorization,content-type',
    },
  });
}

/**
 * Opens a fresh browser context signed in as this operator at path. Google sign-in is mocked; every API call goes to
 * the real API with the operator's test bearer in place of the mocked Firebase token. Because the page has routes,
 * Playwright answers the browser's CORS preflights itself; the browser's actual requests still check the API's
 * Access-Control-Allow-Origin, and the preflight is tested directly in the spec's preflight test (see preflight).
 */
export async function openAs(browser: Browser, operator: Operator, path: string): Promise<Page> {
  const context = await browser.newContext();
  const page = await context.newPage();
  await installIdentityFakes(page);
  await operatorRoute(page, operator);
  await signIn(page, path);
  return page;
}

/** Sends every API call from this page with the operator's test bearer in place of the mocked Firebase token. */
export async function operatorRoute(page: Page, operator: Operator): Promise<void> {
  await page.route(`${API_ORIGIN}/**`, (route) =>
    route.continue({ headers: { ...route.request().headers(), authorization: bearer(operator) } }),
  );
}

/** Presses Tab until target has focus: proves it is reachable by keyboard alone, in tab order, within a bound. */
export async function tabTo(page: Page, target: Locator, limit = 40): Promise<void> {
  for (let presses = 0; presses < limit; presses += 1) {
    if (await target.evaluate((element) => element === document.activeElement)) {
      return;
    }
    await page.keyboard.press('Tab');
  }
  await expect(target, `not reached within ${limit} Tab presses`).toBeFocused();
}

/** WCAG 2.0, 2.1 and 2.2 A and AA rules over the whole page, as it is now. */
export async function expectNoAxeViolations(page: Page): Promise<void> {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(results.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)).toEqual([]);
}
