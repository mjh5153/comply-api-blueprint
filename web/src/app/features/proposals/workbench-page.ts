// implements: RGW-UX-02, RGW-UX-03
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
import type { RejectReason } from '../../core/api/comply-api';
import { AuthService } from '../../core/auth/auth.service';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { DRAFT_STATE_LABELS, FINDING_LABELS, PROPOSAL_STATUS_LABELS, REJECT_REASONS } from '../../shared/ui/labels';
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
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');

  protected readonly view = computed(() => {
    const proposal = this.store.proposal();
    return proposal === null ? null : readProposal(proposal.proposal);
  });
  protected readonly units = computed(() =>
    (this.store.proposal()?.citedUnits ?? []).map((unit) => ({ unit, text: unitText(unit) })),
  );
  /** Only a reviewer can decide, and only while the draft is still collecting AI proposals. */
  private readonly canDecide = computed(
    () =>
      (this.auth.me()?.roles.includes('CATALOG_REVIEWER') ?? false) &&
      this.store.draft()?.draft.state === 'DRAFT_AI_PROPOSED',
  );
  protected readonly showAccept = computed(() => this.canDecide() && this.store.proposal()?.status === 'AI_PROPOSED');
  protected readonly showReject = computed(() => {
    const status = this.store.proposal()?.status;
    return this.canDecide() && (status === 'AI_PROPOSED' || status === 'VERIFIER_FAILED');
  });

  protected readonly statusLabels = PROPOSAL_STATUS_LABELS;
  protected readonly draftStateLabels = DRAFT_STATE_LABELS;
  protected readonly findingLabels = FINDING_LABELS;
  protected readonly rejectReasons = REJECT_REASONS;

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      const proposalId = this.proposalId();
      untracked(() => {
        this.sourceOpen.set(false);
        this.rawOpen.set(false);
        this.reason.set(null);
        void this.store.open(draftId, proposalId);
      });
    });
  }

  protected accept(): void {
    void this.run({ kind: 'accept' });
  }

  protected reject(): void {
    const reason = this.reason();
    if (reason !== null) {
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
