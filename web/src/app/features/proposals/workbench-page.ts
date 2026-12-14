// implements: RGW-UX-02, RGW-UX-03, RGW-UX-04, RGW-UX-05, RGW-UX-07
import { DatePipe, JsonPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatRadioModule } from '@angular/material/radio';
import { RouterLink } from '@angular/router';
import type { AcceptReason, RejectReason } from '../../core/api/comply-api';
import { AuthService } from '../../core/auth/auth.service';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { ACCEPT_REASONS, REJECT_REASONS, draftStateLabel, proposalFindingLabel, proposalStatusLabel } from '../../shared/ui/labels';
import { PredicateTree } from './predicate-tree';
import { type ReviewCommand, ReviewStore } from './review-store';
import { readProposal, unitText } from './rule-proposal';

/**
 * The review workbench: the source on the left, the proposed rule on the right, the decision and its history below.
 * The server decides what is allowed; the page only hides commands that would certainly be refused (spec section 6).
 */
@Component({
  selector: 'app-workbench-page',
  imports: [DatePipe, DecisionHistory, JsonPipe, MatButtonModule, MatRadioModule, PredicateTree, RouterLink],
  templateUrl: './workbench-page.html',
  styleUrl: './proposals.scss',
  providers: [ReviewStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkbenchPage {
  protected readonly store = inject(ReviewStore);
  private readonly auth = inject(AuthService);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  /** From the route (:draftId and :proposalId). */
  readonly draftId = input.required<string>();
  readonly proposalId = input.required<string>();

  protected readonly sourceOpen = signal(false);
  protected readonly rawOpen = signal(false);
  protected readonly reason = signal<RejectReason | null>(null);
  protected readonly acceptReason = signal<AcceptReason | null>(null);
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  private opened = false;

  protected readonly view = computed(() => {
    const proposal = this.store.proposal();
    return proposal === null ? null : readProposal(proposal.proposal);
  });
  /** The proposal's own unit first, found by its locator, then the supporting units; each group gets one heading. */
  protected readonly units = computed(() => {
    const proposal = this.store.proposal();
    if (proposal === null) {
      return [];
    }
    const entries = proposal.citedUnits.map((unit) => ({
      unit,
      text: unitText(unit),
      own: unit.locator === proposal.unitLocator,
    }));
    const ordered = [...entries.filter((entry) => entry.own), ...entries.filter((entry) => !entry.own)];
    return ordered.map((entry, index) => {
      const groupStart = index === 0 || ordered[index - 1].own !== entry.own;
      return { ...entry, heading: groupStart ? (entry.own ? 'This unit' : 'Supporting units') : null };
    });
  });
  protected readonly isReviewer = computed(() => this.auth.me()?.roles.includes('CATALOG_REVIEWER') ?? false);
  /** The role note waits for the session: before /v1/me answers, nobody is known to lack the role. */
  protected readonly roleNote = computed(() => this.auth.me() !== null && !this.isReviewer());
  /** Only a reviewer can decide, and only while the draft is still collecting AI proposals. */
  private readonly canDecide = computed(
    () => this.isReviewer() && this.store.draft()?.draft.state === 'DRAFT_AI_PROPOSED',
  );
  protected readonly showAccept = computed(() => this.canDecide() && this.store.proposal()?.status === 'AI_PROPOSED');
  protected readonly showReject = computed(() => {
    const status = this.store.proposal()?.status;
    return this.canDecide() && (status === 'AI_PROPOSED' || status === 'VERIFIER_FAILED');
  });

  protected readonly statusLabel = proposalStatusLabel;
  protected readonly stateLabel = draftStateLabel;
  protected readonly findingLabel = proposalFindingLabel;
  protected readonly rejectReasons = REJECT_REASONS;
  protected readonly acceptReasons = ACCEPT_REASONS;

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      const proposalId = this.proposalId();
      untracked(() => {
        this.sourceOpen.set(false);
        this.rawOpen.set(false);
        this.reason.set(null);
        this.acceptReason.set(null);
        void this.store.open(draftId, proposalId);
        // Moving to another proposal keeps this page, so focus would fall to the body; the heading takes it instead.
        if (this.opened) {
          afterNextRender(() => this.heading()?.nativeElement.focus(), { injector: this.injector });
        }
        this.opened = true;
      });
    });
  }

  /** Accept stays focusable while disabled (source closed, or no reason yet) so its hint is announced. */
  protected accept(): void {
    const reason = this.acceptReason();
    if (this.sourceOpen() && reason !== null && !this.store.busy()) {
      void this.run({ kind: 'accept', reason });
    }
  }

  protected chooseAcceptReason(value: AcceptReason): void {
    this.acceptReason.set(value);
  }

  /** The first missing step names the hint, so a screen reader hears why accept is unavailable. */
  protected readonly acceptHint = computed(() =>
    !this.sourceOpen()
      ? 'Open the source text before accepting.'
      : this.acceptReason() === null
        ? 'Choose a reason before accepting.'
        : null,
  );

  /** Reject also stays focusable while disabled so its hint is announced; a click then does nothing. */
  protected reject(): void {
    const reason = this.reason();
    if (reason !== null && !this.store.busy()) {
      void this.run({ kind: 'reject', reason });
    }
  }

  protected chooseReason(value: RejectReason): void {
    this.reason.set(value);
  }

  /** Focus moves to the result once it is on screen, so a screen reader hears what happened. */
  private async run(command: ReviewCommand): Promise<void> {
    await this.store.decide(command);
    // Nothing to focus when the page was left meanwhile, or when the command stopped without a result.
    if (this.destroyRef.destroyed || this.store.result() === null) {
      return;
    }
    afterNextRender(() => this.resultRegion()?.nativeElement.focus(), { injector: this.injector });
  }
}
