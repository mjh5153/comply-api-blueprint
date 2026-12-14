import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { ComplyApi } from './comply-api';

const API = 'https://api.example.test';
const DRAFTS = `${API}/v1/admin/catalog-drafts`;

describe('ComplyApi', () => {
  let api: ComplyApi;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    api = TestBed.inject(ComplyApi);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('RGWUX01 reads one draft by its ID', async () => {
    const result = firstValueFrom(api.getDraft('d-1'));
    const request = backend.expectOne(`${DRAFTS}/d-1`);
    expect(request.request.method).toBe('GET');
    request.flush({ ok: 1 });
    await expect(result).resolves.toEqual({ ok: 1 });
  });

  it('RGWUX01 always asks for the summary view and passes only the filters given', async () => {
    const first = firstValueFrom(api.listProposals('d-1', { status: 'AI_PROPOSED', limit: 25 }));
    const request = backend.expectOne((r) => r.url === `${DRAFTS}/d-1/ai-proposals`);
    expect(request.request.params.keys().sort()).toEqual(['limit', 'status', 'view']);
    expect(request.request.params.get('view')).toBe('summary');
    expect(request.request.params.get('status')).toBe('AI_PROPOSED');
    expect(request.request.params.get('limit')).toBe('25');
    request.flush({ draftId: 'd-1', items: [], nextCursor: null });
    await first;

    const all = firstValueFrom(api.listProposals('d-1'));
    const plain = backend.expectOne((r) => r.url === `${DRAFTS}/d-1/ai-proposals`);
    expect(plain.request.params.keys()).toEqual(['view']);
    plain.flush({ draftId: 'd-1', items: [], nextCursor: null });
    await all;
  });

  it('RGWUX01 encodes IDs so they cannot add a path segment or a query', async () => {
    const result = firstValueFrom(api.getProposal('d/../x', 'p?y=1'));
    backend.expectOne(`${DRAFTS}/d%2F..%2Fx/ai-proposals/p%3Fy%3D1`).flush({});
    await result;
  });

  it('RGWUX03 RGWUX07 accepts and rejects with only the reason code', async () => {
    const accepted = firstValueFrom(api.acceptProposal('d-1', 'p-1', 'ENTAILED_AS_CITED'));
    const accept = backend.expectOne(`${DRAFTS}/d-1/ai-proposals/p-1/accept`);
    expect(accept.request.method).toBe('POST');
    expect(accept.request.body).toEqual({ reason: 'ENTAILED_AS_CITED' });
    accept.flush({ proposalId: 'p-1', status: 'ACCEPTED' });
    await expect(accepted).resolves.toEqual({ proposalId: 'p-1', status: 'ACCEPTED' });

    const rejected = firstValueFrom(api.rejectProposal('d-1', 'p-1', 'NOT_ENTAILED'));
    const reject = backend.expectOne(`${DRAFTS}/d-1/ai-proposals/p-1/reject`);
    expect(reject.request.method).toBe('POST');
    expect(reject.request.body).toEqual({ reason: 'NOT_ENTAILED' });
    reject.flush({ proposalId: 'p-1', status: 'REJECTED' });
    await rejected;
  });

  it('RGWUX04 sends validate, approve and publish with no body and draft reject with only the reason', async () => {
    const answer = { draftId: 'd/1', state: 'VALIDATED', version: 3, outcome: 'SUCCEEDED', findings: [] };
    const calls = [
      { send: () => api.validateDraft('d/1'), path: 'validate', body: null },
      { send: () => api.approveDraft('d/1'), path: 'approve', body: null },
      { send: () => api.publishDraft('d/1'), path: 'publish', body: null },
      { send: () => api.rejectDraft('d/1', 'SOURCE_DEFECT'), path: 'reject', body: { reason: 'SOURCE_DEFECT' } },
    ];
    for (const call of calls) {
      const result = firstValueFrom(call.send());
      const request = backend.expectOne(`${DRAFTS}/d%2F1/${call.path}`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual(call.body);
      request.flush(answer);
      await expect(result).resolves.toEqual(answer);
    }
  });
});
