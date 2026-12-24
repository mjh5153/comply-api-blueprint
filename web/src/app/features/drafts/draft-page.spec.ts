import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog, type MatDialogConfig } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import type { Decision, DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { AuthService } from '../../core/auth/auth.service';
import { APP_CONFIG } from '../../core/config/app-config';
import { CONFIRM_CONSEQUENCE_ID, type ConfirmData } from '../../shared/ui/confirm-dialog';
import { DraftPage } from './draft-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function operator(subjectRef: string, ...roles: string[]): Me {
  return { tenantId: 't', subjectRef, roles, tenantStatus: 'ACTIVE' };
}

function approval(subjectRef: string): Decision {
  return {
    action: 'APPROVE',
    outcome: 'SUCCEEDED',
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason: null,
    findings: [],
    decidedAt: '2026-12-01T00:00:00Z',
  };
}

function detail(state: DraftSummary['state'], history: Decision[] = [], undecided = 0): DraftDetail {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'nist-sp-800-53-r5',
      requestKey: 'r',
      parserId: 'oscal-catalog-json',
      unitCount: 2,
      sourcePublished: null,
      editionNote: null,
      proposalCounts: { aiProposed: undecided, verifierFailed: 0, accepted: 1, rejected: 0 },
    },
    latestValidation: null,
    history,
  };
}

