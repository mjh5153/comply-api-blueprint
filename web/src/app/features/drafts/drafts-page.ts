// implements: RGW-UX-01
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import type { DraftSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { DRAFT_STATE_LABELS } from '../../shared/ui/labels';

/** Every draft, newest first as the server orders them, with what is left to review. */
@Component({
  selector: 'app-drafts-page',
  imports: [DatePipe, MatButtonModule, RouterLink],
  templateUrl: './drafts-page.html',
  styleUrl: './drafts.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftsPage {
  private readonly api = inject(ComplyApi);
  protected readonly drafts = new PagedList<DraftSummary>((cursor) => this.api.listDrafts({ cursor, limit: 25 }));
  protected readonly stateLabels = DRAFT_STATE_LABELS;

  constructor() {
    this.drafts.start();
  }
}
