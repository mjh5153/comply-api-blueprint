import { expect, test } from '@playwright/test';
import { installIdentityFakes, signIn } from '../e2e/fakes';
import {
  PUBLISHER,
  REVIEWER,
  SECOND_REVIEWER,
  WEB_ORIGIN,
  command,
  expectNoAxeViolations,
  operatorRoute,
  openAs,
  preflight,
  seedDraft,
  tabTo,
} from './journey';

/** Accept needs a reason since RGW-API-11. */
const ACCEPT = { reason: 'ENTAILED_AS_CITED' };

// The real API (ReviewJourneyServer) on Testcontainers, with fixture proposals from a scripted model: no Vertex call.
// Each test seeds its own draft, so the tests do not depend on each other or on their order.

test('RGWUX04 RGWUX05 RGWUX06 RGWUX07 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations', async ({
  browser,
}) => {
  const { draftId, proposalId } = await seedDraft();
  const reviewer = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  await expect(reviewer.getByRole('heading', { name: 'Draft of nist-sp-800-53-r5' })).toBeVisible();
  await expect(reviewer.getByRole('heading', { name: 'Carry-forward' })).toBeVisible();
  const next = (page: typeof reviewer) => page.locator('.next-step');
  // An undecided proposal blocks validation: the page says what comes first and does not offer validate.
  await expect(next(reviewer)).toHaveText('Next: decide 1 proposal');
  await expect(next(reviewer)).toHaveAttribute('aria-live', 'polite');
  await expect(reviewer.getByText('Decide the 1 undecided proposal before validating.')).toBeVisible();
  await expect(reviewer.getByRole('button', { name: 'Validate draft' })).toHaveCount(0);
  await expectNoAxeViolations(reviewer);

  await tabTo(reviewer, reviewer.getByRole('link', { name: 'Awaiting review: 1' }));
  await reviewer.keyboard.press('Enter');
  const rows = reviewer.getByRole('table', { name: 'Proposals' }).getByRole('link');
  await expect(rows).toHaveText(['nist:ac-1']);
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, rows.nth(0));
  await reviewer.keyboard.press('Enter');

  await expect(reviewer).toHaveURL(`/drafts/${draftId}/proposals/${proposalId}`);
  await expect(reviewer.getByRole('heading', { name: 'Review proposal' })).toBeVisible();
  // The link that was pressed is gone with its page; focus moves to main, so Tab continues in the new page.
  await expect(reviewer.locator('main')).toBeFocused();
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Show source text' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByRole('button', { name: 'Hide source text' })).toHaveAttribute('aria-expanded', 'true');
  await expectNoAxeViolations(reviewer);
  await expect(reviewer.getByText('Choose a reason before accepting.')).toBeVisible();
  // The reasons are one radio group: Tab reaches its first option, Space chooses it, an arrow key moves and chooses.
  await tabTo(reviewer, reviewer.getByRole('radio', { name: 'The cited text supports the rule as written' }));
  await reviewer.keyboard.press('Space');
  await expect(reviewer.getByRole('radio', { name: 'The cited text supports the rule as written' })).toBeChecked();
  await reviewer.keyboard.press('ArrowDown');
  await expect(reviewer.getByRole('radio', { name: 'Checked against the source beyond the cited units' })).toBeChecked();
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Accept proposal' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Proposal accepted.')).toBeVisible();
  await expect(reviewer.getByRole('table', { name: 'Proposal decision history' })).toContainText(
    'Checked against the source beyond the cited units',
  );
  await expect(reviewer.getByText('All proposals in this draft are decided.')).toBeVisible();
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('link', { name: 'Back to the draft' }));
  await reviewer.keyboard.press('Enter');

  await expect(reviewer.getByRole('heading', { name: 'Draft of nist-sp-800-53-r5' })).toBeVisible();
  await expect(next(reviewer)).toHaveText('Next: validate');
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Validate draft' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Draft validated.')).toBeVisible();
  await expect(next(reviewer)).toHaveText('Next: approve (catalog reviewer)');
  await expect(reviewer.locator('.result')).toBeFocused();
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Approve draft' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Draft approved.')).toBeVisible();
  await expect(next(reviewer)).toHaveText('Next: publish (a different operator)');
  // The approver holds the publisher role too, and is still not offered publish (separation of duties).
  await expect(reviewer.getByText('You approved this draft. A different operator must publish it.')).toBeVisible();
  await expect(reviewer.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);
  await expectNoAxeViolations(reviewer);

  const publisher = await openAs(browser, PUBLISHER, `/drafts/${draftId}`);
  await expect(publisher.getByText('Approved', { exact: true })).toBeVisible();
  const publish = publisher.getByRole('button', { name: 'Publish draft…' });
  await tabTo(publisher, publish);
  await publisher.keyboard.press('Enter');
  const dialog = publisher.getByRole('alertdialog', { name: 'Publish the draft of nist-sp-800-53-r5?' });
  await expect(dialog).toContainText('Publishing cannot be undone.');
  await expect(dialog).toHaveAccessibleDescription(/cannot be undone/);
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await expectNoAxeViolations(publisher);
  // Escape cancels, sends nothing and returns focus to the button that opened the dialog.
  await publisher.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(publish).toBeFocused();
  await expect(publisher.getByText('Approved', { exact: true })).toBeVisible();

  await publisher.keyboard.press('Enter');
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await publisher.keyboard.press('Tab');
  await expect(dialog.getByRole('button', { name: 'Publish draft' })).toBeFocused();
  // Tab stays inside the dialog: it wraps to Cancel and Shift+Tab comes back.
  await publisher.keyboard.press('Tab');
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await publisher.keyboard.press('Shift+Tab');
  await expect(dialog.getByRole('button', { name: 'Publish draft' })).toBeFocused();
  await publisher.keyboard.press('Enter');
  await expect(publisher.getByText('Draft published.')).toBeVisible();
  // The state and the next-step line both say Published now.
  await expect(publisher.locator('dd').getByText('Published', { exact: true })).toBeVisible();
  await expect(next(publisher)).toHaveText('Published');
  await expect(publisher.getByText('This draft is closed; no command applies to it.')).toBeVisible();
  await expect(publisher.getByRole('table', { name: 'Decision history' })).toContainText('publisher-1');
  await expectNoAxeViolations(publisher);
});

