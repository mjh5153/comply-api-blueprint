import type { Page, Route } from '@playwright/test';

export const API = 'http://localhost:9';
export const TENANT = 'operators-e2e';

/** An unsigned JWT-shaped string built at run time; Firebase only decodes it, the mocked API never checks it. */
export function fakeIdToken(generation: number): string {
  const now = Math.floor(Date.now() / 1000);
  const encode = (value: object) => Buffer.from(JSON.stringify(value)).toString('base64url');
  return [
    encode({ alg: 'none', typ: 'JWT' }),
    encode({ sub: 'operator-1', iat: now, exp: now + 3600, firebase: { tenant: TENANT }, generation }),
    'unsigned',
  ].join('.');
}

export interface Fakes {
  readonly apiAuthorizations: string[];
  readonly refreshCount: () => number;
}

/**
 * Mocks Identity Toolkit, Secure Token and the API. meStatuses lists the status /v1/me returns per call (the last
 * one repeats); a 200 returns the operator.
 */
export async function installFakes(page: Page, meStatuses: number[] = [200]): Promise<Fakes> {
  const apiAuthorizations: string[] = [];
  let refreshes = 0;
  let meCalls = 0;

  await page.route('https://identitytoolkit.googleapis.com/**', async (route: Route) => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith('/accounts:signInWithPassword')) {
      const body = route.request().postDataJSON() as { email: string; tenantId?: string };
      if (body.tenantId !== TENANT) {
        return route.fulfill({ status: 400, json: { error: { code: 400, message: 'TENANT_ID_MISMATCH' } } });
      }
      return route.fulfill({
        json: {
          kind: 'identitytoolkit#VerifyPasswordResponse',
          localId: 'operator-1',
          email: body.email,
          idToken: fakeIdToken(0),
          refreshToken: 'fake-refresh-token',
          expiresIn: '3600',
          registered: true,
        },
      });
    }
    if (url.pathname.endsWith('/accounts:lookup')) {
      return route.fulfill({
        json: { users: [{ localId: 'operator-1', email: 'operator@example.test', tenantId: TENANT, lastLoginAt: '1' }] },
      });
    }
    return route.fulfill({ status: 404, json: { error: { code: 404, message: 'NOT_MOCKED' } } });
  });

  await page.route('https://securetoken.googleapis.com/**', async (route: Route) => {
    refreshes += 1;
    return route.fulfill({
      json: {
        access_token: fakeIdToken(refreshes),
        id_token: fakeIdToken(refreshes),
        expires_in: '3600',
        token_type: 'Bearer',
        refresh_token: 'fake-refresh-token',
        user_id: 'operator-1',
      },
    });
  });

  await page.route(`${API}/**`, async (route: Route) => {
    const request = route.request();
    const cors = {
      'Access-Control-Allow-Origin': new URL(page.url() || 'http://localhost:8081').origin,
      'Access-Control-Allow-Headers': 'Authorization',
      'Access-Control-Allow-Methods': 'GET, POST',
    };
    if (request.method() === 'OPTIONS') {
      return route.fulfill({ status: 204, headers: cors });
    }
    apiAuthorizations.push(request.headers()['authorization'] ?? '');
    if (new URL(request.url()).pathname === '/v1/me') {
      const status = meStatuses[Math.min(meCalls, meStatuses.length - 1)];
      meCalls += 1;
      if (status === 200) {
        return route.fulfill({
          headers: cors,
          json: { tenantId: 'tenant-1', subjectRef: 'operator-1', roles: ['CATALOG_REVIEWER'], tenantStatus: 'ACTIVE' },
        });
      }
      return route.fulfill({
        status,
        headers: { ...cors, 'Content-Type': 'application/problem+json' },
        json: { type: 'about:blank', title: 'Refused', status },
      });
    }
    return route.fulfill({ status: 404, headers: cors, json: { type: 'about:blank', title: 'Not Found', status: 404 } });
  });

  return { apiAuthorizations, refreshCount: () => refreshes };
}

/** Records CSP violations the page reports. */
export async function watchCspViolations(page: Page): Promise<string[]> {
  const violations: string[] = [];
  await page.exposeFunction('reportCspViolation', (detail: string) => violations.push(detail));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (event) => {
      (window as unknown as { reportCspViolation(detail: string): void }).reportCspViolation(
        `${event.violatedDirective} ${event.blockedURI}`,
      );
    });
  });
  page.on('console', (message) => {
    if (message.text().includes('Content Security Policy')) {
      violations.push(message.text());
    }
  });
  return violations;
}

export async function signIn(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
}
