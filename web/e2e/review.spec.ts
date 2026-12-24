import AxeBuilder from '@axe-core/playwright';
import { expect, type Page, test } from '@playwright/test';
import { installFakes, signIn, watchCspViolations } from './fakes';

const HIPAA = '/drafts/d-hipaa-0001';

async function showSource(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Show source text' }).click();
  await expect(page.getByRole('button', { name: 'Hide source text' })).toHaveAttribute('aria-expanded', 'true');
}

test('RGWUX01 RGWUX02 RGWUX03 an operator reviews a draft from the list to the last proposal', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const fakes = await installFakes(page, [200], { catalog: true });
  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'nist-sp-800-53-r5-oscal' })).toBeVisible();
  await page.getByRole('link', { name: 'ecfr-title45-hipaa' }).click();
  await expect(page.getByRole('heading', { name: 'Draft of ecfr-title45-hipaa' })).toBeVisible();
  await page.getByRole('link', { name: 'Awaiting review: 2' }).click();

  await expect(page).toHaveURL(/\/drafts\/d-hipaa-0001\/proposals\?status=AI_PROPOSED$/);
  const rows = page.getByRole('table', { name: 'Proposals' }).getByRole('link');
  await expect(rows).toHaveText(['ecfr:45/164/C/164.308(a)(1)(i)', 'ecfr:45/164/C/164.308(a)(1)(ii)(A)']);
  // j and k act only inside the list (WCAG 2.1.4): from a filter link they move nothing.
  await page.getByRole('link', { name: 'Awaiting review (2)' }).focus();
  await page.keyboard.press('j');
  await expect(page.getByRole('link', { name: 'Awaiting review (2)' })).toBeFocused();
  await rows.nth(0).focus();
  await expect(rows.nth(0)).toBeFocused();
  await page.keyboard.press('j');
  await expect(rows.nth(1)).toBeFocused();
  await page.keyboard.press('j');
  await expect(rows.nth(1)).toBeFocused();
  await page.keyboard.press('k');
  await expect(rows.nth(0)).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0001`);
  await expect(page.getByRole('heading', { name: 'Proposed rule' })).toBeVisible();
  await expect(page.getByText('Whether <b>security violations</b> include attempted violations is not stated.')).toBeVisible();
  await expect(page.locator('main b')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toBeDisabled();
  await showSource(page);
  await expect(page.getByRole('heading', { name: '(i) Standard: Security management process.' })).toBeVisible();
  await expect(page.getByRole('heading', { name: '§ 164.308 Administrative safeguards.' })).toBeVisible();
  await expect(page.locator('main a[href^="http"]')).toHaveCount(0);

  await expect(page.getByRole('button', { name: 'Accept proposal' })).toBeDisabled();
  await page.getByRole('radio', { name: 'The cited text supports the rule as written' }).check();
  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('Proposal accepted.')).toBeVisible();
  await expect(page.locator('.result')).toBeFocused();
  await expect(page.locator('.context')).toContainText('Accepted');
  await page.getByRole('link', { name: 'Next proposal to review' }).click();

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0002`);
  await expect(page.getByRole('heading', { name: 'Review proposal' })).toBeFocused();
  await page.getByRole('radio', { name: 'The logic is wrong' }).check();
  await page.getByRole('button', { name: 'Reject proposal' }).click();
  await expect(page.getByText('Proposal rejected.')).toBeVisible();
  await page.getByRole('link', { name: 'Next proposal to review' }).click();

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0003`);
  await expect(page.getByRole('note')).toContainText('The independent verifier found problems with this proposal.');
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await page.getByRole('radio', { name: 'The source does not support this rule' }).check();
  await page.getByRole('button', { name: 'Reject proposal' }).click();
  await expect(page.getByText('All proposals in this draft are decided.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Back to the draft' })).toHaveAttribute('href', HIPAA);
  await page.getByRole('link', { name: 'Back to the draft' }).click();
  await expect(page.locator('.next-step')).toHaveText('Next: validate');

  await expect.poll(() => fakes.commands).toEqual([
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0001/accept`, body: { reason: 'ENTAILED_AS_CITED' } },
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0002/reject`, body: { reason: 'LOGIC_ERROR' } },
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0003/reject`, body: { reason: 'NOT_ENTAILED' } },
  ]);
  expect(violations).toEqual([]);
});

