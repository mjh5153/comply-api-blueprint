import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { APP_CONFIG } from '../../core/config/app-config';
import type { DraftDetail, DraftSummary, ProposalDetail } from '../../core/api/generated';
import { ReviewStore } from './review-store';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function draft(state: DraftSummary['state'] = 'DRAFT_AI_PROPOSED'): DraftDetail {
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
      proposalCounts: { aiProposed: 1, verifierFailed: 0, accepted: 0, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function proposal(id: string, status: ProposalDetail['status'] = 'AI_PROPOSED'): ProposalDetail {
  return {
    proposalId: id,
    draftId: 'd-1',
    unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
    status,
    proposal: {},
    findings: [],
    citedUnits: [],
    history: [],
    modelId: null,
    promptVersion: null,
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

/** Lets awaited HTTP responses run on to the store's next request. */
const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('ReviewStore', () => {
  let store: ReviewStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        ReviewStore,
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    store = TestBed.inject(ReviewStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function read(next: ProposalDetail, detail: DraftDetail = draft()): Promise<void> {
    backend.expectOne(DRAFT).flush(detail);
    backend.expectOne(`${DRAFT}/ai-proposals/${next.proposalId}`).flush(next);
    await settle();
  }

  function list(status: string) {
    return backend.expectOne((r) => r.url === `${DRAFT}/ai-proposals` && r.params.get('status') === status);
  }

  async function opened(): Promise<void> {
    const done = store.open('d-1', 'p-1');
    await read(proposal('p-1'));
    await done;
  }

  it('RGWUX03 shows nothing as decided until the server answers, then reads the item again', async () => {
    await opened();
    const done = store.decide({ kind: 'accept', reason: 'ENTAILED_AS_CITED' });
    const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/accept`);
    expect(command.request.method).toBe('POST');
    expect(command.request.body).toEqual({ reason: 'ENTAILED_AS_CITED' });
    expect(store.busy()).toBe(true);
    expect(store.result()).toBeNull();
    expect(store.proposal()?.status).toBe('AI_PROPOSED');

    command.flush({ proposalId: 'p-1', status: 'ACCEPTED' });
    await settle();
    expect(store.result()).toBeNull();
    await read(proposal('p-1', 'ACCEPTED'));
    list('AI_PROPOSED').flush({ draftId: 'd-1', items: [{ proposalId: 'p-2' }], nextCursor: null });
    await done;

    expect(store.proposal()?.status).toBe('ACCEPTED');
    expect(store.result()).toEqual({ ok: true, message: 'Proposal accepted.', next: 'p-2' });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX03 names the state the server holds after a conflict', async () => {
    await opened();
    const done = store.decide({ kind: 'reject', reason: 'LOGIC_ERROR' });
    const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/reject`);
    expect(command.request.body).toEqual({ reason: 'LOGIC_ERROR' });
    command.flush({ status: 409, code: 'CONCURRENT_UPDATE' }, { status: 409, statusText: 'Conflict' });
    await settle();
    await read(proposal('p-1', 'ACCEPTED'), draft('VALIDATED'));
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'This item changed since you opened it. It is now Accepted (draft: Validated).',
    });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX04 names a state this release does not know by its code after a conflict', async () => {
    await opened();
    const done = store.decide({ kind: 'accept', reason: 'ENTAILED_AS_CITED' });
    backend
      .expectOne(`${DRAFT}/ai-proposals/p-1/accept`)
      .flush({ status: 409, code: 'ILLEGAL_TRANSITION' }, { status: 409, statusText: 'Conflict' });
    await settle();
    const unknown = { ...proposal('p-1'), status: 'ESCALATED' } as unknown as ProposalDetail;
    await read(unknown, draft('ARCHIVED' as DraftSummary['state']));
    await done;

    expect(store.result()?.message).toBe('This item changed since you opened it. It is now ESCALATED (draft: ARCHIVED).');
  });

  it('RGWUX03 falls back to verifier failures, then says when every proposal is decided', async () => {
    await opened();
    const done = store.decide({ kind: 'reject', reason: 'NOT_ENTAILED' });
    backend.expectOne(`${DRAFT}/ai-proposals/p-1/reject`).flush({ proposalId: 'p-1', status: 'REJECTED' });
    await settle();
    await read(proposal('p-1', 'REJECTED'));
    list('AI_PROPOSED').flush({ draftId: 'd-1', items: [], nextCursor: null });
    await settle();
    list('VERIFIER_FAILED').flush({ draftId: 'd-1', items: [], nextCursor: null });
    await done;

    expect(store.result()).toEqual({ ok: true, message: 'Proposal rejected.', next: null });
  });

  it('RGWUX02 drops a late answer for a proposal that is no longer open', async () => {
    const first = store.open('d-1', 'p-1');
    const second = store.open('d-1', 'p-2');
    const drafts = backend.match(DRAFT);
    expect(drafts).toHaveLength(2);
    drafts[1].flush(draft());
    backend.expectOne(`${DRAFT}/ai-proposals/p-2`).flush(proposal('p-2'));
    drafts[0].flush(draft());
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(proposal('p-1'));
    await Promise.all([first, second]);

    expect(store.proposal()?.proposalId).toBe('p-2');
  });
});
