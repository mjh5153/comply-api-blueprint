import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { DraftDetail, ProposalSummary } from '../../core/api/generated';
import { APP_CONFIG } from '../../core/config/app-config';
import { QueuePage } from './queue-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function item(proposalId: string): ProposalSummary {
  return {
    proposalId,
    unitLocator: `nist:${proposalId}`,
    status: 'AI_PROPOSED',
    confidence: { predicate: 'HIGH', citation: 'HIGH' },
    findingCount: 0,
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

const DETAIL: DraftDetail = {
  draft: {
    draftId: 'd-1',
    state: 'DRAFT_AI_PROPOSED',
    version: 1,
    createdAt: '2026-12-01T00:00:00Z',
    sourceId: 'nist-sp-800-53-r5',
    requestKey: 'r',
    parserId: 'oscal-catalog-json',
    unitCount: 2,
    sourcePublished: null,
    editionNote: null,
    proposalCounts: { aiProposed: 3, verifierFailed: 0, accepted: 0, rejected: 0 },
  },
  latestValidation: null,
  history: [],
};

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('QueuePage', () => {
  let fixture: ComponentFixture<QueuePage>;
  let backend: HttpTestingController;

  async function render(draft: () => void): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(QueuePage);
    fixture.componentRef.setInput('draftId', 'd-1');
    document.body.appendChild(fixture.nativeElement);
    // whenStable would wait for the two requests below, which only this test can answer.
    TestBed.tick();
    draft();
    backend
      .expectOne((request) => request.url === `${DRAFT}/ai-proposals`)
      .flush({ draftId: 'd-1', items: [item('p-1'), item('p-2'), item('p-3')], nextCursor: null });
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => {
    backend.verify();
    (fixture.nativeElement as HTMLElement).remove();
  });

  function links(): HTMLAnchorElement[] {
    return [...(fixture.nativeElement as HTMLElement).querySelectorAll<HTMLAnchorElement>('tbody a')];
  }

  function press(target: HTMLElement, key: string): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true });
    target.dispatchEvent(event);
    return event;
  }

  const found = () => backend.expectOne(DRAFT).flush(DETAIL);

  it('RGWUX05 moves between proposals with j and k while a proposal has focus, stopping at the ends', async () => {
    await render(found);
    const [first, second, third] = links();
    first.focus();
    expect(press(first, 'j').defaultPrevented).toBe(true);
    expect(document.activeElement).toBe(second);
    press(second, 'j');
    press(third, 'j');
    expect(document.activeElement).toBe(third);
    press(third, 'k');
    expect(document.activeElement).toBe(second);
  });

  it('RGWUX05 j and k do nothing while focus is outside the list', async () => {
    await render(found);
    const filter = (fixture.nativeElement as HTMLElement).querySelector<HTMLAnchorElement>('nav a');
    filter?.focus();
    const event = press(filter as HTMLElement, 'j');
    expect(event.defaultPrevented).toBe(false);
    expect(document.activeElement).toBe(filter);

    const outside = press(document.body, 'j');
    expect(outside.defaultPrevented).toBe(false);
    expect(links()).not.toContain(document.activeElement);
  });

  it('RGWUX01 still lists the proposals and says why when the draft cannot be read', async () => {
    await render(() =>
      backend.expectOne(DRAFT).flush({ status: 503, code: 'UNAVAILABLE' }, { status: 503, statusText: 'Unavailable' }),
    );
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[role="alert"]')?.textContent?.trim()).toBe('The service is unavailable. Try again shortly.');
    expect(links()).toHaveLength(3);
  });
});
