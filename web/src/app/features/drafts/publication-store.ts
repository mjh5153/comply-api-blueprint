// implements: RGW-UX-04
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { type Observable, firstValueFrom } from 'rxjs';
import { ComplyApi, type RejectReason } from '../../core/api/comply-api';
import type { DraftDetail, ReviewResponse } from '../../core/api/generated';
import { type UiError, changedMessage, toUiError } from '../../core/errors/ui-error';
import { draftStateLabel } from '../../shared/ui/labels';

export type DraftCommand =
  | { readonly kind: 'validate' }
  | { readonly kind: 'approve' }
  | { readonly kind: 'publish' }
  | { readonly kind: 'reject'; readonly reason: RejectReason };

/** What the last command did, shown once the draft has been read again. */
export interface PublicationResult {
  readonly ok: boolean;
  readonly message: string;
  /** Validation finding codes when validation did not pass; empty otherwise. */
  readonly findings: readonly string[];
}

const DONE: Record<DraftCommand['kind'], string> = {
  validate: 'Draft validated.',
  approve: 'Draft approved.',
  publish: 'Draft published.',
  reject: 'Draft rejected.',
};

/** Added to any result when the draft could not be read after the command, so the page may show it out of date. */
export const NOT_REREAD = 'The draft could not be read again, so this page may be out of date. Reload the page.';

/**
 * The draft page's state, provided by the page. Like the review store, every command is followed by a fresh read and
 * nothing is shown as done before the server answers (spec section 6).
 */
@Injectable()
export class PublicationStore {
  private readonly api = inject(ComplyApi);
  private generation = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.generation++);
  }

  readonly draft = signal<DraftDetail | null>(null);
  readonly loadError = signal<UiError | null>(null);
  readonly busy = signal(false);
  readonly result = signal<PublicationResult | null>(null);

  async open(draftId: string): Promise<void> {
    const generation = ++this.generation;
    this.draft.set(null);
    this.loadError.set(null);
    this.result.set(null);
    this.busy.set(false);
    await this.read(generation, draftId);
  }

  async run(command: DraftCommand): Promise<void> {
    const current = this.draft();
    if (current === null || this.busy()) {
      return;
    }
    const generation = this.generation;
    const draftId = current.draft.draftId;
    this.busy.set(true);
    this.result.set(null);
    let answer: ReviewResponse | null = null;
    let failure: UiError | null = null;
    try {
      answer = await firstValueFrom(this.send(draftId, command));
    } catch (error) {
      failure = toUiError(error);
    }
    if (generation !== this.generation) {
      return;
    }
    const fresh = await this.read(generation, draftId);
    if (generation !== this.generation) {
      return;
    }
    const outcome = this.outcome(command, answer, failure, fresh);
    this.result.set(fresh ? outcome : { ...outcome, message: `${outcome.message} ${NOT_REREAD}`.trim() });
    this.busy.set(false);
  }

  private outcome(
    command: DraftCommand,
    answer: ReviewResponse | null,
    failure: UiError | null,
    fresh: boolean,
  ): PublicationResult {
    if (answer !== null && answer.outcome === 'FAILED') {
      return { ok: false, message: 'The draft did not pass validation and stays as it was.', findings: answer.findings };
    }
    if (answer !== null) {
      return { ok: true, message: DONE[command.kind], findings: [] };
    }
    const draft = this.draft();
    const message =
      fresh && failure?.kind === 'changed' && draft !== null
        ? changedMessage(draftStateLabel(draft.draft.state))
        : (failure?.message ?? '');
    return { ok: false, message, findings: [] };
  }

  private send(draftId: string, command: DraftCommand): Observable<ReviewResponse> {
    switch (command.kind) {
      case 'validate':
        return this.api.validateDraft(draftId);
      case 'approve':
        return this.api.approveDraft(draftId);
      case 'publish':
        return this.api.publishDraft(draftId);
      case 'reject':
        return this.api.rejectDraft(draftId, command.reason);
    }
  }

  private async read(generation: number, draftId: string): Promise<boolean> {
    try {
      const draft = await firstValueFrom(this.api.getDraft(draftId));
      if (generation === this.generation) {
        this.draft.set(draft);
        this.loadError.set(null);
      }
      return true;
    } catch (error) {
      if (generation === this.generation) {
        this.loadError.set(toUiError(error));
      }
      return false;
    }
  }
}
