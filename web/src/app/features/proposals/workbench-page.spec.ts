import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { Me } from '../../core/api/me';
import type { DraftSummary, ProposalDetail } from '../../core/api/generated';
import { AuthService } from '../../core/auth/auth.service';
import { APP_CONFIG } from '../../core/config/app-config';
import { WorkbenchPage } from './workbench-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function operator(roles: string[]): Me {
  return { tenantId: 't', subjectRef: 'operator-1', roles, tenantStatus: 'ACTIVE' };
}

function detail(state: DraftSummary['state']) {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'ecfr-title45-hipaa',
      requestKey: 'r',
      parserId: 'ecfr-full-xml',
      unitCount: 3,
      sourcePublished: '2024-10-01',
      editionNote: 'eCFR Title 45 as amended through 2024-10-01',
      proposalCounts: { aiProposed: 1, verifierFailed: 0, accepted: 0, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function proposal(status: ProposalDetail['status']): ProposalDetail {
  return {
    proposalId: 'p-1',
    draftId: 'd-1',
    unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
    status,
    proposal: {
      predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'entity.is_covered' } },
      requiredFacts: ['entity.is_covered'],
      ambiguities: [],
      confidence: { predicate: 'HIGH', citation: 'MEDIUM' },
    },
    findings: status === 'VERIFIER_FAILED' ? [{ code: 'NOT_ENTAILED', locator: 'ecfr:45/164/C/164.308(a)(1)(i)' }] : [],
    citedUnits: [
      {
        locator: 'ecfr:45/164/C/164.308(a)(1)(i)',
        kind: 'REQUIREMENT',
        body: { designator: '(1)', text: 'A covered entity must <b>implement</b> policies.' },
      },
    ],
    history: [],
    modelId: 'gemini-test',
    promptVersion: 'rule-proposal/1',
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

/** Lets awaited HTTP responses reach the store before the view is checked. */
const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('WorkbenchPage', () => {
  let fixture: ComponentFixture<WorkbenchPage>;
  let backend: HttpTestingController;
  const me = signal<Me | null>(operator(['CATALOG_REVIEWER']));

  async function render(
    status: ProposalDetail['status'],
    state: DraftSummary['state'] = 'DRAFT_AI_PROPOSED',
    answer: ProposalDetail = proposal(status),
  ) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthService, useValue: { me } },
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(WorkbenchPage);
    fixture.componentRef.setInput('draftId', 'd-1');
    fixture.componentRef.setInput('proposalId', 'p-1');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(detail(state));
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(answer);
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('Proposed rule');
  }

  function button(name: string): HTMLButtonElement | undefined {
    const element: HTMLElement = fixture.nativeElement;
    return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
  }

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  afterEach(() => {
    backend.verify();
    me.set(operator(['CATALOG_REVIEWER']));
  });

  /** Accept is disabled with aria-disabled and stays in the tab order, so its hint is announced (RGW-UX-05). */
  function acceptDisabled(): boolean {
    const accept = button('Accept proposal');
    expect(accept?.disabled).toBe(false);
    return accept?.getAttribute('aria-disabled') === 'true';
  }

  function check(value: string): void {
    (fixture.nativeElement as HTMLElement).querySelector<HTMLInputElement>(`input[type="radio"][value="${value}"]`)?.click();
  }

  /** Reject is disabled the same way, so "Choose a reason before rejecting." is announced (RGW-UX-05). */
  function rejectDisabled(): boolean {
    const reject = button('Reject proposal');
    expect(reject?.disabled).toBe(false);
    return reject?.getAttribute('aria-disabled') === 'true';
  }

  it('RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint', async () => {
    await render('AI_PROPOSED');
    expect(acceptDisabled()).toBe(true);
    expect(text()).toContain('Open the source text before accepting.');
    expect(button('Accept proposal')?.getAttribute('aria-describedby')).toBe('accept-hint');
    button('Accept proposal')?.focus();
    expect(document.activeElement).toBe(button('Accept proposal'));
    button('Accept proposal')?.click();
    await fixture.whenStable();
    backend.expectNone(`${DRAFT}/ai-proposals/p-1/accept`);

    const toggle = button('Show source text');
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
    toggle?.click();
    await fixture.whenStable();

    expect(button('Hide source text')?.getAttribute('aria-expanded')).toBe('true');
    expect(acceptDisabled()).toBe(true);
    expect(text()).toContain('Choose a reason before accepting.');
    check('VERIFIED_AGAINST_SOURCE');
    await fixture.whenStable();
    expect(acceptDisabled()).toBe(false);
    expect(button('Accept proposal')?.getAttribute('aria-describedby')).toBeNull();
  });

  it('RGWUX07 offers the three accept reasons, none chosen, and sends the chosen one', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    const legend = element.querySelector('#accept-legend');
    expect(legend?.textContent?.trim()).toBe('Reason for accepting');
    const options = [...(legend?.parentElement?.querySelectorAll('mat-radio-button') ?? [])];
    expect(options.map((option) => option.textContent?.trim())).toEqual([
      'The cited text supports the rule as written',
      'Checked against the source beyond the cited units',
      'Any wording issue does not change when the rule applies',
    ]);
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);

    button('Show source text')?.click();
    check('MINOR_WORDING_ONLY');
    await fixture.whenStable();
    button('Accept proposal')?.click();
    const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/accept`);
    expect(command.request.body).toEqual({ reason: 'MINOR_WORDING_ONLY' });
    command.flush({ proposalId: 'p-1', status: 'ACCEPTED' });
    await settle();
    backend.expectOne(DRAFT).flush(detail('DRAFT_AI_PROPOSED'));
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(proposal('ACCEPTED'));
    await settle();
    // Nothing is left undecided: both next-proposal lookups come back empty.
    for (const status of ['AI_PROPOSED', 'VERIFIER_FAILED']) {
      backend
        .expectOne((request) => request.params.get('status') === status)
        .flush({ draftId: 'd-1', items: [], nextCursor: null });
      await settle();
    }
    await fixture.whenStable();
    expect(text()).toContain('Proposal accepted.');
  });

  it('RGWUX02 shows source text as text, never as markup', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('#source-text b')).toBeNull();
    expect(element.querySelector('#source-text .unit-text')?.textContent).toBe(
      'A covered entity must <b>implement</b> policies.',
    );
  });

  it('RGWUX03 offers reject without a preselected reason and enables it once one is chosen', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    expect(rejectDisabled()).toBe(true);
    expect(text()).toContain('Choose a reason before rejecting.');
    expect(button('Reject proposal')?.getAttribute('aria-describedby')).toBe('reject-hint');
    button('Reject proposal')?.click();
    await fixture.whenStable();
    backend.expectNone(`${DRAFT}/ai-proposals/p-1/reject`);

    element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
    await fixture.whenStable();
    expect(rejectDisabled()).toBe(false);
    expect(text()).not.toContain('Choose a reason before rejecting.');
    expect(button('Reject proposal')?.hasAttribute('aria-describedby')).toBe(false);
  });

  it('RGWUX03 RGWUX05 names the proposal\'s unit in the page heading once it is loaded', async () => {
    await render('AI_PROPOSED');
    const heading = (fixture.nativeElement as HTMLElement).querySelector('h1');
    expect(heading?.textContent?.replace(/\s+/g, ' ').trim()).toBe('Review proposal for ecfr:45/164/C/164.308(a)(1)(i)');
  });

  it('RGWUX03 offers only reject when the verifier failed, under a banner', async () => {
    await render('VERIFIER_FAILED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeDefined();
    expect(text()).toContain('The independent verifier found problems with this proposal.');
    expect(text()).toContain('The source does not support the rule (NOT_ENTAILED)');
  });

  it('RGWUX03 offers no command once decided, after the draft moved on, or without the reviewer role', async () => {
    await render('ACCEPTED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here: Accepted, draft AI proposed.');
    TestBed.resetTestingModule();

    await render('AI_PROPOSED', 'VALIDATED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here: Awaiting review, draft Validated.');
    TestBed.resetTestingModule();

    me.set(operator(['CATALOG_PUBLISHER']));
    await render('AI_PROPOSED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here');
  });

  it('RGWUX02 names the proposal\'s own unit by its locator, not by its position', async () => {
    const own = proposal('AI_PROPOSED');
    const supporting = { locator: 'ecfr:45/164/C/164.308', kind: 'SECTION', body: { heading: 'Administrative safeguards.' } };
    await render('AI_PROPOSED', 'DRAFT_AI_PROPOSED', { ...own, citedUnits: [supporting, ...own.citedUnits] });
    const element: HTMLElement = fixture.nativeElement;
    const sequence = [...element.querySelectorAll('#source-text h3, #source-text article > p:first-child code')].map(
      (node) => node.textContent?.trim(),
    );
    expect(sequence).toEqual([
      'This unit',
      'ecfr:45/164/C/164.308(a)(1)(i)',
      'Supporting units',
      'ecfr:45/164/C/164.308',
    ]);
  });

  it('RGWUX04 tells an operator without the reviewer role which role deciding needs', async () => {
    me.set(operator(['CATALOG_PUBLISHER']));
    await render('AI_PROPOSED');
    expect(text()).toContain('No decision can be made here: Awaiting review, draft AI proposed.');
    expect(text()).toContain('Accepting and rejecting proposals need the catalog reviewer role.');
    TestBed.resetTestingModule();

    me.set(operator(['CATALOG_REVIEWER']));
    await render('ACCEPTED');
    expect(text()).not.toContain('need the catalog reviewer role');
  });

  it('RGWUX04 shows no role note before the session answers', async () => {
    me.set(null);
    await render('AI_PROPOSED');
    expect(text()).toContain('No decision can be made here');
    expect(text()).not.toContain('need the catalog reviewer role');
  });

  it('RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    button('Show source text')?.click();
    check('ENTAILED_AS_CITED');
    element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
    await fixture.whenStable();
    expect(acceptDisabled()).toBe(false);
    expect(rejectDisabled()).toBe(false);

    fixture.componentRef.setInput('proposalId', 'p-2');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(detail('DRAFT_AI_PROPOSED'));
    backend.expectOne(`${DRAFT}/ai-proposals/p-2`).flush({ ...proposal('AI_PROPOSED'), proposalId: 'p-2' });
    await settle();
    await fixture.whenStable();

    expect(acceptDisabled()).toBe(true);
    expect(button('Show source text')?.getAttribute('aria-expanded')).toBe('false');
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    expect(rejectDisabled()).toBe(true);
    expect(document.activeElement).toBe(element.querySelector('h1'));
  });

  it('RGWUX03 leaving the page during a command sends nothing more and throws nothing', async () => {
    const errors: unknown[] = [];
    const onRejection = (event: PromiseRejectionEvent) => {
      event.preventDefault();
      errors.push(event.reason);
    };
    const consoleError = vi.spyOn(console, 'error').mockImplementation((...args: unknown[]) => {
      errors.push(args);
    });
    window.addEventListener('unhandledrejection', onRejection);
    try {
      await render('AI_PROPOSED');
      button('Show source text')?.click();
      check('ENTAILED_AS_CITED');
      await fixture.whenStable();
      button('Accept proposal')?.click();
      const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/accept`);

      fixture.destroy();
      command.flush({});
      await settle();
      await settle();

      backend.expectNone(() => true);
      expect(errors).toEqual([]);
    } finally {
      window.removeEventListener('unhandledrejection', onRejection);
      consoleError.mockRestore();
    }
  });
});
