// implements: RGW-UX-02, RGW-UX-03, RGW-UX-04, RGW-UX-07
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { type Observable, firstValueFrom, forkJoin } from 'rxjs';
import { type AcceptReason, ComplyApi, type RejectReason } from '../../core/api/comply-api';
import type { DraftDetail, ProposalDetail } from '../../core/api/generated';
import { type UiError, changedMessage, toUiError } from '../../core/errors/ui-error';
import { draftStateLabel, proposalStatusLabel } from '../../shared/ui/labels';

export type ReviewCommand =
  | { readonly kind: 'accept'; readonly reason: AcceptReason }
  | { readonly kind: 'reject'; readonly reason: RejectReason };

/** What the last command did, shown once the item has been read again. */
export interface ReviewResult {
  readonly ok: boolean;
  readonly message: string;
  /** After a decision: the next undecided proposal, or null when none is left. Undefined after a failure. */
  readonly next?: string | null;
}

/**
 * The workbench's state for one proposal, provided by the workbench page. Every command is followed by a fresh read,
 * so the page only ever shows what the server holds; nothing is updated optimistically (spec section 6).
 */
@Injectable()
export class ReviewStore {
  private readonly api = inject(ComplyApi);
  private generation = 0;

  constructor() {
    // Leaving the page ends the store: a command still in flight stops at its generation checks and reads nothing more.
    inject(DestroyRef).onDestroy(() => this.generation++);
  }

  readonly draft = signal<DraftDetail | null>(null);
  readonly proposal = signal<ProposalDetail | null>(null);
  readonly loadError = signal<UiError | null>(null);
  readonly busy = signal(false);
  readonly result = signal<ReviewResult | null>(null);

  /** Reads a proposal and its draft. Anything still arriving for the previous proposal is dropped. */
  async open(draftId: string, proposalId: string): Promise<void> {
    const generation = ++this.generation;
    this.draft.set(null);
    this.proposal.set(null);
    this.loadError.set(null);
    this.result.set(null);
    this.busy.set(false);
    await this.read(generation, draftId, proposalId);
  }

  /** Sends one command, reads the item again, and then, if it was decided, looks up the next undecided proposal. */
  async decide(command: ReviewCommand): Promise<void> {
    const current = this.proposal();
    if (current === null || this.busy()) {
      return;
    }
    const generation = this.generation;
    const { draftId, proposalId } = current;
    this.busy.set(true);
    this.result.set(null);
    let failure: UiError | null = null;
    try {
      await firstValueFrom(this.send(draftId, proposalId, command));
    } catch (error) {
      failure = toUiError(error);
    }
    if (generation !== this.generation) {
      return;
    }
    const fresh = await this.read(generation, draftId, proposalId);
    if (generation !== this.generation) {
      return;
    }
    if (failure === null) {
      const next = await this.nextUndecided(draftId);
      if (generation !== this.generation) {
        return;
      }
      this.result.set({ ok: true, message: command.kind === 'accept' ? 'Proposal accepted.' : 'Proposal rejected.', next });
    } else {
      this.result.set({ ok: false, message: fresh && failure.kind === 'changed' ? this.changed() : failure.message });
    }
    this.busy.set(false);
  }

  private send(draftId: string, proposalId: string, command: ReviewCommand): Observable<unknown> {
    return command.kind === 'accept'
      ? this.api.acceptProposal(draftId, proposalId, command.reason)
      : this.api.rejectProposal(draftId, proposalId, command.reason);
  }

  /** True when the item was read; on failure the last good copy stays on screen under the error. */
  private async read(generation: number, draftId: string, proposalId: string): Promise<boolean> {
    try {
      const { draft, proposal } = await firstValueFrom(
        forkJoin({ draft: this.api.getDraft(draftId), proposal: this.api.getProposal(draftId, proposalId) }),
      );
      if (generation === this.generation) {
        this.draft.set(draft);
        this.proposal.set(proposal);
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

  /** Awaiting review first, then verifier failures; null when every proposal is decided or the lookup fails. */
  private async nextUndecided(draftId: string): Promise<string | null> {
    try {
      for (const status of ['AI_PROPOSED', 'VERIFIER_FAILED'] as const) {
        const page = await firstValueFrom(this.api.listProposals(draftId, { status, limit: 1 }));
        if (page.items.length > 0) {
          return page.items[0].proposalId;
        }
      }
    } catch {
      // The decision stands; the reviewer can go back to the queue.
    }
    return null;
  }

  /** The conflict message naming the state just read (spec section 6). */
  private changed(): string {
    const proposal = this.proposal();
    const draft = this.draft();
    if (proposal === null || draft === null) {
      return changedMessage('unknown');
    }
    return changedMessage(`${proposalStatusLabel(proposal.status)} (draft: ${draftStateLabel(draft.draft.state)})`);
  }
}
