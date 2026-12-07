import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, type TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { DraftSummary } from '../../core/api/generated';
import { APP_CONFIG } from '../../core/config/app-config';
import { DraftsPage } from './drafts-page';

const API = 'https://api.example.test';
const DRAFTS = `${API}/v1/admin/catalog-drafts`;

function summary(draftId: string, sourceId: string): DraftSummary {
  return {
    draftId,
    state: 'DRAFT_AI_PROPOSED',
    version: 1,
    createdAt: '2026-12-01T08:30:00Z',
    sourceId,
    requestKey: 'r',
    parserId: 'ecfr-full-xml',
    unitCount: 4,
    sourcePublished: null,
    editionNote: 'Edition of 2026-11-01',
    proposalCounts: { aiProposed: 3, verifierFailed: 1, accepted: 0, rejected: 0 },
  };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('DraftsPage', () => {
  let fixture: ComponentFixture<DraftsPage>;
  let backend: HttpTestingController;

  /** Renders the page and returns its first list request, which the test answers. */
  function render(): TestRequest {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DraftsPage);
    TestBed.tick();
    return backend.expectOne((request) => request.url === DRAFTS);
  }

  async function shown(): Promise<void> {
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => backend.verify());

  const element = (): HTMLElement => fixture.nativeElement;
  const text = () => element().textContent ?? '';
  const more = () =>
    [...element().querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Load more drafts');

  it('RGWUX01 lists drafts in a captioned table with links, counts and the creation time in UTC', async () => {
    const first = render();
    expect(first.request.params.get('limit')).toBe('25');
    expect(first.request.params.has('cursor')).toBe(false);
    first.flush({ items: [summary('d-1', 'ecfr-title45-hipaa')], nextCursor: null });
    await shown();

    expect(element().querySelector('caption')?.textContent).toBe('Drafts');
    const row = element().querySelector('tbody tr');
    expect(row?.querySelector('th a')?.getAttribute('href')).toBe('/drafts/d-1');
    expect([...(row?.querySelectorAll('td') ?? [])].map((cell) => cell.textContent?.trim())).toEqual([
      'Edition of 2026-11-01',
      'AI proposed',
      '3',
      '1',
      '2026-12-01 08:30',
    ]);
    expect(more()).toBeUndefined();
  });

  it('RGWUX01 says how a draft appears when there is none', async () => {
    render().flush({ items: [], nextCursor: null });
    await shown();
    expect(text()).toContain('No drafts yet. A draft appears here after a source is ingested.');
    expect(element().querySelector('table')).toBeNull();
  });

  it('RGWUX01 loads the next page with the cursor and appends it', async () => {
    render().flush({ items: [summary('d-1', 'nist-sp-800-53-r5')], nextCursor: 'c-2' });
    await shown();
    more()?.click();
    const next = backend.expectOne((request) => request.url === DRAFTS);
    expect(next.request.params.get('cursor')).toBe('c-2');
    next.flush({ items: [summary('d-2', 'ecfr-title45-hipaa')], nextCursor: null });
    await shown();

    expect([...element().querySelectorAll('tbody th a')].map((link) => link.textContent)).toEqual([
      'nist-sp-800-53-r5',
      'ecfr-title45-hipaa',
    ]);
    expect(more()).toBeUndefined();
  });

  it('RGWUX01 shows a failed read as an alert, not as an empty list', async () => {
    render().flush(null, { status: 503, statusText: 'Service Unavailable' });
    await shown();
    expect(element().querySelector('[role="alert"]')).not.toBeNull();
    expect(text()).not.toContain('No drafts yet.');
  });
});
