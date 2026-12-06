import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import type { Decision, DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { AuthService } from '../../core/auth/auth.service';
import { APP_CONFIG } from '../../core/config/app-config';
import type { ConfirmData } from '../../shared/ui/confirm-dialog';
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

function detail(state: DraftSummary['state'], history: Decision[] = []): DraftDetail {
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
      proposalCounts: { aiProposed: 0, verifierFailed: 0, accepted: 1, rejected: 0 },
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
  let confirmAnswer: boolean;

  async function render(first: DraftDetail): Promise<void> {
    asked = [];
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthService, useValue: { me } },
        {
          provide: MatDialog,
          useValue: {
            open: (_component: unknown, config: { data: ConfirmData }) => {
              asked.push(config.data);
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
  }

  function button(name: string): HTMLButtonElement | undefined {
    const element: HTMLElement = fixture.nativeElement;
    return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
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

  it('RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    expect(button('Validate draft')).toBeDefined();
    expect(button('Approve draft')).toBeUndefined();
    expect(button('Publish draft…')).toBeUndefined();
    expect(button('Reject draft…')?.disabled).toBe(true);

    button('Validate draft')?.click();
    await fixture.whenStable();
    expect(button('Validate draft')?.disabled).toBe(true);
    await answerWith('validate', answer('VALIDATED'), detail('VALIDATED'));

    expect(text()).toContain('Draft validated.');
    expect(button('Approve draft')).toBeDefined();
    expect(document.activeElement).toBe((fixture.nativeElement as HTMLElement).querySelector('.result'));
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
});
