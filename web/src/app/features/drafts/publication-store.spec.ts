import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { APP_CONFIG } from '../../core/config/app-config';
import type { DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
import { PublicationStore } from './publication-store';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function draft(state: DraftSummary['state']): DraftDetail {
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
      sourcePublished: null,
      editionNote: null,
      proposalCounts: { aiProposed: 0, verifierFailed: 0, accepted: 1, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function answer(state: ReviewResponse['state'], outcome: ReviewResponse['outcome'] = 'SUCCEEDED'): ReviewResponse {
  return { draftId: 'd-1', state, version: 2, outcome, findings: outcome === 'FAILED' ? ['PROPOSAL_UNDECIDED'] : [] };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('PublicationStore', () => {
  let store: PublicationStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        PublicationStore,
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    store = TestBed.inject(PublicationStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function opened(state: DraftSummary['state']): Promise<void> {
    const done = store.open('d-1');
    backend.expectOne(DRAFT).flush(draft(state));
    await done;
  }

  async function reread(state: DraftSummary['state']): Promise<void> {
    await settle();
    backend.expectOne(DRAFT).flush(draft(state));
  }

  it('RGWUX04 shows nothing as done until the server answers, then reads the draft again', async () => {
    await opened('DRAFT_AI_PROPOSED');
    const done = store.run({ kind: 'validate' });
    const command = backend.expectOne(`${DRAFT}/validate`);
    expect(command.request.body).toBeNull();
    expect(store.busy()).toBe(true);
    expect(store.result()).toBeNull();

    command.flush(answer('VALIDATED'));
    await settle();
    expect(store.result()).toBeNull();
    expect(store.draft()?.draft.state).toBe('DRAFT_AI_PROPOSED');
    await reread('VALIDATED');
    await done;

    expect(store.draft()?.draft.state).toBe('VALIDATED');
    expect(store.result()).toEqual({ ok: true, message: 'Draft validated.', findings: [] });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX04 shows the findings when the draft does not pass validation', async () => {
    await opened('DRAFT_AI_PROPOSED');
    const done = store.run({ kind: 'validate' });
    backend.expectOne(`${DRAFT}/validate`).flush(answer('DRAFT_AI_PROPOSED', 'FAILED'));
    await reread('DRAFT_AI_PROPOSED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'The draft did not pass validation and stays as it was.',
      findings: ['PROPOSAL_UNDECIDED'],
    });
  });

  it('RGWUX04 names the state the server holds after a conflict', async () => {
    await opened('HUMAN_APPROVED');
    const done = store.run({ kind: 'publish' });
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
    await reread('PUBLISHED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'This item changed since you opened it. It is now Published.',
      findings: [],
    });
  });

  it('RGWUX04 explains separation of duties when the approver tries to publish', async () => {
    await opened('HUMAN_APPROVED');
    const done = store.run({ kind: 'publish' });
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 403, code: 'SEPARATION_OF_DUTIES' }, { status: 403, statusText: 'Forbidden' });
    await reread('HUMAN_APPROVED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'A different operator must publish this draft.',
      findings: [],
    });
  });

  it('RGWUX04 rejects with only the reason and approves with no body', async () => {
    await opened('VALIDATED');
    const approved = store.run({ kind: 'approve' });
    const approve = backend.expectOne(`${DRAFT}/approve`);
    expect(approve.request.body).toBeNull();
    approve.flush(answer('HUMAN_APPROVED'));
    await reread('HUMAN_APPROVED');
    await approved;
    expect(store.result()?.message).toBe('Draft approved.');

    const rejected = store.run({ kind: 'reject', reason: 'PARSER_DEFECT' });
    const reject = backend.expectOne(`${DRAFT}/reject`);
    expect(reject.request.body).toEqual({ reason: 'PARSER_DEFECT' });
    reject.flush(answer('REJECTED'));
    await reread('REJECTED');
    await rejected;
    expect(store.result()).toEqual({ ok: true, message: 'Draft rejected.', findings: [] });
  });

  it('RGWUX04 says the page may be out of date when the draft cannot be read after a command', async () => {
    await opened('VALIDATED');
    const done = store.run({ kind: 'approve' });
    backend.expectOne(`${DRAFT}/approve`).flush(answer('HUMAN_APPROVED'));
    await settle();
    backend.expectOne(DRAFT).flush(null, { status: 503, statusText: 'Service Unavailable' });
    await done;

    expect(store.result()).toEqual({
      ok: true,
      message: 'Draft approved. The draft could not be read again, so this page may be out of date. Reload the page.',
      findings: [],
    });
    expect(store.loadError()).not.toBeNull();
    expect(store.busy()).toBe(false);
  });

  it('RGWUX04 keeps the failure and adds the same note when neither the command nor the read succeeds', async () => {
    await opened('HUMAN_APPROVED');
    const done = store.run({ kind: 'publish' });
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
    await settle();
    backend.expectOne(DRAFT).flush(null, { status: 503, statusText: 'Service Unavailable' });
    await done;

    expect(store.result()?.ok).toBe(false);
    expect(store.result()?.message).toMatch(
      / The draft could not be read again, so this page may be out of date\. Reload the page\.$/,
    );
    expect(store.result()?.message).not.toContain('It is now');
  });

  it('RGWUX04 sends one command at a time', async () => {
    await opened('VALIDATED');
    const first = store.run({ kind: 'approve' });
    await store.run({ kind: 'reject', reason: 'OTHER' });
    backend.expectOne(`${DRAFT}/approve`).flush(answer('HUMAN_APPROVED'));
    await reread('HUMAN_APPROVED');
    await first;
    backend.expectNone(`${DRAFT}/reject`);
  });

  it('RGWUX04 ignores a late answer once another draft has been opened', async () => {
    await opened('VALIDATED');
    const late = store.run({ kind: 'approve' });
    const command = backend.expectOne(`${DRAFT}/approve`);

    const next = store.open('d-2');
    const other = { ...draft('DRAFT_PARSED'), draft: { ...draft('DRAFT_PARSED').draft, draftId: 'd-2' } };
    backend.expectOne(`${API}/v1/admin/catalog-drafts/d-2`).flush(other);
    await next;

    command.flush(answer('HUMAN_APPROVED'));
    await late;
    await settle();

    backend.expectNone(DRAFT);
    expect(store.result()).toBeNull();
    expect(store.draft()?.draft.draftId).toBe('d-2');
    expect(store.draft()?.draft.state).toBe('DRAFT_PARSED');
    expect(store.busy()).toBe(false);
  });
});
