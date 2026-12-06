// implements: RGW-UX-01, RGW-UX-05
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  input,
  untracked,
  viewChildren,
} from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import { toUiError } from '../../core/errors/ui-error';
import type { ProposalSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { proposalStatusLabel } from '../../shared/ui/labels';
import { QUEUE_FILTERS, queueStep, toQueueFilter } from './queue-filter';

/**
 * One draft's AI proposals, in unit order as the server returns them. Confidence is shown but never sorted on, and
 * nothing is preselected or decided in bulk (spec section 6).
 */
@Component({
  selector: 'app-queue-page',
  imports: [DatePipe, MatButtonModule, RouterLink],
  templateUrl: './queue-page.html',
  styleUrl: './proposals.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(keydown)': 'onKey($event)' },
})
export class QueuePage {
  private readonly api = inject(ComplyApi);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();
  /** From the query string (?status=); undefined opens the undecided view. */
  readonly status = input<string>();

  protected readonly filter = computed(() => toQueueFilter(this.status()));
  protected readonly filters = QUEUE_FILTERS;
  protected readonly statusLabel = proposalStatusLabel;
  protected readonly draft = rxResource({
    params: () => this.draftId(),
    stream: ({ params }) => this.api.getDraft(params),
  });
  /** The draft, or null while loading or after a failed read; reading an errored resource's value would throw. */
  protected readonly detail = computed(() => (this.draft.hasValue() ? this.draft.value() : null));
  protected readonly draftError = computed(() => (this.draft.status() === 'error' ? toUiError(this.draft.error()) : null));
  protected readonly proposals = new PagedList<ProposalSummary>((cursor) => {
    const filter = this.filter();
    return this.api.listProposals(this.draftId(), {
      status: filter === 'all' ? undefined : filter,
      cursor,
      limit: 50,
    });
  });
  private readonly rowLinks = viewChildren<ElementRef<HTMLAnchorElement>>('rowLink');

  constructor() {
    effect(() => {
      this.draftId();
      this.filter();
      untracked(() => this.proposals.start());
    });
  }

  /** j and k act only while a proposal link has focus, so they never fire elsewhere on the page (WCAG 2.1.4). */
  protected onKey(event: KeyboardEvent): void {
    const step = queueStep(event);
    const links = this.rowLinks().map((ref) => ref.nativeElement);
    const current = links.findIndex((link) => link === event.target);
    if (step === null || current === -1) {
      return;
    }
    event.preventDefault();
    links[Math.min(Math.max(current + step, 0), links.length - 1)].focus();
  }
}
