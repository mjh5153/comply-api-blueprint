import { readFileSync } from 'node:fs';
import { join } from 'node:path';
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

type Json = Record<string, unknown>;

const ACCEPT_REASONS = ['ENTAILED_AS_CITED', 'VERIFIED_AGAINST_SOURCE', 'MINOR_WORDING_ONLY'];

interface FakeProposal {
  proposalId: string;
  unitLocator: string;
  status: string;
  proposal: Json & { confidence: { predicate: string; citation: string } };
  findings: Json[];
  citedUnits: Json[];
  history: Json[];
  modelId: string | null;
  promptVersion: string | null;
  stagedAt: string;
}

interface FakeDraft {
  draft: Json & { draftId: string; state: string; version: number; createdAt: string };
  latestValidation: Json | null;
  history: Json[];
  proposals: FakeProposal[];
}

/** The review fixture: real normalizer units (golden files) and proposals valid against rule-proposal/1. */
function loadCatalog(): FakeDraft[] {
  const text = readFileSync(join(__dirname, 'fixtures', 'review-catalog.json'), 'utf8');
  return (JSON.parse(text) as { drafts: FakeDraft[] }).drafts;
}

export interface FakeOptions {
  /** Serve the drafts and proposals in e2e/fixtures/review-catalog.json; without it there are no drafts. */
  readonly catalog?: boolean;
  /** Roles /v1/me returns. */
  readonly roles?: string[];
  /** Another reviewer accepts this proposal just before the operator's command, which then fails with 409. */
  readonly concurrentUpdateOn?: string;
  /** The proposal endpoints answer 404 FEATURE_DISABLED. */
  readonly proposalsDisabled?: boolean;
  /** Commands wait until releaseCommands() is called. */
  readonly holdCommands?: boolean;
  /** The carry-forward plan starts with one changed rule awaiting a decision; POST carry-decisions clears it. */
  readonly carryPending?: boolean;
}

const CARRY_COUNTS = { accepted: 0, carriedIdentical: 0, carriedByDecision: 0, retired: 0, removedWithUnit: 0 };
const CARRY_ITEM = {
  unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
  baseRuleId: '11111111-1111-1111-1111-111111111111',
  changeKind: 'UNIT_CHANGED',
  changedLocators: ['ecfr:45/164/C/164.308(a)(1)(i)'],
  baseHash: `sha256:${'a'.repeat(64)}`,
  predicate: { fact: 'risk_analysis_done', op: 'EQ', value: true },
  oldBody: { text: 'old wording' },
  newBody: { text: 'new wording' },
};

export interface Fakes {
  /** The Authorization header of every API call, in order. */
  readonly apiAuthorizations: string[];
  /** The Authorization header of every /v1/me call, in order. */
  readonly meAuthorizations: string[];
  /** Every command sent: method, path and body. */
  readonly commands: { path: string; body: unknown }[];
  readonly refreshCount: () => number;
  readonly releaseCommands: () => void;
}

/**
 * Mocks Identity Toolkit and Secure Token only: sign-in for the operator tenant returns an unsigned token, and each
 * refresh returns a new one. The review journey uses this with the real API; installFakes adds a mocked API.
 */
export async function installIdentityFakes(page: Page): Promise<{ readonly refreshCount: () => number }> {
  let refreshes = 0;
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
  return { refreshCount: () => refreshes };
}

/**
 * Mocks Identity Toolkit, Secure Token and the API. meStatuses lists the status /v1/me returns per call (the last
 * one repeats); a 200 returns the operator.
 */
