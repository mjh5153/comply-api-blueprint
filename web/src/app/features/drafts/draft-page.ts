// implements: RGW-UX-01
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import { toUiError } from '../../core/errors/ui-error';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { DRAFT_STATE_LABELS } from '../../shared/ui/labels';

/** One draft: what it is, its latest validation, its proposals by status and its decision history. Read-only here. */
@Component({
  selector: 'app-draft-page',
  imports: [DatePipe, DecisionHistory, RouterLink],
  templateUrl: './draft-page.html',
  styleUrl: './drafts.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftPage {
  private readonly api = inject(ComplyApi);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();

  protected readonly detail = rxResource({
    params: () => this.draftId(),
    stream: ({ params }) => this.api.getDraft(params),
  });
  protected readonly error = computed(() => (this.detail.status() === 'error' ? toUiError(this.detail.error()) : null));
  protected readonly stateLabels = DRAFT_STATE_LABELS;
}
