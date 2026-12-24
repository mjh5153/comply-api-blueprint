// implements: RGW-UX-01, RGW-UX-04, RGW-UX-05, RGW-UX-06, RGW-UX-07, RKG-10
import { DatePipe } from '@angular/common';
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
import { MatDialog } from '@angular/material/dialog';
import { MatRadioModule } from '@angular/material/radio';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import type { RejectReason } from '../../core/api/comply-api';
import { AuthService } from '../../core/auth/auth.service';
import {
  CONFIRM_CONSEQUENCE_ID,
  ConfirmDialog,
  type ConfirmData,
} from '../../shared/ui/confirm-dialog';
import { DecisionHistory } from '../../shared/ui/decision-history';
import {
  DRAFT_REJECT_REASONS,
  draftStateLabel,
  rejectReasonLabel,
  validationFindingLabel,
} from '../../shared/ui/labels';
import { CarryForwardPanel } from './carry-forward-panel';
import { draftActions, nextStep } from './draft-actions';
import { type DraftCommand, PublicationStore } from './publication-store';

/**
 * One draft: what it is, its latest validation, its proposals by status, its decision history and the review and
 * publication commands this operator may send now. The server checks every command again (spec section 6).
 */
@Component({
  selector: 'app-draft-page',
  imports: [
    CarryForwardPanel,
    DatePipe,
    DecisionHistory,
    MatButtonModule,
    MatRadioModule,
    RouterLink,
  ],
  templateUrl: './draft-page.html',
  styleUrl: './drafts.scss',
  providers: [PublicationStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftPage {
  protected readonly store = inject(PublicationStore);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();

  protected readonly carryPending = signal(0);
  protected readonly reason = signal<RejectReason | null>(null);
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');

  /** Awaiting review plus verifier failed: both block validation (ProposalStatus.undecided on the server). */
  private readonly undecided = computed(() => {
    const counts = this.store.draft()?.draft.proposalCounts;
    return counts === undefined ? 0 : counts.aiProposed + counts.verifierFailed;
  });
  protected readonly actions = computed(() => {
    const detail = this.store.draft();
    return detail === null
      ? null
      : draftActions(detail.draft.state, this.auth.me(), detail.history, this.undecided());
  });
  /** Read again after every command and reload, so it always follows the state the server returned. */
  protected readonly next = computed(() => {
    const detail = this.store.draft();
    return detail === null ? null : nextStep(detail.draft.state, this.undecided());
  });
  /** Carry decisions follow the review commands: reviewer role, and a state the server still decides in. */
  protected readonly canDecideCarry = computed(() => {
    const state = this.store.draft()?.draft.state;
    return (
      this.auth.me()?.roles.includes('CATALOG_REVIEWER') === true &&
      (state === 'DRAFT_PARSED' || state === 'DRAFT_AI_PROPOSED')
    );
  });
  protected readonly anyAction = computed(() => {
    const actions = this.actions();
    return (
      actions !== null && (actions.validate || actions.approve || actions.reject || actions.publish)
    );
  });

  protected readonly stateLabel = draftStateLabel;
  protected readonly findingLabel = validationFindingLabel;
  protected readonly rejectReasons = DRAFT_REJECT_REASONS;

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      untracked(() => {
        this.reason.set(null);
        void this.store.open(draftId);
      });
    });
  }

  /** The command buttons stay focusable while disabled (busy, or no reason yet); a click then does nothing. */
  protected validate(): void {
    if (!this.store.busy()) {
      void this.run({ kind: 'validate' });
    }
  }

  protected approve(): void {
    if (!this.store.busy()) {
      void this.run({ kind: 'approve' });
    }
  }

  protected chooseReason(value: RejectReason): void {
    this.reason.set(value);
  }

  protected async publish(): Promise<void> {
    if (this.store.busy()) {
      return;
    }
    const source = this.store.draft()?.draft.sourceId ?? '';
    const confirmed = await this.confirm({
      title: `Publish the draft of ${source}?`,
      consequence:
        'It becomes a new version of the shared catalog with its accepted rules, and any earlier published draft of ' +
        'this source is superseded. Publishing cannot be undone.',
      confirm: 'Publish draft',
    });
    if (confirmed) {
      await this.run({ kind: 'publish' });
    }
  }

  protected async reject(): Promise<void> {
    const reason = this.reason();
    const source = this.store.draft()?.draft.sourceId ?? '';
    if (reason === null || this.store.busy()) {
      return;
    }
    const confirmed = await this.confirm({
      title: `Reject the draft of ${source}?`,
      consequence: `The draft closes with the reason "${rejectReasonLabel(reason)}" and can never be published.`,
      confirm: 'Reject draft',
    });
    if (confirmed) {
      await this.run({ kind: 'reject', reason });
    }
  }

  private async confirm(data: ConfirmData): Promise<boolean> {
    const ref = this.dialog.open<ConfirmDialog, ConfirmData, boolean>(ConfirmDialog, {
      data,
      autoFocus: 'first-tabbable',
      restoreFocus: true,
      role: 'alertdialog',
      ariaDescribedBy: CONFIRM_CONSEQUENCE_ID,
    });
    return (await firstValueFrom(ref.afterClosed())) === true && !this.destroyRef.destroyed;
  }

  /** Focus moves to the result once it is on screen, so a screen reader hears what happened. */
  private async run(command: DraftCommand): Promise<void> {
    await this.store.run(command);
    if (this.destroyRef.destroyed || this.store.result() === null) {
      return;
    }
    this.reason.set(null);
    afterNextRender(() => this.resultRegion()?.nativeElement.focus(), { injector: this.injector });
  }
}