export async function installFakes(page: Page, meStatuses: number[] = [200], options: FakeOptions = {}): Promise<Fakes> {
  const apiAuthorizations: string[] = [];
  const meAuthorizations: string[] = [];
  const commands: { path: string; body: unknown }[] = [];
  const drafts = options.catalog === true ? loadCatalog() : [];
  let release: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (release = resolve));
  let meCalls = 0;
  let carryPending = options.carryPending === true;

  const identity = await installIdentityFakes(page);

  await page.route(`${API}/**`, async (route: Route) => {
    const request = route.request();
    const cors = {
      'Access-Control-Allow-Origin': new URL(page.url() || 'http://localhost:8081').origin,
      'Access-Control-Allow-Headers': 'Authorization, Content-Type',
      'Access-Control-Allow-Methods': 'GET, POST',
    };
    if (request.method() === 'OPTIONS') {
      return route.fulfill({ status: 204, headers: cors });
    }
    const authorization = request.headers()['authorization'] ?? '';
    apiAuthorizations.push(authorization);
    const url = new URL(request.url());
    const problem = (status: number, code?: string) =>
      route.fulfill({
        status,
        headers: { ...cors, 'Content-Type': 'application/problem+json' },
        body: JSON.stringify({ type: 'about:blank', title: 'Refused', status, ...(code ? { code } : {}) }),
      });
    if (url.pathname === '/v1/me') {
      meAuthorizations.push(authorization);
      const status = meStatuses[Math.min(meCalls, meStatuses.length - 1)];
      meCalls += 1;
      if (status === 200) {
        return route.fulfill({
          headers: cors,
          json: {
            tenantId: 'tenant-1',
            subjectRef: 'operator-1',
            roles: options.roles ?? ['CATALOG_REVIEWER'],
            tenantStatus: 'ACTIVE',
          },
        });
      }
      return problem(status);
    }

    const carry = /^\/v1\/admin\/catalog-drafts\/([^/]+)\/carry-(forward|decisions)$/.exec(url.pathname);
    if (carry !== null) {
      if (carry[2] === 'forward') {
        return route.fulfill({
          headers: cors,
          json: {
            counts: carryPending ? CARRY_COUNTS : { ...CARRY_COUNTS, carriedByDecision: options.carryPending ? 1 : 0 },
            pending: carryPending ? [CARRY_ITEM] : [],
            decided: [],
          },
        });
      }
      commands.push({ path: url.pathname, body: request.postDataJSON() as unknown });
      carryPending = false;
      return route.fulfill({
        status: 201,
        headers: cors,
        json: {
          decisionId: 'c-1',
          unitLocator: CARRY_ITEM.unitLocator,
          decision: 'KEEP',
          reason: 'EDITORIAL_ONLY',
          decidedAt: new Date().toISOString(),
        },
      });
    }

    const match = /^\/v1\/admin\/catalog-drafts(?:\/([^/]+)(?:\/ai-proposals(?:\/([^/]+)(?:\/(accept|reject))?)?)?)?$/.exec(
      url.pathname,
    );
    if (match === null) {
      return problem(404);
    }
    const [, draftId, proposalId, command] = match;
    const isProposalPath = url.pathname.includes('/ai-proposals');
    if (draftId === undefined) {
      return route.fulfill({ headers: cors, json: { items: drafts.map(summary), nextCursor: null } });
    }
    const draft = drafts.find((candidate) => candidate.draft.draftId === draftId);
    if (draft === undefined) {
      return problem(404, 'DRAFT_NOT_FOUND');
    }
    if (!isProposalPath) {
      return route.fulfill({
        headers: cors,
        json: { draft: summary(draft), latestValidation: draft.latestValidation, history: draft.history },
      });
    }
    if (options.proposalsDisabled === true) {
      return problem(404, 'FEATURE_DISABLED');
    }
    if (proposalId === undefined) {
      const status = url.searchParams.get('status');
      const limit = Number(url.searchParams.get('limit') ?? '50');
      const items = draft.proposals
        .filter((candidate) => status === null || candidate.status === status)
        .sort((a, b) => a.unitLocator.localeCompare(b.unitLocator) || a.proposalId.localeCompare(b.proposalId))
        .slice(0, limit)
        .map((candidate) => ({
          proposalId: candidate.proposalId,
          unitLocator: candidate.unitLocator,
          status: candidate.status,
          confidence: candidate.proposal.confidence,
          findingCount: candidate.findings.length,
          stagedAt: candidate.stagedAt,
        }));
      return route.fulfill({ headers: cors, json: { draftId, items, nextCursor: null } });
    }
    const proposal = draft.proposals.find((candidate) => candidate.proposalId === proposalId);
    if (proposal === undefined) {
      return problem(404, 'PROPOSAL_NOT_FOUND');
    }
    if (command === undefined) {
      return route.fulfill({ headers: cors, json: { ...proposal, draftId } });
    }

    const body: unknown = request.postDataJSON();
    commands.push({ path: url.pathname, body });
    if (options.holdCommands === true) {
      await held;
    }
    if (options.concurrentUpdateOn === proposalId) {
      decide(draft, proposal, 'ACCEPTED', 'reviewer-2', 'ENTAILED_AS_CITED');
      return problem(409, 'CONCURRENT_UPDATE');
    }
    const allowed = command === 'accept' ? ['AI_PROPOSED'] : ['AI_PROPOSED', 'VERIFIER_FAILED'];
    if (draft.draft.state !== 'DRAFT_AI_PROPOSED' || !allowed.includes(proposal.status)) {
      return problem(409, 'ILLEGAL_TRANSITION');
    }
    const reason = (body as { reason?: unknown } | null)?.reason;
    // Like the API (RGW-API-11): accept needs one of its three reasons; reject's reason is not checked here.
    if (command === 'accept' && !ACCEPT_REASONS.includes(String(reason))) {
      return problem(400, 'INVALID_REQUEST');
    }
    const status = command === 'accept' ? 'ACCEPTED' : 'REJECTED';
    decide(draft, proposal, status, 'operator-1', String(reason));
    return route.fulfill({ headers: cors, json: { proposalId, status } });
  });

  return {
    apiAuthorizations,
    meAuthorizations,
    commands,
    refreshCount: identity.refreshCount,
    releaseCommands: () => release(),
  };
}

function summary(draft: FakeDraft): Json {
  const count = (status: string) => draft.proposals.filter((proposal) => proposal.status === status).length;
  return {
    ...draft.draft,
    proposalCounts: {
      aiProposed: count('AI_PROPOSED'),
      verifierFailed: count('VERIFIER_FAILED'),
      accepted: count('ACCEPTED'),
      rejected: count('REJECTED'),
    },
  };
}

function decide(draft: FakeDraft, proposal: FakeProposal, status: string, subjectRef: string, reason: string | null) {
  proposal.status = status;
  proposal.history.push({
    action: status === 'ACCEPTED' ? 'ACCEPT_PROPOSAL' : 'REJECT_PROPOSAL',
    outcome: 'SUCCEEDED',
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason,
    findings: [],
    decidedAt: new Date().toISOString(),
  });
  draft.draft.version += 1;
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

/** Signs in from the given path; the sign-in page returns the operator there. */
export async function signIn(page: Page, path = '/drafts'): Promise<void> {
  await page.goto(path);
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
}