test('RGWUX03 commands are disabled while in flight and nothing shows as decided before the answer', async ({ page }) => {
  const fakes = await installFakes(page, [200], { catalog: true, holdCommands: true });
  await signIn(page, `${HIPAA}/proposals/p-0001`);
  await showSource(page);
  await page.getByRole('radio', { name: 'Out of scope' }).check();
  await page.getByRole('radio', { name: 'The cited text supports the rule as written' }).check();
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toBeEnabled();

  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('Sending…')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toBeDisabled();
  await expect(page.locator('.context')).toContainText('Awaiting review');
  await expect(page.getByText('Proposal accepted.')).toHaveCount(0);
  await expect.poll(() => fakes.commands).toHaveLength(1);

  fakes.releaseCommands();
  await expect(page.getByText('Proposal accepted.')).toBeVisible();
  await expect(page.getByText('Sending…')).toHaveCount(0);
});

test('RGWUX03 a conflict names the state the item is in now', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, concurrentUpdateOn: 'p-0001' });
  await signIn(page, `${HIPAA}/proposals/p-0001`);
  await showSource(page);
  await page.getByRole('radio', { name: 'Any wording issue does not change when the rule applies' }).check();

  await page.getByRole('button', { name: 'Accept proposal' }).click();

  await expect(page.getByText('This item changed since you opened it. It is now Accepted (draft: AI proposed).')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Proposal decision history' })).toContainText('reviewer-2');
});

test('RGWUX01 the queue says when AI proposals are off', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, proposalsDisabled: true });
  await signIn(page, `${HIPAA}/proposals`);

  await expect(page.getByRole('alert')).toHaveText('AI proposals are off in this environment.');
  await expect(page.getByText('No proposals match this filter.')).toHaveCount(0);
});

test('RGWUX03 an operator without the reviewer role sees no commands', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, roles: ['CATALOG_PUBLISHER'] });
  await signIn(page, `${HIPAA}/proposals/p-0001`);

  await expect(page.getByText('No decision can be made here: Awaiting review, draft AI proposed.')).toBeVisible();
  await expect(page.getByText('Accepting and rejecting proposals need the catalog reviewer role.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toHaveCount(0);
});

test('RKG10 a reviewer keeps a changed rule by keyboard with a reason', async ({ page }) => {
  const fakes = await installFakes(page, [200], { catalog: true, carryPending: true });
  await signIn(page, HIPAA);
  await expect(page.getByRole('heading', { name: 'Carry-forward' })).toBeVisible();
  await expect(page.getByText('old wording')).toBeVisible();
  await expect(page.getByText('new wording')).toBeVisible();
  await expect(page.getByText('1 carry-forward decision(s) missing; validation will fail until they are made.')).toBeVisible();

  const reason = page.getByLabel('Reason for ecfr:45/164/C/164.308(a)(1)(i)');
  for (let i = 0; i < 40 && !(await reason.evaluate((el) => el === document.activeElement)); i++) {
    await page.keyboard.press('Tab');
  }
  await expect(reason).toBeFocused();
  await reason.selectOption({ label: 'Only the wording changed' });
  const keep = page.getByRole('button', { name: 'Keep rule' });
  await expect(keep).toBeEnabled();
  await page.keyboard.press('Tab');
  await expect(keep).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(page.getByText('No rules need a decision.')).toBeVisible();
  expect(fakes.commands.filter((c) => c.path.endsWith('/carry-decisions')).map((c) => c.body)).toEqual([
    {
      unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
      baseRuleId: '11111111-1111-1111-1111-111111111111',
      baseHash: `sha256:${'a'.repeat(64)}`,
      decision: 'KEEP',
      reason: 'EDITORIAL_ONLY',
    },
  ]);
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(results.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)).toEqual([]);
});