function answer(state: ReviewResponse['state']): ReviewResponse {
  return { draftId: 'd-1', state, version: 2, outcome: 'SUCCEEDED', findings: [] };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('DraftPage', () => {
  let fixture: ComponentFixture<DraftPage>;
  let backend: HttpTestingController;
  const me = signal<Me | null>(operator('reviewer-1', 'CATALOG_REVIEWER'));
  /** What the confirmation dialog was asked to say, and what the operator answers. */
  let asked: ConfirmData[];
  /** The whole configuration each dialog was opened with. */
  let opened: MatDialogConfig<ConfirmData>[];
  let confirmAnswer: boolean;

  const ITEM = {
    unitLocator: 'nist:ac-1',
    baseRuleId: '11111111-1111-1111-1111-111111111111',
    changeKind: 'UNIT_CHANGED',
    changedLocators: ['nist:ac-1'],
    baseHash: 'sha256:' + 'a'.repeat(64),
    predicate: {},
    oldBody: {},
    newBody: {},
  };

  async function render(first: DraftDetail, carryPending = false): Promise<void> {
    asked = [];
    opened = [];
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthService, useValue: { me } },
        {
          provide: MatDialog,
          useValue: {
            open: (_component: unknown, config: MatDialogConfig<ConfirmData> & { data: ConfirmData }) => {
              asked.push(config.data);
              opened.push(config);
              return { afterClosed: () => of(confirmAnswer) };
            },
          },
        },
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DraftPage);
    fixture.componentRef.setInput('draftId', 'd-1');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(first);
    await settle();
    await fixture.whenStable();
    // The carry-forward panel reads its plan once the draft is shown: an empty plan here.
    backend.expectOne(`${DRAFT}/carry-forward`).flush({
      counts: { accepted: 0, carriedIdentical: 0, carriedByDecision: 0, retired: 0, removedWithUnit: 0 },
      pending: carryPending ? [ITEM] : [],
      decided: [],
    });
    await settle();
    await fixture.whenStable();
  }

  function button(name: string): HTMLButtonElement | undefined {
    const element: HTMLElement = fixture.nativeElement;
    return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
  }

  /** Disabled with aria-disabled and still in the tab order, so focus and hints are not lost (RGW-UX-05). */
  function disabled(name: string): boolean {
    const found = button(name);
    expect(found?.disabled).toBe(false);
    return found?.getAttribute('aria-disabled') === 'true';
  }

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  async function answerWith(path: string, response: ReviewResponse, reread: DraftDetail): Promise<void> {
    backend.expectOne(`${DRAFT}/${path}`).flush(response);
    await settle();
    backend.expectOne(DRAFT).flush(reread);
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => {
    backend.verify();
    me.set(operator('reviewer-1', 'CATALOG_REVIEWER'));
    confirmAnswer = false;
  });

  it('RKG10 offers carry decisions to a reviewer on a draft the server still decides in, and says validation will fail', async () => {
    await render(detail('DRAFT_AI_PROPOSED'), true);
    expect(button('Keep rule')).toBeDefined();
    expect(text()).toContain('1 carry-forward decision(s) missing');
  });

  it('RKG10 offers no carry decisions to an operator without the reviewer role', async () => {
    me.set(operator('viewer-1', 'CATALOG_PUBLISHER'));
    await render(detail('DRAFT_AI_PROPOSED'), true);
    expect(text()).toContain('nist:ac-1');
    expect(button('Keep rule')).toBeUndefined();
  });

  it('RKG10 offers no carry decisions once the draft is validated', async () => {
    await render(detail('VALIDATED'), true);
    expect(text()).toContain('nist:ac-1');
    expect(button('Keep rule')).toBeUndefined();
  });

  it('RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    expect(button('Validate draft')).toBeDefined();
    expect(button('Approve draft')).toBeUndefined();
    expect(button('Publish draft…')).toBeUndefined();
    expect(disabled('Reject draft…')).toBe(true);

    button('Validate draft')?.click();
    await fixture.whenStable();
    expect(disabled('Validate draft')).toBe(true);
    await answerWith('validate', answer('VALIDATED'), detail('VALIDATED'));

    expect(text()).toContain('Draft validated.');
    expect(button('Approve draft')).toBeDefined();
    expect(document.activeElement).toBe((fixture.nativeElement as HTMLElement).querySelector('.result'));
  });

  it('RGWUX06 RGWUX07 does not offer validate while a proposal is undecided and names the next step', async () => {
    await render(detail('DRAFT_AI_PROPOSED', [], 1));
    const next = (fixture.nativeElement as HTMLElement).querySelector('.next-step');
    expect(next?.getAttribute('aria-live')).toBe('polite');
    expect(next?.textContent?.trim()).toBe('Next: decide 1 proposal');
    expect(button('Validate draft')).toBeUndefined();
    expect(text()).toContain('Decide the 1 undecided proposal before validating.');
  });

  it('RGWUX07 updates the next step from the draft read after each command', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    const next = () => (fixture.nativeElement as HTMLElement).querySelector('.next-step')?.textContent?.trim();
    expect(next()).toBe('Next: validate');
    button('Validate draft')?.click();
    await answerWith('validate', answer('VALIDATED'), detail('VALIDATED'));
    expect(next()).toBe('Next: approve (catalog reviewer)');
    button('Approve draft')?.click();
    await answerWith('approve', answer('HUMAN_APPROVED'), detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    expect(next()).toBe('Next: publish (a different operator)');
  });

  it('RGWUX04 lists validation findings in words with their codes', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    button('Validate draft')?.click();
    await answerWith(
      'validate',
      { ...answer('DRAFT_AI_PROPOSED'), outcome: 'FAILED', findings: ['PROPOSAL_UNDECIDED'] },
      detail('DRAFT_AI_PROPOSED'),
    );
    expect(text()).toContain('The draft did not pass validation and stays as it was.');
    expect(text()).toContain('Some AI proposals are not decided yet (PROPOSAL_UNDECIDED)');
  });

  it('RGWUX04 publishes only after the operator confirms in a dialog that names the draft', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));

    confirmAnswer = false;
    button('Publish draft…')?.click();
    await settle();
    expect(asked).toHaveLength(1);
    expect(asked[0].title).toBe('Publish the draft of nist-sp-800-53-r5?');
    expect(asked[0].consequence).toContain('Publishing cannot be undone.');
    expect(asked[0].confirm).toBe('Publish draft');
    backend.expectNone(`${DRAFT}/publish`);

    confirmAnswer = true;
    button('Publish draft…')?.click();
    await settle();
    await answerWith('publish', answer('PUBLISHED'), detail('PUBLISHED'));
    expect(text()).toContain('Draft published.');
    expect(text()).toContain('This draft is closed; no command applies to it.');
  });

  it('RGWUX04 rejects a draft only after a confirmation that names the reason', async () => {
    await render(detail('VALIDATED'));
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    element.querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')?.click();
    await fixture.whenStable();

    confirmAnswer = true;
    button('Reject draft…')?.click();
    await settle();
    expect(asked[0].title).toBe('Reject the draft of nist-sp-800-53-r5?');
    expect(asked[0].consequence).toContain('"The source document is defective"');
    const command = backend.expectOne(`${DRAFT}/reject`);
    expect(command.request.body).toEqual({ reason: 'SOURCE_DEFECT' });
    command.flush(answer('REJECTED'));
    await settle();
    backend.expectOne(DRAFT).flush(detail('REJECTED'));
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('Draft rejected.');
  });

  it('RGWUX04 does not offer publish to the approver and says a different operator must publish', async () => {
    me.set(operator('reviewer-1', 'CATALOG_REVIEWER', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    expect(button('Publish draft…')).toBeUndefined();
    expect(text()).toContain('You approved this draft. A different operator must publish it.');
  });

  it('RGWUX04 reloads and names the state after a conflict', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    confirmAnswer = true;
    button('Publish draft…')?.click();
    await settle();
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
    await settle();
    backend.expectOne(DRAFT).flush(detail('REJECTED'));
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('This item changed since you opened it. It is now Rejected.');
    expect(button('Publish draft…')).toBeUndefined();
  });

  it('RGWUX04 RGWUX05 opens the confirmation as an alert dialog that describes its consequence and returns focus', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    confirmAnswer = false;
    button('Publish draft…')?.click();
    await settle();
    expect(opened).toHaveLength(1);
    expect(opened[0]).toMatchObject({
      autoFocus: 'first-tabbable',
      restoreFocus: true,
      role: 'alertdialog',
      ariaDescribedBy: CONFIRM_CONSEQUENCE_ID,
    });
  });

  it('RGWUX04 sends nothing when the operator cancels the reject confirmation, and keeps the reason', async () => {
    await render(detail('VALIDATED'));
    const element: HTMLElement = fixture.nativeElement;
    element.querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')?.click();
    await fixture.whenStable();

    confirmAnswer = false;
    button('Reject draft…')?.click();
    await settle();
    await fixture.whenStable();
    expect(asked).toHaveLength(1);
    backend.expectNone(`${DRAFT}/reject`);
    expect(element.querySelector<HTMLInputElement>('input[type="radio"]:checked')?.value).toBe('SOURCE_DEFECT');
    expect(disabled('Reject draft…')).toBe(false);
  });

  it('RGWUX05 keeps reject draft focusable without a reason, announces why, and sends nothing on a click', async () => {
    await render(detail('VALIDATED'));
    const reject = button('Reject draft…');
    expect(disabled('Reject draft…')).toBe(true);
    expect(reject?.getAttribute('aria-describedby')).toBe('draft-reject-hint');
    expect((fixture.nativeElement as HTMLElement).querySelector('#draft-reject-hint')?.textContent).toBe(
      'Choose a reason before rejecting.',
    );
    reject?.click();
    await settle();
    expect(asked).toHaveLength(0);
    backend.expectNone(`${DRAFT}/reject`);

    (fixture.nativeElement as HTMLElement)
      .querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')
      ?.click();
    await fixture.whenStable();
    expect(button('Reject draft…')?.hasAttribute('aria-describedby')).toBe(false);
    expect((fixture.nativeElement as HTMLElement).querySelector('#draft-reject-hint')).toBeNull();
  });

  it('RGWUX04 RGWUX05 keeps a busy publish button focusable and opens no second confirmation from it', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    confirmAnswer = true;
    button('Publish draft…')?.click();
    await settle();
    await fixture.whenStable();
    const command = backend.expectOne(`${DRAFT}/publish`);
    expect(disabled('Publish draft…')).toBe(true);

    button('Publish draft…')?.click();
    await settle();
    expect(asked).toHaveLength(1);

    command.flush(answer('PUBLISHED'));
    await settle();
    backend.expectOne(DRAFT).flush(detail('PUBLISHED'));
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('Draft published.');
  });
});