test('RGWUX04 a proposal another reviewer decided meanwhile reloads and names its state', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}/proposals/${proposalId}`);
  await page.getByRole('button', { name: 'Show source text' }).click();
  await page.getByRole('radio', { name: 'The cited text supports the rule as written' }).check();
  expect(await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`, ACCEPT)).toEqual({
    status: 200,
    code: undefined,
  });

  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('This item changed since you opened it. It is now Accepted (draft: AI proposed).')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Proposal decision history' })).toContainText('reviewer-2');
});

test('RGWUX04 a draft another operator changed meanwhile reloads and names its state', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`, ACCEPT);
  await command(SECOND_REVIEWER, `${draftId}/validate`);
  await command(SECOND_REVIEWER, `${draftId}/approve`);
  const page = await openAs(browser, PUBLISHER, `/drafts/${draftId}`);
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toBeVisible();
  expect(await command(SECOND_REVIEWER, `${draftId}/reject`, { reason: 'SOURCE_DEFECT' })).toEqual({
    status: 200,
    code: undefined,
  });

  await page.getByRole('button', { name: 'Publish draft…' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Publish draft' }).click();
  await expect(page.getByText('This item changed since you opened it. It is now Rejected.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);
  await expect(page.getByText('This draft is closed; no command applies to it.')).toBeVisible();
});

test('RGWUX04 the approver cannot publish: the page says why and the API refuses it', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`, ACCEPT);
  await command(SECOND_REVIEWER, `${draftId}/validate`);
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  await page.getByRole('button', { name: 'Approve draft' }).click();
  await expect(page.getByText('Draft approved.')).toBeVisible();
  await expect(page.getByText('You approved this draft. A different operator must publish it.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);

  expect(await command(REVIEWER, `${draftId}/publish`)).toEqual({ status: 403, code: 'SEPARATION_OF_DUTIES' });
});

test('RGWUX04 RGWUX05 a reviewer rejects a draft by keyboard after a confirmation that names the reason', async ({
  browser,
}) => {
  const { draftId } = await seedDraft();
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  const reject = page.getByRole('button', { name: 'Reject draft…' });
  await expect(reject).toBeDisabled();
  const reason = page.getByRole('radio', { name: 'The source document is defective' });
  await tabTo(page, reason);
  await page.keyboard.press('Space');
  await expect(reason).toBeChecked();
  await tabTo(page, reject);
  await page.keyboard.press('Enter');

  const dialog = page.getByRole('alertdialog', { name: 'Reject the draft of nist-sp-800-53-r5?' });
  await expect(dialog).toContainText('The draft closes with the reason "The source document is defective" and can never be published.');
  await expect(dialog).toHaveAccessibleDescription(/can never be published/);
  await expectNoAxeViolations(page);
  await page.keyboard.press('Tab');
  await expect(dialog.getByRole('button', { name: 'Reject draft' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Draft rejected.')).toBeVisible();
  await expect(page.getByText('Rejected', { exact: true })).toBeVisible();
  await expectNoAxeViolations(page);
});

test('RGWUX05 the sign-in page and the drafts list have no axe violations', async ({ page }) => {
  await seedDraft();
  await installIdentityFakes(page);
  await operatorRoute(page, REVIEWER);
  await page.goto('/sign-in');
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
  await expectNoAxeViolations(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'nist-sp-800-53-r5' }).first()).toBeVisible();
  await expectNoAxeViolations(page);
});

test("RGWUX04 the API answers the browser's CORS preflight for the web origin and refuses any other", async () => {
  // Pages with routes get their preflights answered by Playwright, so this sends the preflight to the real API itself.
  const { draftId } = await seedDraft();
  const allowed = await preflight(draftId, WEB_ORIGIN);
  expect(allowed.status).toBe(200);
  expect(allowed.headers.get('access-control-allow-origin')).toBe(WEB_ORIGIN);
  expect((allowed.headers.get('access-control-allow-methods') ?? '').toUpperCase()).toContain('POST');
  const headers = (allowed.headers.get('access-control-allow-headers') ?? '').toLowerCase();
  expect(headers).toContain('authorization');
  expect(headers).toContain('content-type');

  const refused = await preflight(draftId, 'http://localhost:9999');
  expect(refused.status).toBe(403);
  expect(refused.headers.get('access-control-allow-origin')).toBeNull();
});
